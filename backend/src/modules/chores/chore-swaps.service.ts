import {
  ConflictException,
  ForbiddenException,
  Inject,
  Injectable,
  Logger,
  NotFoundException,
  UnprocessableEntityException,
} from '@nestjs/common';
import { InjectDrizzle } from '@nestjs/drizzle';
import { Cron } from '@nestjs/schedule';
import {
  and,
  asc,
  desc,
  eq,
  gte,
  inArray,
  isNull,
  lte,
  or,
  sql,
} from 'drizzle-orm';
import { alias } from 'drizzle-orm/pg-core';
import type { RoomMembership } from '../../common/guards/access.types.js';
import type { Database, Transaction } from '../../database/database.types.js';
import { choreSwapRequests, chores } from '../../database/schema/household.js';
import { users } from '../../database/schema/identity.js';
import { roomMembers, rooms } from '../../database/schema/rooms.js';
import { absences } from '../../database/schema/stays.js';
import { ChatGateway } from '../chat/chat.gateway.js';
import { FileUrlSigner } from '../files/file-url-signer.js';
import { NotificationsService } from '../notifications/notifications.service.js';
import { currentLocalDate } from '../stays/stay-days.js';
import { cancelChoreSwaps, type CancelledSwap } from './chore-swap-requests.js';
import type {
  ChoreSwapDto,
  ChoreSwapListDto,
  CreateChoreSwapDto,
} from './chore-swaps.dto.js';

/** How many requests a member sees: open ones first, then the latest. */
const LISTED = 50;

const requesterMember = alias(roomMembers, 'swap_requester');
const requesterUser = alias(users, 'swap_requester_user');
const recipientMember = alias(roomMembers, 'swap_recipient');
const recipientUser = alias(users, 'swap_recipient_user');
const offeredChore = alias(chores, 'swap_offered');
const requestedChore = alias(chores, 'swap_requested');

type SwapStatus = (typeof choreSwapRequests.$inferSelect)['status'];

/**
 * Two members exchange one chore each (README §7.1). The recipient answers;
 * accepting moves both chores at once.
 */
@Injectable()
export class ChoreSwapsService {
  private readonly logger = new Logger(ChoreSwapsService.name);

  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(ChatGateway) private readonly events: ChatGateway,
    @Inject(NotificationsService)
    private readonly notifications: NotificationsService,
    @Inject(FileUrlSigner) private readonly fileUrls: FileUrlSigner,
  ) {}

  /** The caller's own requests, sent and received. */
  async list(member: RoomMembership): Promise<ChoreSwapListDto> {
    const rows = await this.selectSwaps(this.db)
      .where(
        and(
          eq(choreSwapRequests.roomId, member.roomId),
          or(
            eq(choreSwapRequests.requesterMemberId, member.id),
            eq(choreSwapRequests.recipientMemberId, member.id),
          ),
        ),
      )
      .orderBy(
        sql`(${choreSwapRequests.status} = 'PENDING' and ${choreSwapRequests.expiresAt} > now()) desc`,
        desc(choreSwapRequests.requestedAt),
        desc(choreSwapRequests.id),
      )
      .limit(LISTED);
    return {
      items: rows.map((row) => this.toSwap(row, member.id)),
      myMemberId: member.id,
    };
  }

  async create(
    member: RoomMembership,
    input: CreateChoreSwapDto,
  ): Promise<ChoreSwapDto> {
    const offeredId = input.offeredChoreId.toLowerCase();
    const requestedId = input.requestedChoreId.toLowerCase();
    const swap = await this.db.transaction(async (tx) => {
      await this.lockRoom(tx, member);
      const pair = await this.lockChores(tx, member.roomId, [
        offeredId,
        requestedId,
      ]);
      const offered = pair.get(offeredId);
      const requested = pair.get(requestedId);
      if (!offered || !requested)
        throw new NotFoundException('Chore not found');
      if (offered.assigneeMemberId !== member.id)
        throw new ForbiddenException('You can only offer your own chore');
      if (requested.assigneeMemberId === member.id)
        throw new UnprocessableEntityException(
          'Ask for a chore of another member',
        );
      const recipientId = requested.assigneeMemberId;
      if (!recipientId || !isOpen(offered) || !isOpen(requested))
        throw new ConflictException('Chore can no longer be swapped');
      await this.checkAvailable(tx, member.id, requested.dueAt);
      await this.checkAvailable(tx, recipientId, offered.dueAt);

      const [created] = await tx
        .insert(choreSwapRequests)
        .values({
          roomId: member.roomId,
          requesterMemberId: member.id,
          recipientMemberId: recipientId,
          offeredChoreId: offered.id,
          requestedChoreId: requested.id,
          message: input.message,
          expiresAt:
            offered.dueAt < requested.dueAt ? offered.dueAt : requested.dueAt,
        })
        .onConflictDoNothing()
        .returning({ id: choreSwapRequests.id });
      if (!created)
        throw new ConflictException('These chores already have a swap request');
      return this.getSwap(tx, member, created.id);
    });
    this.publishChange(member.roomId, swap);
    await this.notify(
      member,
      swap.recipient.id,
      swap,
      'chore.swap_requested',
      `${swap.requester.name} muốn đổi ca`,
    );
    return swap;
  }

  /** Moves both chores to the other member in one transaction (README §7.1). */
  async approve(member: RoomMembership, id: string): Promise<ChoreSwapDto> {
    const { swap, cancelled } = await this.db.transaction(async (tx) => {
      const { row, pair } = await this.lockPending(tx, member, id, 'recipient');
      const offered = pair.get(row.offeredChoreId);
      const requested = pair.get(row.requestedChoreId);
      if (
        offered?.assigneeMemberId !== row.requesterMemberId ||
        requested?.assigneeMemberId !== row.recipientMemberId ||
        !isOpen(offered) ||
        !isOpen(requested)
      )
        throw new ConflictException('Chore can no longer be swapped');
      await this.checkActive(tx, row.requesterMemberId);
      await this.checkAvailable(tx, row.requesterMemberId, requested.dueAt);
      await this.checkAvailable(tx, row.recipientMemberId, offered.dueAt);

      await tx
        .update(chores)
        .set({ assigneeMemberId: row.recipientMemberId })
        .where(eq(chores.id, offered.id));
      await tx
        .update(chores)
        .set({ assigneeMemberId: row.requesterMemberId })
        .where(eq(chores.id, requested.id));
      await this.resolve(tx, row.id, 'APPROVED');
      const cancelled = await cancelChoreSwaps(
        tx,
        [offered.id, requested.id],
        row.id,
      );
      return { swap: await this.getSwap(tx, member, row.id), cancelled };
    });
    this.publishChange(member.roomId, swap);
    await this.notify(
      member,
      swap.requester.id,
      swap,
      'chore.swap_approved',
      `${swap.recipient.name} đồng ý đổi ca`,
    );
    await this.announceCancelled(cancelled, member.userId);
    return swap;
  }

  async reject(member: RoomMembership, id: string): Promise<ChoreSwapDto> {
    const swap = await this.close(member, id, 'recipient', 'REJECTED');
    await this.notify(
      member,
      swap.requester.id,
      swap,
      'chore.swap_rejected',
      `${swap.recipient.name} không đổi ca được`,
    );
    return swap;
  }

  /** The requester takes back a request nobody has answered. */
  async cancel(member: RoomMembership, id: string): Promise<ChoreSwapDto> {
    const swap = await this.close(member, id, 'requester', 'CANCELLED');
    await this.notify(
      member,
      swap.recipient.id,
      swap,
      'chore.swap_cancelled',
      `${swap.requester.name} đã rút yêu cầu đổi ca`,
    );
    return swap;
  }

  /** Tells requesters that a change to one of the chores closed their request. */
  async announceCancelled(swaps: CancelledSwap[], actorUserId?: string) {
    for (const swap of swaps) {
      await this.notifications.notifyMembers([swap.requesterMemberId], {
        roomId: swap.roomId,
        type: 'chore.swap_cancelled',
        title: 'Yêu cầu đổi ca đã bị huỷ',
        body: `Việc trong yêu cầu đổi “${swap.offeredTitle}” vừa thay đổi`,
        data: { swapId: swap.id },
        actorUserId,
      });
    }
  }

  /** Marks requests nobody answered before the first deadline (README §5.6). */
  @Cron('0 15 * * * *', {
    name: 'chore-swap-expiry',
    timeZone: 'Asia/Ho_Chi_Minh',
  })
  async expire(now = new Date()): Promise<number> {
    const stale = this.db
      .select({ id: choreSwapRequests.id })
      .from(choreSwapRequests)
      .where(
        and(
          eq(choreSwapRequests.status, 'PENDING'),
          lte(choreSwapRequests.expiresAt, now),
        ),
      )
      .for('update', { skipLocked: true });
    const expired = await this.db
      .update(choreSwapRequests)
      .set({ status: 'EXPIRED', resolvedAt: now })
      .where(inArray(choreSwapRequests.id, stale))
      .returning({
        id: choreSwapRequests.id,
        roomId: choreSwapRequests.roomId,
        requesterMemberId: choreSwapRequests.requesterMemberId,
      });
    for (const swap of expired) {
      await this.notifications.notifyMembers([swap.requesterMemberId], {
        roomId: swap.roomId,
        type: 'chore.swap_expired',
        title: 'Yêu cầu đổi ca đã hết hạn',
        body: 'Chưa có ai trả lời trước hạn chót, việc vẫn là của bạn',
        data: { swapId: swap.id },
      });
    }
    if (expired.length)
      this.logger.log(`Expired ${expired.length} chore swap requests`);
    return expired.length;
  }

  private async close(
    member: RoomMembership,
    id: string,
    side: 'requester' | 'recipient',
    status: 'REJECTED' | 'CANCELLED',
  ) {
    const swap = await this.db.transaction(async (tx) => {
      const { row } = await this.lockPending(tx, member, id, side);
      await this.resolve(tx, row.id, status);
      return this.getSwap(tx, member, row.id);
    });
    this.publishChange(member.roomId, swap);
    return swap;
  }

  private async resolve(tx: Transaction, id: string, status: SwapStatus) {
    await tx
      .update(choreSwapRequests)
      .set({ status, resolvedAt: sql`clock_timestamp()` })
      .where(eq(choreSwapRequests.id, id));
  }

  /**
   * Locks an unanswered request for the side that may act on it. Chores are
   * always locked before requests, like the writers that cancel requests.
   */
  private async lockPending(
    tx: Transaction,
    member: RoomMembership,
    id: string,
    side: 'requester' | 'recipient',
  ) {
    await this.lockRoom(tx, member);
    const mine = and(
      eq(choreSwapRequests.id, id),
      eq(choreSwapRequests.roomId, member.roomId),
      or(
        eq(choreSwapRequests.requesterMemberId, member.id),
        eq(choreSwapRequests.recipientMemberId, member.id),
      ),
    );
    const [found] = await tx.select().from(choreSwapRequests).where(mine);
    if (!found) throw new NotFoundException('Swap request not found');
    const pair = await this.lockChores(tx, member.roomId, [
      found.offeredChoreId,
      found.requestedChoreId,
    ]);
    const [row] = await tx
      .select()
      .from(choreSwapRequests)
      .where(mine)
      .for('update');
    if (!row) throw new NotFoundException('Swap request not found');
    if (row[`${side}MemberId`] !== member.id) throw new ForbiddenException();
    if (row.status !== 'PENDING' || row.expiresAt.getTime() <= Date.now())
      throw new ConflictException('Swap request is already closed');
    return { row, pair };
  }

  /** Members cannot leave while the room is locked, even only for sharing. */
  private async lockRoom(tx: Transaction, member: RoomMembership) {
    const [room] = await tx
      .select({ status: rooms.status })
      .from(rooms)
      .where(eq(rooms.id, member.roomId))
      .for('share');
    if (room?.status !== 'ACTIVE') throw new ForbiddenException();
    if (!(await this.isActive(tx, member.id))) throw new ForbiddenException();
  }

  private async isActive(tx: Transaction, memberId: string) {
    const [row] = await tx
      .select({ id: roomMembers.id })
      .from(roomMembers)
      .where(
        and(eq(roomMembers.id, memberId), eq(roomMembers.status, 'ACTIVE')),
      );
    return row !== undefined;
  }

  private async checkActive(tx: Transaction, memberId: string) {
    if (!(await this.isActive(tx, memberId)))
      throw new ConflictException('Chore can no longer be swapped');
  }

  /** Locks the chores in ID order, so two swaps cannot deadlock. */
  private async lockChores(tx: Transaction, roomId: string, ids: string[]) {
    const rows = await tx
      .select({
        id: chores.id,
        status: chores.status,
        dueAt: chores.dueAt,
        assigneeMemberId: chores.assigneeMemberId,
      })
      .from(chores)
      .where(
        and(
          eq(chores.roomId, roomId),
          inArray(chores.id, ids),
          isNull(chores.deletedAt),
        ),
      )
      .orderBy(asc(chores.id))
      .for('update');
    return new Map(rows.map((row) => [row.id, row]));
  }

  /** Nobody can take over a chore due on a day they are away (F5). */
  private async checkAvailable(tx: Transaction, memberId: string, dueAt: Date) {
    const date = currentLocalDate(dueAt);
    const [away] = await tx
      .select({ id: absences.id })
      .from(absences)
      .where(
        and(
          eq(absences.memberId, memberId),
          eq(absences.status, 'APPROVED'),
          lte(absences.startDate, date),
          gte(absences.endDate, date),
        ),
      )
      .limit(1);
    if (away)
      throw new UnprocessableEntityException(
        'A member is away on the day of the chore they would take',
      );
  }

  private publishChange(roomId: string, swap: ChoreSwapDto) {
    for (const { id } of [swap.offered, swap.requested])
      this.events.publish('chore:changed', { roomId, choreId: id });
  }

  private async notify(
    actor: RoomMembership,
    memberId: string,
    swap: ChoreSwapDto,
    type: string,
    title: string,
  ) {
    await this.notifications.notifyMembers([memberId], {
      roomId: actor.roomId,
      type,
      title,
      body: `${swap.offered.title} (${shortDate(swap.offered.dueAt)}) ⇄ ${swap.requested.title} (${shortDate(swap.requested.dueAt)})`,
      data: { swapId: swap.id },
      actorUserId: actor.userId,
    });
  }

  private selectSwaps(db: Database | Transaction) {
    return db
      .select({
        id: choreSwapRequests.id,
        roomId: choreSwapRequests.roomId,
        status: choreSwapRequests.status,
        message: choreSwapRequests.message,
        requestedAt: choreSwapRequests.requestedAt,
        expiresAt: choreSwapRequests.expiresAt,
        resolvedAt: choreSwapRequests.resolvedAt,
        requester: {
          id: requesterMember.id,
          name: requesterUser.displayName,
          avatarUrl: requesterUser.avatarUrl,
          avatarFileId: requesterUser.avatarFileId,
        },
        recipient: {
          id: recipientMember.id,
          name: recipientUser.displayName,
          avatarUrl: recipientUser.avatarUrl,
          avatarFileId: recipientUser.avatarFileId,
        },
        offered: {
          id: offeredChore.id,
          title: offeredChore.title,
          dueAt: offeredChore.dueAt,
          status: offeredChore.status,
        },
        requested: {
          id: requestedChore.id,
          title: requestedChore.title,
          dueAt: requestedChore.dueAt,
          status: requestedChore.status,
        },
      })
      .from(choreSwapRequests)
      .innerJoin(
        requesterMember,
        eq(requesterMember.id, choreSwapRequests.requesterMemberId),
      )
      .innerJoin(requesterUser, eq(requesterUser.id, requesterMember.userId))
      .innerJoin(
        recipientMember,
        eq(recipientMember.id, choreSwapRequests.recipientMemberId),
      )
      .innerJoin(recipientUser, eq(recipientUser.id, recipientMember.userId))
      .innerJoin(
        offeredChore,
        eq(offeredChore.id, choreSwapRequests.offeredChoreId),
      )
      .innerJoin(
        requestedChore,
        eq(requestedChore.id, choreSwapRequests.requestedChoreId),
      );
  }

  private async getSwap(tx: Transaction, member: RoomMembership, id: string) {
    const [row] = await this.selectSwaps(tx).where(
      eq(choreSwapRequests.id, id),
    );
    return this.toSwap(row, member.id);
  }

  private toSwap(row: SwapRow, myMemberId: string): ChoreSwapDto {
    // The hourly job may not have reached a request that ran out already.
    const expired =
      row.status === 'PENDING' && row.expiresAt.getTime() <= Date.now();
    const status = expired ? 'EXPIRED' : row.status;
    return {
      id: row.id,
      status,
      message: row.message,
      requester: this.toPerson(row.requester),
      recipient: this.toPerson(row.recipient),
      offered: row.offered,
      requested: row.requested,
      requestedAt: row.requestedAt,
      expiresAt: row.expiresAt,
      resolvedAt: expired ? row.expiresAt : row.resolvedAt,
      canReview: status === 'PENDING' && row.recipient.id === myMemberId,
      canCancel: status === 'PENDING' && row.requester.id === myMemberId,
    };
  }

  private toPerson({ avatarFileId, ...person }: SwapRow['requester']) {
    return {
      ...person,
      avatarUrl: this.fileUrls.resolveAvatarUrl(avatarFileId, person.avatarUrl),
    };
  }
}

interface SwapPerson {
  id: string;
  name: string;
  avatarUrl: string | null;
  avatarFileId: string | null;
}

type SwapRow = Omit<
  ChoreSwapDto,
  'requester' | 'recipient' | 'canReview' | 'canCancel'
> & { requester: SwapPerson; recipient: SwapPerson };

function isOpen(chore: { status: string; dueAt: Date }) {
  return chore.status === 'TODO' && chore.dueAt.getTime() > Date.now();
}

function shortDate(date: Date) {
  return date.toLocaleDateString('vi-VN', {
    timeZone: 'Asia/Ho_Chi_Minh',
    day: '2-digit',
    month: '2-digit',
  });
}
