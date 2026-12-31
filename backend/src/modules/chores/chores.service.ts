import {
  BadRequestException,
  ConflictException,
  ForbiddenException,
  Inject,
  Injectable,
  NotFoundException,
  UnprocessableEntityException,
} from '@nestjs/common';
import { InjectDrizzle } from '@nestjs/drizzle';
import {
  and,
  asc,
  eq,
  gt,
  isNull,
  lte,
  ne,
  notExists,
  or,
  sql,
} from 'drizzle-orm';
import {
  Permission,
  type RoomMembership,
} from '../../common/guards/access.types.js';
import { decodeCursor, encodeCursor } from '../../common/utils/cursor.js';
import type { Database, Transaction } from '../../database/database.types.js';
import { chores } from '../../database/schema/household.js';
import { users } from '../../database/schema/identity.js';
import { roomMembers, rooms } from '../../database/schema/rooms.js';
import { absences } from '../../database/schema/stays.js';
import { ChatGateway } from '../chat/chat.gateway.js';
import { FileUrlSigner } from '../files/file-url-signer.js';
import { NotificationsService } from '../notifications/notifications.service.js';
import { cancelChoreSwaps, type CancelledSwap } from './chore-swap-requests.js';
import { ChoreSwapsService } from './chore-swaps.service.js';
import type { SwapOptionsDto } from './chore-swaps.dto.js';
import type {
  ChoreDto,
  ChorePageDto,
  CreateChoreDto,
  ListChoresDto,
  UpdateChoreDto,
} from './chores.dto.js';

function canAssign(member: Pick<RoomMembership, 'role' | 'permissions'>) {
  return (
    member.role === 'OWNER' ||
    member.permissions.includes(Permission.ChoreAssign)
  );
}

function futureDeadline(value: string) {
  const date = new Date(value);
  if (!Number.isFinite(date.getTime()) || date.getTime() <= Date.now()) {
    throw new BadRequestException('Deadline must be in the future');
  }
  return date;
}

const visible = (roomId: string) =>
  and(eq(chores.roomId, roomId), isNull(chores.deletedAt));

/** Rotation chores further ahead than this are only in the roster (F21). */
const ROTATION_DAYS_LISTED = 7;

const SWAP_OPTIONS = 100;

@Injectable()
export class ChoresService {
  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(ChatGateway) private readonly events: ChatGateway,
    @Inject(NotificationsService)
    private readonly notifications: NotificationsService,
    @Inject(FileUrlSigner) private readonly fileUrls: FileUrlSigner,
    @Inject(ChoreSwapsService) private readonly swaps: ChoreSwapsService,
  ) {}

  async list(
    member: RoomMembership,
    query: ListChoresDto,
  ): Promise<ChorePageDto> {
    const { assigneeId, status, cursor, limit } = query;
    const position = cursor ? decodeCursor(cursor) : null;
    const rows = await this.selectChores(this.db)
      .where(
        and(
          visible(member.roomId),
          assigneeId ? eq(chores.assigneeMemberId, assigneeId) : undefined,
          status ? eq(chores.status, status) : undefined,
          or(
            isNull(chores.rotationId),
            lte(
              chores.dueAt,
              new Date(Date.now() + ROTATION_DAYS_LISTED * 86_400_000),
            ),
          ),
          position
            ? sql`(${chores.dueAt}, ${chores.id}) > (${position.createdAt}::timestamptz, ${position.id}::uuid)`
            : undefined,
        ),
      )
      .orderBy(asc(chores.dueAt), asc(chores.id))
      .limit(limit + 1);
    const items = rows
      .slice(0, limit)
      .map((row) => toChore(row, this.fileUrls));
    const last = items.at(-1);
    return {
      items,
      nextCursor:
        rows.length > limit && last
          ? encodeCursor({ createdAt: last.dueAt.toISOString(), id: last.id })
          : null,
      myMemberId: member.id,
      canAssign: canAssign(member),
    };
  }

  /** Open chores the member can put in a swap request, soonest first. */
  async swapOptions(member: RoomMembership): Promise<SwapOptionsDto> {
    const open = and(
      visible(member.roomId),
      eq(chores.status, 'TODO'),
      gt(chores.dueAt, new Date()),
    );
    const away = this.db
      .select({ id: absences.id })
      .from(absences)
      .where(
        and(
          eq(absences.memberId, member.id),
          eq(absences.status, 'APPROVED'),
          sql`(${chores.dueAt} at time zone 'Asia/Ho_Chi_Minh')::date between ${absences.startDate} and ${absences.endDate}`,
        ),
      );
    const [mine, others] = await Promise.all([
      this.selectChores(this.db)
        .where(and(open, eq(chores.assigneeMemberId, member.id)))
        .orderBy(asc(chores.dueAt), asc(chores.id))
        .limit(SWAP_OPTIONS),
      this.selectChores(this.db)
        .where(
          and(open, ne(chores.assigneeMemberId, member.id), notExists(away)),
        )
        .orderBy(asc(chores.dueAt), asc(chores.id))
        .limit(SWAP_OPTIONS),
    ]);
    return {
      mine: mine.map((row) => toChore(row, this.fileUrls)),
      others: others.map((row) => toChore(row, this.fileUrls)),
    };
  }

  async create(member: RoomMembership, input: CreateChoreDto) {
    const chore = await this.db.transaction(async (tx) => {
      await this.checkWriter(tx, member);
      const dueAt = futureDeadline(input.dueAt);
      const assigneeMemberId = input.assigneeMemberId?.toLowerCase() ?? null;
      if (assigneeMemberId)
        await this.checkAssignee(tx, member.roomId, assigneeMemberId);
      const [created] = await tx
        .insert(chores)
        .values({
          roomId: member.roomId,
          assignedByMemberId: member.id,
          assigneeMemberId,
          title: input.title,
          description: input.description,
          dueAt,
          priority: input.priority,
        })
        .returning({ id: chores.id });
      return this.getChore(tx, member.roomId, created.id);
    });
    this.events.publish('chore:changed', {
      roomId: member.roomId,
      choreId: chore.id,
    });
    await this.notifyAssignee(member, chore);
    return chore;
  }

  async update(member: RoomMembership, id: string, input: UpdateChoreDto) {
    const result = await this.db.transaction(async (tx) => {
      await this.checkWriter(tx, member);
      const current = await this.lockChore(tx, member.roomId, id);
      const assignee =
        input.assigneeMemberId?.toLowerCase() ?? input.assigneeMemberId;
      const reassigned =
        assignee !== undefined && assignee !== current.assigneeMemberId;
      // A turn nobody holds, e.g. because its member left, can be given to someone.
      if (current.rotationId && current.assigneeMemberId && reassigned) {
        throw new ConflictException('Cannot reassign a rotated chore');
      }
      if (reassigned && assignee)
        await this.checkAssignee(tx, member.roomId, assignee);
      const dueAt =
        input.dueAt === undefined ? undefined : futureDeadline(input.dueAt);
      const update = {
        title: input.title,
        description: input.description,
        dueAt,
        priority: input.priority,
        assigneeMemberId: reassigned ? assignee : undefined,
      };
      const changed = Object.values(update).some(
        (value) => value !== undefined,
      );
      if (changed) {
        await tx.update(chores).set(update).where(eq(chores.id, current.id));
      }
      const moved = dueAt && dueAt.getTime() !== current.dueAt.getTime();
      const cancelled: CancelledSwap[] =
        reassigned || moved ? await cancelChoreSwaps(tx, [current.id]) : [];
      return {
        chore: await this.getChore(tx, member.roomId, current.id),
        changed,
        reassigned,
        cancelled,
      };
    });
    if (result.changed) {
      this.events.publish('chore:changed', {
        roomId: member.roomId,
        choreId: result.chore.id,
      });
    }
    if (result.reassigned) await this.notifyAssignee(member, result.chore);
    await this.swaps.announceCancelled(result.cancelled, member.userId);
    return result.chore;
  }

  /** Tells the new assignee, unless they assigned it to themselves. */
  private async notifyAssignee(actor: RoomMembership, chore: ChoreDto) {
    if (!chore.assignee) return;
    const due = chore.dueAt.toLocaleString('vi-VN', {
      timeZone: 'Asia/Ho_Chi_Minh',
      hour: '2-digit',
      minute: '2-digit',
      day: '2-digit',
      month: '2-digit',
    });
    await this.notifications.notifyMembers([chore.assignee.id], {
      roomId: actor.roomId,
      type: 'chore.assigned',
      title: `Việc mới: ${chore.title}`,
      body: `Hạn ${due}`,
      data: { choreId: chore.id },
      actorUserId: actor.userId,
    });
  }

  async remove(member: RoomMembership, id: string) {
    const { choreId, cancelled } = await this.db.transaction(async (tx) => {
      await this.checkWriter(tx, member);
      const current = await this.lockChore(tx, member.roomId, id);
      await tx
        .update(chores)
        .set({ deletedAt: sql`clock_timestamp()` })
        .where(eq(chores.id, current.id));
      const cancelled = await cancelChoreSwaps(tx, [current.id]);
      return { choreId: current.id, cancelled };
    });
    this.events.publish('chore:changed', { roomId: member.roomId, choreId });
    await this.swaps.announceCancelled(cancelled, member.userId);
  }

  private selectChores(db: Database | Transaction) {
    return db
      .select({
        id: chores.id,
        title: chores.title,
        description: chores.description,
        dueAt: chores.dueAt,
        priority: chores.priority,
        status: chores.status,
        rotationId: chores.rotationId,
        assigneeId: roomMembers.id,
        assigneeName: users.displayName,
        assigneeAvatar: users.avatarUrl,
        assigneeAvatarFileId: users.avatarFileId,
      })
      .from(chores)
      .leftJoin(roomMembers, eq(roomMembers.id, chores.assigneeMemberId))
      .leftJoin(users, eq(users.id, roomMembers.userId));
  }

  private async getChore(tx: Transaction, roomId: string, id: string) {
    const [row] = await this.selectChores(tx).where(
      and(visible(roomId), eq(chores.id, id)),
    );
    if (!row) throw new NotFoundException('Chore not found');
    return toChore(row, this.fileUrls);
  }

  private async lockChore(tx: Transaction, roomId: string, id: string) {
    const [row] = await tx
      .select({
        id: chores.id,
        status: chores.status,
        rotationId: chores.rotationId,
        dueAt: chores.dueAt,
        assigneeMemberId: chores.assigneeMemberId,
      })
      .from(chores)
      .where(and(visible(roomId), eq(chores.id, id)))
      .for('update');
    if (!row) throw new NotFoundException('Chore not found');
    if (row.status !== 'TODO')
      throw new ConflictException('Chore already submitted');
    return row;
  }

  private async checkWriter(tx: Transaction, member: RoomMembership) {
    // Membership changes and room archiving take an exclusive lock on the room.
    const [room] = await tx
      .select({ status: rooms.status })
      .from(rooms)
      .where(eq(rooms.id, member.roomId))
      .for('share');
    if (room?.status !== 'ACTIVE') throw new ForbiddenException();
    const [current] = await tx
      .select({ role: roomMembers.role, permissions: roomMembers.permissions })
      .from(roomMembers)
      .where(
        and(eq(roomMembers.id, member.id), eq(roomMembers.status, 'ACTIVE')),
      );
    if (!current || !canAssign(current)) throw new ForbiddenException();
  }

  private async checkAssignee(
    tx: Transaction,
    roomId: string,
    memberId: string,
  ) {
    const [assignee] = await tx
      .select({ id: roomMembers.id })
      .from(roomMembers)
      .where(
        and(
          eq(roomMembers.roomId, roomId),
          eq(roomMembers.id, memberId),
          eq(roomMembers.status, 'ACTIVE'),
        ),
      );
    if (!assignee)
      throw new UnprocessableEntityException(
        'Assignee must be active in this room',
      );
  }
}

function toChore(
  {
    assigneeId,
    assigneeName,
    assigneeAvatar,
    assigneeAvatarFileId,
    ...chore
  }: Omit<ChoreDto, 'assignee'> & {
    assigneeId: string | null;
    assigneeName: string | null;
    assigneeAvatar: string | null;
    assigneeAvatarFileId: string | null;
  },
  fileUrls: FileUrlSigner,
): ChoreDto {
  return {
    ...chore,
    assignee:
      assigneeId && assigneeName !== null
        ? {
            id: assigneeId,
            name: assigneeName,
            avatarUrl: fileUrls.resolveAvatarUrl(
              assigneeAvatarFileId,
              assigneeAvatar,
            ),
          }
        : null,
  };
}
