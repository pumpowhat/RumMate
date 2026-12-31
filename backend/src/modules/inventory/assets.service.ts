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
  desc,
  DrizzleQueryError,
  eq,
  inArray,
  isNull,
  like,
  or,
  sql,
} from 'drizzle-orm';
import { alias } from 'drizzle-orm/pg-core';
import { DatabaseError } from 'pg';
import {
  Permission,
  type RoomMembership,
} from '../../common/guards/access.types.js';
import type { Database, Transaction } from '../../database/database.types.js';
import {
  assetLoans,
  assets,
  files,
  roomMembers,
  rooms,
  users,
} from '../../database/schema/index.js';
import { ChatGateway } from '../chat/chat.gateway.js';
import { FileUrlSigner } from '../files/file-url-signer.js';
import { NotificationsService } from '../notifications/notifications.service.js';
import { currentLocalDate } from '../stays/stay-days.js';
import type {
  AssetActiveLoanDto,
  AssetDto,
  AssetListResponseDto,
  AssetLoanDto,
  AssetLoansResponseDto,
  AssetMemberDto,
  CreateAssetDto,
  CreateAssetLoanDto,
  ListAssetsQueryDto,
  UpdateAssetConditionDto,
  UpdateAssetDto,
} from './assets.dto.js';
import {
  canBorrowAsset,
  canDecideAssetLoan,
  hasInventoryManagePermission,
} from './inventory.rules.js';

type Db = Database | Transaction;

const ownerMember = alias(roomMembers, 'asset_owner');
const ownerUser = alias(users, 'asset_owner_user');
const borrowerMember = alias(roomMembers, 'asset_borrower');
const borrowerUser = alias(users, 'asset_borrower_user');

/** A pending request that an asset change closed without anyone deciding it. */
interface DeclinedRequest {
  loanId: string;
  borrowerMemberId: string;
}

const declinedRequest = {
  loanId: assetLoans.id,
  borrowerMemberId: assetLoans.borrowerMemberId,
};

function isUniqueViolation(error: unknown): boolean {
  return (
    error instanceof DrizzleQueryError &&
    error.cause instanceof DatabaseError &&
    error.cause.code === '23505'
  );
}

@Injectable()
export class AssetsService {
  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(ChatGateway) private readonly events: ChatGateway,
    @Inject(NotificationsService)
    private readonly notifications: NotificationsService,
    @Inject(FileUrlSigner) private readonly fileUrls: FileUrlSigner,
  ) {}

  async list(
    actor: RoomMembership,
    query: ListAssetsQueryDto,
  ): Promise<AssetListResponseDto> {
    const today = currentLocalDate();
    const rows = await this.selectAssets(this.db)
      .where(
        and(
          eq(assets.roomId, actor.roomId),
          isNull(assets.archivedAt),
          query.owner === 'shared'
            ? isNull(assets.ownerMemberId)
            : query.owner === 'me'
              ? eq(assets.ownerMemberId, actor.id)
              : undefined,
          query.condition === 'REPAIR'
            ? inArray(assets.condition, ['NEEDS_REPAIR', 'BROKEN'])
            : query.condition
              ? eq(assets.condition, query.condition)
              : undefined,
        ),
      )
      .orderBy(asc(assets.name), asc(assets.id));

    const assetIds = rows.map((row) => row.id);
    const activeLoansByAsset = new Map<string, AssetActiveLoanDto>();
    const pendingByAsset = new Map<string, string>();

    if (assetIds.length > 0) {
      const loanRows = await this.db
        .select({
          id: assetLoans.id,
          assetId: assetLoans.assetId,
          status: assetLoans.status,
          dueOn: assetLoans.dueOn,
          borrowerMemberId: borrowerMember.id,
          borrowerName: borrowerUser.displayName,
          borrowerAvatarFileId: borrowerUser.avatarFileId,
          borrowerAvatarUrl: borrowerUser.avatarUrl,
        })
        .from(assetLoans)
        .innerJoin(
          borrowerMember,
          eq(borrowerMember.id, assetLoans.borrowerMemberId),
        )
        .innerJoin(borrowerUser, eq(borrowerUser.id, borrowerMember.userId))
        .where(
          and(
            eq(assetLoans.roomId, actor.roomId),
            inArray(assetLoans.assetId, assetIds),
            or(
              inArray(assetLoans.status, ['BORROWED', 'RETURN_PENDING']),
              and(
                eq(assetLoans.status, 'PENDING'),
                eq(assetLoans.borrowerMemberId, actor.id),
              ),
            ),
          ),
        );

      for (const loan of loanRows) {
        if (loan.status === 'PENDING') {
          pendingByAsset.set(loan.assetId, loan.id);
        } else if (
          loan.status === 'BORROWED' ||
          loan.status === 'RETURN_PENDING'
        ) {
          activeLoansByAsset.set(loan.assetId, {
            id: loan.id,
            status: loan.status,
            dueOn: loan.dueOn,
            isOverdue: loan.status === 'BORROWED' && loan.dueOn < today,
            borrower: this.toMember({
              id: loan.borrowerMemberId,
              name: loan.borrowerName,
              avatarFileId: loan.borrowerAvatarFileId,
              avatarUrl: loan.borrowerAvatarUrl,
            }),
          });
        }
      }
    }

    const canManage = hasInventoryManagePermission(actor);
    return {
      items: rows.map((row) =>
        this.toAssetDto(
          row,
          actor,
          activeLoansByAsset.get(row.id) ?? null,
          pendingByAsset.get(row.id) ?? null,
        ),
      ),
      canManage,
      myMemberId: actor.id,
    };
  }

  async create(actor: RoomMembership, dto: CreateAssetDto): Promise<AssetDto> {
    const ownerMemberId = dto.ownerMemberId?.toLowerCase() ?? null;
    const photoFileId = dto.photoFileId?.toLowerCase() ?? null;

    const asset = await this.write(
      actor,
      async (tx, current) => {
        if (ownerMemberId !== null) {
          await this.checkActiveMember(tx, current.roomId, ownerMemberId);
        }
        if (photoFileId !== null) {
          await this.checkRoomImage(tx, current.roomId, photoFileId);
        }

        const [created] = await tx
          .insert(assets)
          .values({
            roomId: current.roomId,
            name: dto.name,
            ownerMemberId,
            photoFileId,
            location: dto.location ?? null,
            condition: dto.condition ?? 'GOOD',
          })
          .returning({ id: assets.id });

        return this.loadAssetDto(tx, current, created.id);
      },
      true,
    );

    this.events.publish('asset:changed', {
      roomId: actor.roomId,
      assetId: asset.id,
    });
    return asset;
  }

  async update(
    actor: RoomMembership,
    id: string,
    dto: UpdateAssetDto,
  ): Promise<AssetDto> {
    const nextOwnerId =
      dto.ownerMemberId !== undefined
        ? (dto.ownerMemberId?.toLowerCase() ?? null)
        : undefined;
    const nextPhotoId =
      dto.photoFileId !== undefined
        ? (dto.photoFileId?.toLowerCase() ?? null)
        : undefined;

    const { asset, declined } = await this.write(
      actor,
      async (tx, current) => {
        const existing = await this.lockActiveAsset(tx, current.roomId, id);
        const patch: Partial<typeof assets.$inferInsert> = {};
        let declined: DeclinedRequest[] = [];

        if (dto.name !== undefined) {
          patch.name = dto.name;
        }
        if (dto.location !== undefined) {
          patch.location = dto.location;
        }
        if (dto.condition !== undefined) {
          patch.condition = dto.condition;
        }

        if (nextOwnerId !== undefined && nextOwnerId !== existing.ownerMemberId) {
          if (await this.hasActiveLoan(tx, current.roomId, existing.id)) {
            throw new ConflictException(
              'Cannot change owner while asset is on loan',
            );
          }
          if (nextOwnerId !== null) {
            await this.checkActiveMember(tx, current.roomId, nextOwnerId);
            declined = await tx
              .update(assetLoans)
              .set({
                status: 'DECLINED',
                decidedByMemberId: current.id,
                decidedAt: sql`greatest(clock_timestamp(), ${assetLoans.requestedAt})`,
              })
              .where(
                and(
                  eq(assetLoans.roomId, current.roomId),
                  eq(assetLoans.assetId, existing.id),
                  eq(assetLoans.borrowerMemberId, nextOwnerId),
                  eq(assetLoans.status, 'PENDING'),
                ),
              )
              .returning(declinedRequest);
          }
          patch.ownerMemberId = nextOwnerId;
        }

        if (nextPhotoId !== undefined && nextPhotoId !== existing.photoFileId) {
          if (nextPhotoId !== null) {
            await this.checkRoomImage(tx, current.roomId, nextPhotoId);
          }
          patch.photoFileId = nextPhotoId;
        }

        if (Object.keys(patch).length > 0) {
          await tx.update(assets).set(patch).where(eq(assets.id, existing.id));
        }

        return {
          asset: await this.loadAssetDto(tx, current, existing.id),
          declined,
        };
      },
      true,
    );

    this.events.publish('asset:changed', {
      roomId: actor.roomId,
      assetId: asset.id,
    });
    await this.notifyAutoDeclined(
      actor,
      asset.id,
      declined,
      `Bạn đã là chủ của ${asset.name} nên yêu cầu mượn được đóng lại`,
    );
    return asset;
  }

  async remove(actor: RoomMembership, id: string): Promise<void> {
    const { name, declined } = await this.write(
      actor,
      async (tx, current) => {
        const existing = await this.lockActiveAsset(tx, current.roomId, id);
        if (await this.hasActiveLoan(tx, current.roomId, existing.id)) {
          throw new ConflictException(
            'Cannot delete an asset currently on loan',
          );
        }

        const declinedRows = await tx
          .update(assetLoans)
          .set({
            status: 'DECLINED',
            decidedByMemberId: current.id,
            decidedAt: sql`greatest(clock_timestamp(), ${assetLoans.requestedAt})`,
          })
          .where(
            and(
              eq(assetLoans.roomId, current.roomId),
              eq(assetLoans.assetId, existing.id),
              eq(assetLoans.status, 'PENDING'),
            ),
          )
          .returning(declinedRequest);

        await tx
          .update(assets)
          .set({ archivedAt: sql`clock_timestamp()` })
          .where(eq(assets.id, existing.id));
        return { name: existing.name, declined: declinedRows };
      },
      true,
    );

    this.events.publish('asset:changed', {
      roomId: actor.roomId,
      assetId: id,
    });
    await this.notifyAutoDeclined(
      actor,
      id,
      declined,
      `${name} đã được xoá khỏi phòng nên yêu cầu mượn bị từ chối`,
    );
  }

  async updateCondition(
    actor: RoomMembership,
    id: string,
    dto: UpdateAssetConditionDto,
  ): Promise<AssetDto> {
    const asset = await this.write(
      actor,
      async (tx, current) => {
        const existing = await this.lockActiveAsset(tx, current.roomId, id);
        await tx
          .update(assets)
          .set({ condition: dto.condition })
          .where(eq(assets.id, existing.id));
        return this.loadAssetDto(tx, current, existing.id);
      },
      false,
    );

    this.events.publish('asset:changed', {
      roomId: actor.roomId,
      assetId: asset.id,
    });
    return asset;
  }

  async requestLoan(
    actor: RoomMembership,
    assetId: string,
    dto: CreateAssetLoanDto,
  ): Promise<AssetLoanDto> {
    const today = currentLocalDate();
    if (dto.dueOn < today) {
      throw new BadRequestException('Due date cannot be in the past');
    }

    const result = await this.write(
      actor,
      async (tx, current) => {
        const asset = await this.lockActiveAsset(tx, current.roomId, assetId);
        if (!canBorrowAsset(current.id, asset)) {
          throw new UnprocessableEntityException('Cannot borrow your own asset');
        }
        if (await this.hasActiveLoan(tx, current.roomId, asset.id)) {
          throw new ConflictException('Asset is already on loan');
        }

        const [existingPending] = await tx
          .select({ id: assetLoans.id })
          .from(assetLoans)
          .where(
            and(
              eq(assetLoans.roomId, current.roomId),
              eq(assetLoans.assetId, asset.id),
              eq(assetLoans.borrowerMemberId, current.id),
              eq(assetLoans.status, 'PENDING'),
            ),
          )
          .limit(1);
        if (existingPending) {
          throw new ConflictException(
            'You already have a pending request for this asset',
          );
        }

        let createdId: string;
        try {
          const [inserted] = await tx
            .insert(assetLoans)
            .values({
              roomId: current.roomId,
              assetId: asset.id,
              borrowerMemberId: current.id,
              status: 'PENDING',
              dueOn: dto.dueOn,
            })
            .returning({ id: assetLoans.id });
          createdId = inserted.id;
        } catch (error) {
          if (isUniqueViolation(error)) {
            throw new ConflictException(
              'You already have a pending request for this asset',
            );
          }
          throw error;
        }

        const loan = await this.loadLoanDto(tx, current, createdId, today);
        return { loan, assetOwnerMemberId: asset.ownerMemberId };
      },
      false,
    );

    this.events.publish('asset:changed', {
      roomId: actor.roomId,
      assetId: result.loan.assetId,
      loanId: result.loan.id,
    });
    await this.notifyAssetDeciders(result.assetOwnerMemberId, {
      roomId: actor.roomId,
      type: 'asset.loan_requested',
      title: `Yêu cầu mượn: ${result.loan.assetName}`,
      body: `${result.loan.borrower.name} muốn mượn ${result.loan.assetName} đến ${result.loan.dueOn}`,
      data: { assetId: result.loan.assetId, loanId: result.loan.id },
      actorUserId: actor.userId,
    });

    return result.loan;
  }

  async listLoans(actor: RoomMembership): Promise<AssetLoansResponseDto> {
    const today = currentLocalDate();
    const canManage = hasInventoryManagePermission(actor);

    const rows = await this.selectLoans(this.db)
      .where(
        and(
          eq(assetLoans.roomId, actor.roomId),
          isNull(assets.archivedAt),
          eq(borrowerMember.status, 'ACTIVE'),
          inArray(assetLoans.status, ['PENDING', 'BORROWED', 'RETURN_PENDING']),
          or(
            eq(assetLoans.borrowerMemberId, actor.id),
            eq(assets.ownerMemberId, actor.id),
            canManage ? isNull(assets.ownerMemberId) : undefined,
          ),
        ),
      )
      .orderBy(desc(assetLoans.requestedAt), desc(assetLoans.id));

    const pendingApproval: AssetLoanDto[] = [];
    const returnConfirmation: AssetLoanDto[] = [];
    const myLoans: AssetLoanDto[] = [];

    for (const row of rows) {
      const dto = this.toLoanDto(row, actor, today);
      if (dto.canDecide) {
        pendingApproval.push(dto);
      }
      if (dto.canConfirmReturn) {
        returnConfirmation.push(dto);
      }
      if (row.borrowerMemberId === actor.id) {
        myLoans.push(dto);
      }
    }

    returnConfirmation.sort((a, b) => {
      const aTime = a.returnRequestedAt ?? a.requestedAt;
      const bTime = b.returnRequestedAt ?? b.requestedAt;
      if (aTime !== bTime) {
        return bTime.localeCompare(aTime);
      }
      return b.id.localeCompare(a.id);
    });

    myLoans.sort((a, b) => {
      if (a.dueOn !== b.dueOn) {
        return a.dueOn.localeCompare(b.dueOn);
      }
      if (a.requestedAt !== b.requestedAt) {
        return b.requestedAt.localeCompare(a.requestedAt);
      }
      return b.id.localeCompare(a.id);
    });

    return {
      pendingApproval,
      returnConfirmation,
      myLoans,
      myMemberId: actor.id,
      canManage,
    };
  }

  async approveLoan(
    actor: RoomMembership,
    loanId: string,
  ): Promise<AssetLoanDto> {
    const result = await this.write(
      actor,
      async (tx, current) => {
        const { asset, loan } = await this.lockAssetAndLoan(
          tx,
          current.roomId,
          loanId,
        );
        if (!canDecideAssetLoan(current, asset)) {
          throw new ForbiddenException(
            'You do not have permission to approve this loan',
          );
        }
        if (asset.archivedAt !== null) {
          throw new ConflictException('Asset has been archived');
        }
        if (loan.status !== 'PENDING') {
          throw new ConflictException('Loan request is no longer pending');
        }

        const [borrower] = await tx
          .select({ id: roomMembers.id })
          .from(roomMembers)
          .where(
            and(
              eq(roomMembers.roomId, current.roomId),
              eq(roomMembers.id, loan.borrowerMemberId),
              eq(roomMembers.status, 'ACTIVE'),
            ),
          );
        if (!borrower) {
          throw new ConflictException('Borrower is no longer an active member');
        }

        if (asset.ownerMemberId === loan.borrowerMemberId) {
          throw new UnprocessableEntityException(
            'Owner cannot borrow their own asset',
          );
        }

        const today = currentLocalDate();
        if (loan.dueOn < today) {
          throw new UnprocessableEntityException(
            'Loan due date has already passed',
          );
        }

        if (await this.hasActiveLoan(tx, current.roomId, asset.id)) {
          throw new ConflictException('Asset is already on loan');
        }

        try {
          await tx
            .update(assetLoans)
            .set({
              status: 'BORROWED',
              decidedByMemberId: current.id,
              decidedAt: sql`greatest(clock_timestamp(), ${assetLoans.requestedAt})`,
            })
            .where(eq(assetLoans.id, loan.id));
        } catch (error) {
          if (isUniqueViolation(error)) {
            throw new ConflictException('Asset is already on loan');
          }
          throw error;
        }

        const dto = await this.loadLoanDto(tx, current, loan.id, today);
        return { dto, borrowerMemberId: loan.borrowerMemberId };
      },
      false,
    );

    this.events.publish('asset:changed', {
      roomId: actor.roomId,
      assetId: result.dto.assetId,
      loanId: result.dto.id,
    });
    await this.notifications.notifyMembers([result.borrowerMemberId], {
      roomId: actor.roomId,
      type: 'asset.loan_approved',
      title: 'Đã duyệt mượn tài sản',
      body: `Yêu cầu mượn ${result.dto.assetName} đã được chấp thuận (hạn trả ${result.dto.dueOn})`,
      data: { assetId: result.dto.assetId, loanId: result.dto.id },
      actorUserId: actor.userId,
    });

    return result.dto;
  }

  async declineLoan(
    actor: RoomMembership,
    loanId: string,
  ): Promise<AssetLoanDto> {
    const result = await this.write(
      actor,
      async (tx, current) => {
        const { asset, loan } = await this.lockAssetAndLoan(
          tx,
          current.roomId,
          loanId,
        );
        if (!canDecideAssetLoan(current, asset)) {
          throw new ForbiddenException(
            'You do not have permission to decline this loan',
          );
        }
        if (loan.status !== 'PENDING') {
          throw new ConflictException('Loan request is no longer pending');
        }

        await tx
          .update(assetLoans)
          .set({
            status: 'DECLINED',
            decidedByMemberId: current.id,
            decidedAt: sql`greatest(clock_timestamp(), ${assetLoans.requestedAt})`,
          })
          .where(eq(assetLoans.id, loan.id));

        const dto = await this.loadLoanDto(
          tx,
          current,
          loan.id,
          currentLocalDate(),
        );
        return { dto, borrowerMemberId: loan.borrowerMemberId };
      },
      false,
    );

    this.events.publish('asset:changed', {
      roomId: actor.roomId,
      assetId: result.dto.assetId,
      loanId: result.dto.id,
    });
    await this.notifications.notifyMembers([result.borrowerMemberId], {
      roomId: actor.roomId,
      type: 'asset.loan_declined',
      title: 'Đã từ chối yêu cầu mượn',
      body: `Yêu cầu mượn ${result.dto.assetName} đã bị từ chối`,
      data: { assetId: result.dto.assetId, loanId: result.dto.id },
      actorUserId: actor.userId,
    });

    return result.dto;
  }

  async returnLoan(
    actor: RoomMembership,
    loanId: string,
  ): Promise<AssetLoanDto> {
    const result = await this.write(
      actor,
      async (tx, current) => {
        const { asset, loan } = await this.lockAssetAndLoan(
          tx,
          current.roomId,
          loanId,
        );
        if (loan.borrowerMemberId !== current.id) {
          throw new ForbiddenException(
            'Only the borrower can report returning this asset',
          );
        }
        if (loan.status !== 'BORROWED') {
          throw new ConflictException('Asset is not currently borrowed');
        }

        await tx
          .update(assetLoans)
          .set({
            status: 'RETURN_PENDING',
            returnRequestedAt: sql`greatest(clock_timestamp(), ${assetLoans.decidedAt})`,
          })
          .where(eq(assetLoans.id, loan.id));

        const dto = await this.loadLoanDto(
          tx,
          current,
          loan.id,
          currentLocalDate(),
        );
        return { dto, assetOwnerMemberId: asset.ownerMemberId };
      },
      false,
    );

    this.events.publish('asset:changed', {
      roomId: actor.roomId,
      assetId: result.dto.assetId,
      loanId: result.dto.id,
    });
    await this.notifyAssetDeciders(result.assetOwnerMemberId, {
      roomId: actor.roomId,
      type: 'asset.return_requested',
      title: `Đã báo trả: ${result.dto.assetName}`,
      body: `${result.dto.borrower.name} đã báo trả ${result.dto.assetName}. Vui lòng xác nhận đã nhận lại.`,
      data: { assetId: result.dto.assetId, loanId: result.dto.id },
      actorUserId: actor.userId,
    });

    return result.dto;
  }

  async confirmReturnLoan(
    actor: RoomMembership,
    loanId: string,
  ): Promise<AssetLoanDto> {
    const result = await this.write(
      actor,
      async (tx, current) => {
        const { asset, loan } = await this.lockAssetAndLoan(
          tx,
          current.roomId,
          loanId,
        );
        if (!canDecideAssetLoan(current, asset)) {
          throw new ForbiddenException(
            'You do not have permission to confirm this return',
          );
        }
        if (loan.status !== 'RETURN_PENDING') {
          throw new ConflictException(
            'Return has not been reported for this loan',
          );
        }

        await tx
          .update(assetLoans)
          .set({
            status: 'RETURNED',
            returnConfirmedByMemberId: current.id,
            returnedAt: sql`greatest(clock_timestamp(), ${assetLoans.returnRequestedAt})`,
          })
          .where(eq(assetLoans.id, loan.id));

        const dto = await this.loadLoanDto(
          tx,
          current,
          loan.id,
          currentLocalDate(),
        );
        return { dto, borrowerMemberId: loan.borrowerMemberId };
      },
      false,
    );

    this.events.publish('asset:changed', {
      roomId: actor.roomId,
      assetId: result.dto.assetId,
      loanId: result.dto.id,
    });
    await this.notifications.notifyMembers([result.borrowerMemberId], {
      roomId: actor.roomId,
      type: 'asset.return_confirmed',
      title: 'Đã xác nhận trả tài sản',
      body: `Đã xác nhận nhận lại ${result.dto.assetName}`,
      data: { assetId: result.dto.assetId, loanId: result.dto.id },
      actorUserId: actor.userId,
    });

    return result.dto;
  }

  private selectAssets(db: Db) {
    return db
      .select({
        id: assets.id,
        name: assets.name,
        location: assets.location,
        condition: assets.condition,
        photoFileId: assets.photoFileId,
        ownerMemberId: assets.ownerMemberId,
        createdAt: assets.createdAt,
        ownerName: ownerUser.displayName,
        ownerAvatarFileId: ownerUser.avatarFileId,
        ownerAvatarUrl: ownerUser.avatarUrl,
      })
      .from(assets)
      .leftJoin(ownerMember, eq(ownerMember.id, assets.ownerMemberId))
      .leftJoin(ownerUser, eq(ownerUser.id, ownerMember.userId));
  }

  private selectLoans(db: Db) {
    return db
      .select({
        id: assetLoans.id,
        assetId: assetLoans.assetId,
        assetName: assets.name,
        assetPhotoFileId: assets.photoFileId,
        assetLocation: assets.location,
        assetOwnerMemberId: assets.ownerMemberId,
        ownerName: ownerUser.displayName,
        ownerAvatarFileId: ownerUser.avatarFileId,
        ownerAvatarUrl: ownerUser.avatarUrl,
        borrowerMemberId: borrowerMember.id,
        borrowerName: borrowerUser.displayName,
        borrowerAvatarFileId: borrowerUser.avatarFileId,
        borrowerAvatarUrl: borrowerUser.avatarUrl,
        status: assetLoans.status,
        dueOn: assetLoans.dueOn,
        requestedAt: assetLoans.requestedAt,
        decidedAt: assetLoans.decidedAt,
        returnRequestedAt: assetLoans.returnRequestedAt,
        returnedAt: assetLoans.returnedAt,
      })
      .from(assetLoans)
      .innerJoin(assets, eq(assets.id, assetLoans.assetId))
      .innerJoin(
        borrowerMember,
        eq(borrowerMember.id, assetLoans.borrowerMemberId),
      )
      .innerJoin(borrowerUser, eq(borrowerUser.id, borrowerMember.userId))
      .leftJoin(ownerMember, eq(ownerMember.id, assets.ownerMemberId))
      .leftJoin(ownerUser, eq(ownerUser.id, ownerMember.userId));
  }

  private async loadAssetDto(
    tx: Transaction,
    actor: RoomMembership,
    assetId: string,
  ): Promise<AssetDto> {
    const today = currentLocalDate();
    const [row] = await this.selectAssets(tx).where(
      and(eq(assets.roomId, actor.roomId), eq(assets.id, assetId)),
    );
    if (!row) {
      throw new NotFoundException('Asset not found');
    }

    const loanRows = await tx
      .select({
        id: assetLoans.id,
        status: assetLoans.status,
        dueOn: assetLoans.dueOn,
        borrowerMemberId: borrowerMember.id,
        borrowerName: borrowerUser.displayName,
        borrowerAvatarFileId: borrowerUser.avatarFileId,
        borrowerAvatarUrl: borrowerUser.avatarUrl,
      })
      .from(assetLoans)
      .innerJoin(
        borrowerMember,
        eq(borrowerMember.id, assetLoans.borrowerMemberId),
      )
      .innerJoin(borrowerUser, eq(borrowerUser.id, borrowerMember.userId))
      .where(
        and(
          eq(assetLoans.roomId, actor.roomId),
          eq(assetLoans.assetId, assetId),
          or(
            inArray(assetLoans.status, ['BORROWED', 'RETURN_PENDING']),
            and(
              eq(assetLoans.status, 'PENDING'),
              eq(assetLoans.borrowerMemberId, actor.id),
            ),
          ),
        ),
      );

    let activeLoan: AssetActiveLoanDto | null = null;
    let myPendingLoanId: string | null = null;
    for (const loan of loanRows) {
      if (loan.status === 'PENDING') {
        myPendingLoanId = loan.id;
      } else if (
        loan.status === 'BORROWED' ||
        loan.status === 'RETURN_PENDING'
      ) {
        activeLoan = {
          id: loan.id,
          status: loan.status,
          dueOn: loan.dueOn,
          isOverdue: loan.status === 'BORROWED' && loan.dueOn < today,
          borrower: this.toMember({
            id: loan.borrowerMemberId,
            name: loan.borrowerName,
            avatarFileId: loan.borrowerAvatarFileId,
            avatarUrl: loan.borrowerAvatarUrl,
          }),
        };
      }
    }

    return this.toAssetDto(row, actor, activeLoan, myPendingLoanId);
  }

  private async loadLoanDto(
    tx: Transaction,
    actor: RoomMembership,
    loanId: string,
    today: string,
  ): Promise<AssetLoanDto> {
    const [row] = await this.selectLoans(tx).where(
      and(eq(assetLoans.roomId, actor.roomId), eq(assetLoans.id, loanId)),
    );
    if (!row) {
      throw new NotFoundException('Asset loan not found');
    }
    return this.toLoanDto(row, actor, today);
  }

  private toAssetDto(
    row: Awaited<ReturnType<AssetsService['selectAssets']>>[number],
    actor: RoomMembership,
    activeLoan: AssetActiveLoanDto | null,
    myPendingLoanId: string | null,
  ): AssetDto {
    const owner =
      row.ownerMemberId !== null && row.ownerName !== null
        ? this.toMember({
            id: row.ownerMemberId,
            name: row.ownerName,
            avatarFileId: row.ownerAvatarFileId,
            avatarUrl: row.ownerAvatarUrl,
          })
        : null;

    return {
      id: row.id,
      name: row.name,
      location: row.location,
      condition: row.condition,
      photoFileId: row.photoFileId,
      photoUrl: row.photoFileId
        ? this.fileUrls.signUrl(row.photoFileId).url
        : null,
      owner,
      activeLoan,
      myPendingLoanId,
      canEdit: hasInventoryManagePermission(actor),
      canBorrow:
        activeLoan === null &&
        myPendingLoanId === null &&
        canBorrowAsset(actor.id, { ownerMemberId: row.ownerMemberId }),
      createdAt: row.createdAt.toISOString(),
    };
  }

  private toLoanDto(
    row: Awaited<ReturnType<AssetsService['selectLoans']>>[number],
    actor: RoomMembership,
    today: string,
  ): AssetLoanDto {
    const assetOwner =
      row.assetOwnerMemberId !== null && row.ownerName !== null
        ? this.toMember({
            id: row.assetOwnerMemberId,
            name: row.ownerName,
            avatarFileId: row.ownerAvatarFileId,
            avatarUrl: row.ownerAvatarUrl,
          })
        : null;
    const canDecideForAsset = canDecideAssetLoan(actor, {
      ownerMemberId: row.assetOwnerMemberId,
    });

    return {
      id: row.id,
      assetId: row.assetId,
      assetName: row.assetName,
      assetPhotoUrl: row.assetPhotoFileId
        ? this.fileUrls.signUrl(row.assetPhotoFileId).url
        : null,
      assetLocation: row.assetLocation,
      assetOwner,
      borrower: this.toMember({
        id: row.borrowerMemberId,
        name: row.borrowerName,
        avatarFileId: row.borrowerAvatarFileId,
        avatarUrl: row.borrowerAvatarUrl,
      }),
      status: row.status,
      dueOn: row.dueOn,
      isOverdue: row.status === 'BORROWED' && row.dueOn < today,
      requestedAt: row.requestedAt.toISOString(),
      decidedAt: row.decidedAt ? row.decidedAt.toISOString() : null,
      returnRequestedAt: row.returnRequestedAt
        ? row.returnRequestedAt.toISOString()
        : null,
      returnedAt: row.returnedAt ? row.returnedAt.toISOString() : null,
      canDecide: row.status === 'PENDING' && canDecideForAsset,
      canReturn:
        row.status === 'BORROWED' && row.borrowerMemberId === actor.id,
      canConfirmReturn: row.status === 'RETURN_PENDING' && canDecideForAsset,
    };
  }

  private toMember(raw: {
    id: string;
    name: string;
    avatarFileId: string | null;
    avatarUrl: string | null;
  }): AssetMemberDto {
    return {
      id: raw.id,
      name: raw.name,
      avatarUrl: this.fileUrls.resolveAvatarUrl(
        raw.avatarFileId,
        raw.avatarUrl,
      ),
    };
  }

  private async notifyAutoDeclined(
    actor: RoomMembership,
    assetId: string,
    declined: DeclinedRequest[],
    body: string,
  ) {
    await Promise.all(
      declined.map(({ loanId, borrowerMemberId }) =>
        this.notifications.notifyMembers([borrowerMemberId], {
          roomId: actor.roomId,
          type: 'asset.loan_declined',
          title: 'Yêu cầu mượn đã đóng',
          body,
          data: { assetId, loanId },
          actorUserId: actor.userId,
        }),
      ),
    );
  }

  private async notifyAssetDeciders(
    assetOwnerMemberId: string | null,
    payload: {
      roomId: string;
      type: string;
      title: string;
      body: string;
      data: Record<string, string>;
      actorUserId: string;
    },
  ) {
    if (assetOwnerMemberId !== null) {
      await this.notifications.notifyMembers([assetOwnerMemberId], payload);
    } else {
      await this.notifications.notifyApprovers(
        Permission.InventoryManage,
        payload,
      );
    }
  }

  private async checkActiveMember(
    tx: Transaction,
    roomId: string,
    memberId: string,
  ) {
    const [target] = await tx
      .select({ id: roomMembers.id })
      .from(roomMembers)
      .where(
        and(
          eq(roomMembers.roomId, roomId),
          eq(roomMembers.id, memberId),
          eq(roomMembers.status, 'ACTIVE'),
        ),
      );
    if (!target) {
      throw new UnprocessableEntityException(
        'Owner must be an active member of this room',
      );
    }
  }

  private async checkRoomImage(
    tx: Transaction,
    roomId: string,
    fileId: string,
  ) {
    const [image] = await tx
      .select({ id: files.id })
      .from(files)
      .where(
        and(
          eq(files.roomId, roomId),
          eq(files.id, fileId),
          like(files.mimeType, 'image/%'),
        ),
      )
      .for('key share');
    if (!image) {
      throw new UnprocessableEntityException(
        'Photo must be an image uploaded to this room',
      );
    }
  }

  private async hasActiveLoan(
    tx: Transaction,
    roomId: string,
    assetId: string,
  ): Promise<boolean> {
    const [active] = await tx
      .select({ id: assetLoans.id })
      .from(assetLoans)
      .where(
        and(
          eq(assetLoans.roomId, roomId),
          eq(assetLoans.assetId, assetId),
          inArray(assetLoans.status, ['BORROWED', 'RETURN_PENDING']),
        ),
      )
      .limit(1);
    return active !== undefined;
  }

  private async lockActiveAsset(tx: Transaction, roomId: string, id: string) {
    const [asset] = await tx
      .select()
      .from(assets)
      .where(
        and(
          eq(assets.roomId, roomId),
          eq(assets.id, id),
          isNull(assets.archivedAt),
        ),
      )
      .for('update');
    if (!asset) {
      throw new NotFoundException('Asset not found');
    }
    return asset;
  }

  private async lockAssetAndLoan(
    tx: Transaction,
    roomId: string,
    loanId: string,
  ) {
    const [ref] = await tx
      .select({ assetId: assetLoans.assetId })
      .from(assetLoans)
      .where(and(eq(assetLoans.roomId, roomId), eq(assetLoans.id, loanId)));
    if (!ref) {
      throw new NotFoundException('Asset loan not found');
    }

    const [asset] = await tx
      .select()
      .from(assets)
      .where(and(eq(assets.roomId, roomId), eq(assets.id, ref.assetId)))
      .for('update');
    if (!asset) {
      throw new NotFoundException('Asset not found');
    }

    const [loan] = await tx
      .select()
      .from(assetLoans)
      .where(and(eq(assetLoans.roomId, roomId), eq(assetLoans.id, loanId)))
      .for('update');
    if (!loan) {
      throw new NotFoundException('Asset loan not found');
    }

    return { asset, loan };
  }

  private write<T>(
    actor: RoomMembership,
    work: (tx: Transaction, member: RoomMembership) => Promise<T>,
    requireManage: boolean,
  ) {
    return this.db.transaction(async (tx) => {
      const [room] = await tx
        .select({ status: rooms.status })
        .from(rooms)
        .where(eq(rooms.id, actor.roomId))
        .for('share');
      if (room?.status !== 'ACTIVE') {
        throw new ForbiddenException();
      }

      const [current] = await tx
        .select({
          id: roomMembers.id,
          roomId: roomMembers.roomId,
          userId: roomMembers.userId,
          role: roomMembers.role,
          status: roomMembers.status,
          permissions: roomMembers.permissions,
        })
        .from(roomMembers)
        .where(
          and(
            eq(roomMembers.roomId, actor.roomId),
            eq(roomMembers.id, actor.id),
            eq(roomMembers.status, 'ACTIVE'),
          ),
        )
        .for('share');
      if (!current) {
        throw new ForbiddenException();
      }
      if (requireManage && !hasInventoryManagePermission(current)) {
        throw new ForbiddenException(
          'You do not have permission to manage assets',
        );
      }

      return work(tx, current);
    });
  }
}
