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
import { and, asc, eq, sql } from 'drizzle-orm';
import type { RoomMembership } from '../../common/guards/access.types.js';
import type { Database, Transaction } from '../../database/database.types.js';
import {
  files,
  roomDeposits,
  roomMembers,
  rooms,
  users,
} from '../../database/schema/index.js';
import { ChatGateway } from '../chat/chat.gateway.js';
import { FileUrlSigner } from '../files/file-url-signer.js';
import { formatVnd } from '../notifications/format.js';
import { MembersService } from '../members/members.service.js';
import { NotificationsService } from '../notifications/notifications.service.js';
import { lockOwnedRoom } from '../rooms/room-lock.js';
import type {
  DepositStatus,
  RoomDepositsDto,
  SetMemberDepositDto,
  SubmitDepositDto,
} from './deposits.dto.js';

type Deposit = typeof roomDeposits.$inferSelect;

/** A transfer the member proved is settled; the owner's own records can be corrected. */
const isLocked = (deposit: Pick<Deposit, 'status' | 'proofFileId'>) =>
  deposit.status === 'PENDING' ||
  (deposit.status === 'PAID' && deposit.proofFileId !== null);

/**
 * F26 room deposit: the owner sets who puts down how much, the member proves
 * the transfer and the owner confirms it. The landlord holds the money, so
 * nothing here moves balances, the fund or the reports.
 */
@Injectable()
export class DepositsService {
  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(ChatGateway) private readonly events: ChatGateway,
    @Inject(NotificationsService)
    private readonly notifications: NotificationsService,
    @Inject(FileUrlSigner) private readonly fileUrls: FileUrlSigner,
    @Inject(MembersService) members: MembersService,
  ) {
    members.onDeparture((roomId) =>
      this.events.publish('deposit:changed', { roomId }),
    );
  }

  async list(member: RoomMembership): Promise<RoomDepositsDto> {
    const rows = await this.db
      .select({
        memberId: roomMembers.id,
        displayName: users.displayName,
        avatarUrl: users.avatarUrl,
        avatarFileId: users.avatarFileId,
        ownerMemberId: rooms.ownerMemberId,
        defaultAmount: rooms.defaultDeposit,
        deposit: roomDeposits,
      })
      .from(roomMembers)
      .innerJoin(rooms, eq(rooms.id, roomMembers.roomId))
      .innerJoin(users, eq(users.id, roomMembers.userId))
      .leftJoin(roomDeposits, eq(roomDeposits.memberId, roomMembers.id))
      .where(
        and(
          eq(roomMembers.roomId, member.roomId),
          eq(roomMembers.status, 'ACTIVE'),
        ),
      )
      .orderBy(
        asc(roomMembers.role),
        asc(roomMembers.joinedAt),
        asc(roomMembers.id),
      );
    const ownerMemberId = rows[0]?.ownerMemberId;
    if (!ownerMemberId) {
      throw new ForbiddenException('Active room membership is required');
    }
    const canManage = ownerMemberId === member.id;
    return {
      defaultAmount: rows[0].defaultAmount,
      myMemberId: member.id,
      canManage,
      ownerMemberId,
      members: rows.map(({ deposit, ...row }) => ({
        memberId: row.memberId,
        displayName: row.displayName,
        avatarUrl: this.fileUrls.resolveAvatarUrl(
          row.avatarFileId,
          row.avatarUrl,
        ),
        isOwner: row.memberId === ownerMemberId,
        amount: deposit?.amount ?? 0,
        // Only departed members have a cancelled deposit.
        status: (deposit?.status as DepositStatus | undefined) ?? null,
        proofFileId: deposit?.proofFileId ?? null,
        rejectReason: deposit?.rejectReason ?? null,
        paidAt: deposit?.paidAt ?? null,
        canEdit: canManage && !(deposit && isLocked(deposit)),
        canReview: canManage && deposit?.status === 'PENDING',
      })),
    };
  }

  /** Only affects members who join later. */
  async setDefault(
    owner: RoomMembership,
    amount: number,
  ): Promise<RoomDepositsDto> {
    await this.db.transaction(async (tx) => {
      const room = await lockOwnedRoom(tx, owner);
      await tx
        .update(rooms)
        .set({ defaultDeposit: amount })
        .where(eq(rooms.id, room.id));
    });
    return this.changed(owner);
  }

  async setForMember(
    owner: RoomMembership,
    rawMemberId: string,
    { amount, paid = false }: SetMemberDepositDto,
  ): Promise<RoomDepositsDto> {
    const memberId = rawMemberId.toLowerCase();
    if (paid && amount === 0) {
      throw new BadRequestException({
        message: 'A paid deposit needs an amount',
        details: [{ field: 'amount', message: 'amount must be above 0' }],
      });
    }
    const before = await this.db.transaction(async (tx) => {
      await lockOwnedRoom(tx, owner);
      const [target] = await tx
        .select({ id: roomMembers.id })
        .from(roomMembers)
        .where(
          and(
            eq(roomMembers.roomId, owner.roomId),
            eq(roomMembers.id, memberId),
            eq(roomMembers.status, 'ACTIVE'),
          ),
        );
      if (!target) throw new NotFoundException('Active room member not found');
      const [current] = await tx
        .select()
        .from(roomDeposits)
        .where(eq(roomDeposits.memberId, memberId))
        .for('update');
      if (current && isLocked(current)) {
        throw new ConflictException(
          current.status === 'PENDING'
            ? 'Confirm or reject the transfer first'
            : 'This deposit is already paid',
        );
      }
      if (amount === 0) {
        await tx
          .delete(roomDeposits)
          .where(eq(roomDeposits.memberId, memberId));
        return current;
      }
      const values = {
        amount,
        status: paid ? ('PAID' as const) : ('UNPAID' as const),
        rejectReason: null,
        confirmedByMemberId: paid ? owner.id : null,
        paidAt: paid ? (current?.paidAt ?? new Date()) : null,
      };
      await tx
        .insert(roomDeposits)
        .values({ roomId: owner.roomId, memberId, ...values })
        .onConflictDoUpdate({
          target: roomDeposits.memberId,
          set: { ...values, updatedAt: new Date() },
        });
      return current;
    });

    const asked = amount > 0 && !paid;
    const same = before?.amount === amount;
    if (memberId !== owner.id && amount > 0) {
      if (asked && !(same && before?.status === 'UNPAID')) {
        await this.notifications.notifyMembers([memberId], {
          roomId: owner.roomId,
          type: 'deposit.requested',
          title: 'Nộp tiền cọc phòng',
          body: `Tiền cọc của bạn là ${formatVnd(amount)}. Chuyển cho chủ phòng rồi gửi ảnh minh chứng.`,
          data: { memberId },
          actorUserId: owner.userId,
        });
      } else if (paid && !(same && before?.status === 'PAID')) {
        await this.notifyConfirmed(owner, memberId, amount);
      }
    }
    return this.changed(owner);
  }

  /** The member sends the transfer screenshot for the owner to check. */
  async submit(
    member: RoomMembership,
    dto: SubmitDepositDto,
  ): Promise<RoomDepositsDto> {
    const proofFileId = dto.proofFileId.toLowerCase();
    await this.db.transaction(async (tx) => {
      const deposit = await lockDeposit(tx, member.roomId, member.id);
      if (deposit.status !== 'UNPAID') {
        throw new ConflictException('This deposit is not waiting for payment');
      }
      if (deposit.amount !== dto.amount) {
        throw new ConflictException('The deposit amount has changed');
      }
      const [file] = await tx
        .select({ id: files.id })
        .from(files)
        .where(and(eq(files.id, proofFileId), eq(files.roomId, member.roomId)));
      if (!file) {
        const message = 'proofFileId must be a file uploaded to this room';
        throw new UnprocessableEntityException({
          message,
          details: [{ field: 'proofFileId', message }],
        });
      }
      await tx
        .update(roomDeposits)
        .set({
          status: 'PENDING',
          proofFileId,
          submittedAt: sql`clock_timestamp()`,
          rejectReason: null,
        })
        .where(eq(roomDeposits.memberId, member.id));
    });

    const result = await this.changed(member);
    const me = result.members.find((row) => row.memberId === member.id);
    if (result.ownerMemberId !== member.id) {
      await this.notifications.notifyMembers([result.ownerMemberId], {
        roomId: member.roomId,
        type: 'deposit.submitted',
        title: 'Xác nhận tiền cọc',
        body: `${me?.displayName ?? 'Một thành viên'} báo đã chuyển ${formatVnd(dto.amount)} tiền cọc`,
        data: { memberId: member.id },
        actorUserId: member.userId,
      });
    }
    return result;
  }

  /** The member takes the proof back, e.g. after sending the wrong photo. */
  async withdraw(member: RoomMembership): Promise<RoomDepositsDto> {
    await this.db.transaction(async (tx) => {
      const deposit = await lockDeposit(tx, member.roomId, member.id);
      requirePending(deposit);
      await tx
        .update(roomDeposits)
        .set({ status: 'UNPAID', proofFileId: null, submittedAt: null })
        .where(eq(roomDeposits.memberId, member.id));
    });
    return this.changed(member);
  }

  async confirm(
    owner: RoomMembership,
    rawMemberId: string,
  ): Promise<RoomDepositsDto> {
    const memberId = rawMemberId.toLowerCase();
    const amount = await this.db.transaction(async (tx) => {
      await lockOwnedRoom(tx, owner);
      const deposit = await lockDeposit(tx, owner.roomId, memberId);
      requirePending(deposit);
      await tx
        .update(roomDeposits)
        .set({
          status: 'PAID',
          confirmedByMemberId: owner.id,
          paidAt: sql`clock_timestamp()`,
        })
        .where(eq(roomDeposits.memberId, memberId));
      return deposit.amount;
    });
    await this.notifyConfirmed(owner, memberId, amount);
    return this.changed(owner);
  }

  async reject(
    owner: RoomMembership,
    rawMemberId: string,
    reason: string,
  ): Promise<RoomDepositsDto> {
    const memberId = rawMemberId.toLowerCase();
    await this.db.transaction(async (tx) => {
      await lockOwnedRoom(tx, owner);
      const deposit = await lockDeposit(tx, owner.roomId, memberId);
      requirePending(deposit);
      await tx
        .update(roomDeposits)
        .set({
          status: 'UNPAID',
          proofFileId: null,
          submittedAt: null,
          rejectReason: reason,
        })
        .where(eq(roomDeposits.memberId, memberId));
    });
    await this.notifications.notifyMembers([memberId], {
      roomId: owner.roomId,
      type: 'deposit.rejected',
      title: 'Tiền cọc chưa được xác nhận',
      body: reason,
      data: { memberId },
      actorUserId: owner.userId,
    });
    return this.changed(owner);
  }

  private notifyConfirmed(
    owner: RoomMembership,
    memberId: string,
    amount: number,
  ) {
    return this.notifications.notifyMembers([memberId], {
      roomId: owner.roomId,
      type: 'deposit.confirmed',
      title: 'Đã xác nhận tiền cọc',
      body: `Chủ phòng đã ghi nhận ${formatVnd(amount)} tiền cọc của bạn`,
      data: { memberId },
      actorUserId: owner.userId,
    });
  }

  private changed(viewer: RoomMembership): Promise<RoomDepositsDto> {
    this.events.publish('deposit:changed', { roomId: viewer.roomId });
    return this.list(viewer);
  }
}

async function lockDeposit(
  tx: Transaction,
  roomId: string,
  memberId: string,
): Promise<Deposit> {
  const [deposit] = await tx
    .select()
    .from(roomDeposits)
    .where(
      and(eq(roomDeposits.roomId, roomId), eq(roomDeposits.memberId, memberId)),
    )
    .for('update');
  if (!deposit) throw new NotFoundException('No deposit is asked for');
  return deposit;
}

function requirePending(deposit: Deposit) {
  if (deposit.status !== 'PENDING') {
    throw new ConflictException('This deposit has no transfer to review');
  }
}
