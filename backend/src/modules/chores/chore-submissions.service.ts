import {
  ConflictException,
  ForbiddenException,
  Inject,
  Injectable,
  NotFoundException,
  UnprocessableEntityException,
} from '@nestjs/common';
import { InjectDrizzle } from '@nestjs/drizzle';
import { and, desc, eq, isNull, like, ne, or, sql, gte } from 'drizzle-orm';
import { alias } from 'drizzle-orm/pg-core';
import {
  Permission,
  type RoomMembership,
} from '../../common/guards/access.types.js';
import type { Database, Transaction } from '../../database/database.types.js';
import {
  choreSubmissions,
  chores,
  files,
  roomMembers,
  rooms,
  users,
} from '../../database/schema/index.js';
import { ChatGateway } from '../chat/chat.gateway.js';
import { FileUrlSigner } from '../files/file-url-signer.js';
import { NotificationsService } from '../notifications/notifications.service.js';
import { cancelChoreSwaps } from './chore-swap-requests.js';
import { ChoreSwapsService } from './chore-swaps.service.js';
import type { ChoreAssigneeDto } from './chores.dto.js';
import type {
  ChoreDetailDto,
  ChoreMemberStatDto,
  ChoreStatsDto,
  ChoreSubmissionDto,
  CreateChoreSubmissionDto,
  RedoChoreSubmissionDto,
} from './chore-submissions.dto.js';
import {
  canReviewSubmission,
  canSubmitChore,
  computeOnTimeRate,
  hasChoreReviewPermission,
  isOnTime,
  isOwnerAutoApprove,
} from './chore-submissions.rules.js';

type Db = Database | Transaction;

const STATS_WINDOW_DAYS = 30;
const DAY_MS = 86_400_000;

const assigneeMember = alias(roomMembers, 'chore_detail_assignee');
const assigneeUser = alias(users, 'chore_detail_assignee_user');
const submitterMember = alias(roomMembers, 'chore_sub_submitter');
const submitterUser = alias(users, 'chore_sub_submitter_user');
const reviewerMember = alias(roomMembers, 'chore_sub_reviewer');
const reviewerUser = alias(users, 'chore_sub_reviewer_user');

const visibleChore = (roomId: string, choreId: string) =>
  and(
    eq(chores.roomId, roomId),
    eq(chores.id, choreId),
    isNull(chores.deletedAt),
  );

@Injectable()
export class ChoreSubmissionsService {
  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(ChatGateway) private readonly events: ChatGateway,
    @Inject(NotificationsService)
    private readonly notifications: NotificationsService,
    @Inject(FileUrlSigner) private readonly fileUrls: FileUrlSigner,
    @Inject(ChoreSwapsService) private readonly swaps: ChoreSwapsService,
  ) {}

  async getDetail(
    actor: RoomMembership,
    choreId: string,
  ): Promise<ChoreDetailDto> {
    const [row] = await this.db
      .select({
        id: chores.id,
        title: chores.title,
        description: chores.description,
        dueAt: chores.dueAt,
        priority: chores.priority,
        status: chores.status,
        rotationId: chores.rotationId,
        assigneeMemberId: chores.assigneeMemberId,
        assigneeName: assigneeUser.displayName,
        assigneeAvatarUrl: assigneeUser.avatarUrl,
        assigneeAvatarFileId: assigneeUser.avatarFileId,
      })
      .from(chores)
      .leftJoin(assigneeMember, eq(assigneeMember.id, chores.assigneeMemberId))
      .leftJoin(assigneeUser, eq(assigneeUser.id, assigneeMember.userId))
      .where(visibleChore(actor.roomId, choreId));
    if (!row) throw new NotFoundException('Chore not found');

    const [latestRow] = await this.selectSubmissions(this.db)
      .where(
        and(
          eq(choreSubmissions.roomId, actor.roomId),
          eq(choreSubmissions.choreId, choreId),
        ),
      )
      .orderBy(desc(choreSubmissions.submittedAt), desc(choreSubmissions.id))
      .limit(1);

    const latestSubmission = latestRow
      ? this.toSubmissionDto(latestRow, row.status)
      : null;
    const canAssign = hasChoreReviewPermission(actor);

    return {
      id: row.id,
      title: row.title,
      description: row.description,
      dueAt: row.dueAt,
      priority: row.priority,
      status: row.status,
      rotationId: row.rotationId,
      assignee: this.toMember(
        row.assigneeMemberId,
        row.assigneeName,
        row.assigneeAvatarFileId,
        row.assigneeAvatarUrl,
      ),
      myMemberId: actor.id,
      canAssign,
      canEdit: canAssign && row.status === 'TODO',
      canSubmit: canSubmitChore(actor, {
        status: row.status,
        assigneeMemberId: row.assigneeMemberId,
      }),
      canReview: latestRow
        ? canReviewSubmission(actor, {
            status: latestRow.status,
            submittedByMemberId: latestRow.submittedByMemberId,
          })
        : false,
      latestSubmission,
    };
  }

  async listSubmissions(
    actor: RoomMembership,
    choreId: string,
  ): Promise<ChoreSubmissionDto[]> {
    const [chore] = await this.db
      .select({ id: chores.id, status: chores.status })
      .from(chores)
      .where(visibleChore(actor.roomId, choreId));
    if (!chore) throw new NotFoundException('Chore not found');

    const rows = await this.selectSubmissions(this.db)
      .where(
        and(
          eq(choreSubmissions.roomId, actor.roomId),
          eq(choreSubmissions.choreId, choreId),
        ),
      )
      .orderBy(desc(choreSubmissions.submittedAt), desc(choreSubmissions.id));

    return rows.map((row) => this.toSubmissionDto(row, chore.status));
  }

  async submit(
    actor: RoomMembership,
    choreId: string,
    dto: CreateChoreSubmissionDto,
  ): Promise<ChoreSubmissionDto> {
    const {
      submissionId,
      choreTitle,
      nextStatus,
      autoApprove,
      reviewerIds,
      submitterName,
      cancelled,
    } = await this.db.transaction(async (tx) => {
      const current = await this.lockActiveMember(tx, actor);
      const chore = await this.lockChore(tx, actor.roomId, choreId);
      if (chore.assigneeMemberId !== current.id) {
        throw new ForbiddenException(
          'Only the assigned member can submit this chore',
        );
      }
      if (chore.status !== 'TODO') {
        throw new ConflictException('Chore is already submitted or completed');
      }
      await this.requireRoomImage(tx, actor.roomId, dto.photoFileId);

      const auto = isOwnerAutoApprove(current);
      const now = new Date();
      const targetStatus = auto ? 'DONE' : 'SUBMITTED';

      const [inserted] = await tx
        .insert(choreSubmissions)
        .values({
          roomId: actor.roomId,
          choreId: chore.id,
          submittedByMemberId: current.id,
          photoFileId: dto.photoFileId,
          reviewerMemberId: auto ? current.id : null,
          status: auto ? 'APPROVED' : 'PENDING',
          note: dto.note ?? null,
          submittedAt: now,
          resolvedAt: auto ? now : null,
        })
        .returning({ id: choreSubmissions.id });

      await tx
        .update(chores)
        .set({ status: targetStatus })
        .where(eq(chores.id, chore.id));
      const cancelled = await cancelChoreSwaps(tx, [chore.id]);

      let notifyIds: string[] = [];
      let name = '';
      if (!auto) {
        const [reviewers, [selfUser]] = await Promise.all([
          tx
            .select({ id: roomMembers.id })
            .from(roomMembers)
            .where(
              and(
                eq(roomMembers.roomId, actor.roomId),
                eq(roomMembers.status, 'ACTIVE'),
                ne(roomMembers.id, current.id),
                or(
                  eq(roomMembers.role, 'OWNER'),
                  sql`${Permission.ChoreAssign} = ANY(${roomMembers.permissions})`,
                ),
              ),
            ),
          tx
            .select({ displayName: users.displayName })
            .from(users)
            .where(eq(users.id, current.userId)),
        ]);
        notifyIds = reviewers.map((r) => r.id);
        name = selfUser?.displayName ?? '';
      }

      return {
        submissionId: inserted.id,
        choreTitle: chore.title,
        nextStatus: targetStatus as 'DONE' | 'SUBMITTED',
        autoApprove: auto,
        reviewerIds: notifyIds,
        submitterName: name,
        cancelled,
      };
    });

    this.events.publish('chore:changed', { roomId: actor.roomId, choreId });
    if (!autoApprove && reviewerIds.length > 0) {
      await this.notifications.notifyMembers(reviewerIds, {
        roomId: actor.roomId,
        type: 'chore.submitted',
        title: `Chờ duyệt: ${choreTitle}`,
        body: `${submitterName} đã nộp ảnh hoàn thành`,
        data: { choreId, submissionId },
        actorUserId: actor.userId,
      });
    }
    await this.swaps.announceCancelled(cancelled, actor.userId);

    return this.getSubmissionById(this.db, submissionId, nextStatus);
  }

  async approve(
    actor: RoomMembership,
    choreId: string,
    submissionId: string,
  ): Promise<ChoreSubmissionDto> {
    const { choreTitle, submitterId, reviewerName } = await this.db.transaction(
      async (tx) => {
        const current = await this.lockActiveMember(tx, actor);
        if (!hasChoreReviewPermission(current)) {
          throw new ForbiddenException(
            'You do not have permission to review chore submissions',
          );
        }
        const chore = await this.lockChore(tx, actor.roomId, choreId);
        const sub = await this.lockSubmission(
          tx,
          actor.roomId,
          choreId,
          submissionId,
        );
        if (sub.submittedByMemberId === current.id) {
          throw new ForbiddenException('You cannot review your own submission');
        }
        if (sub.status !== 'PENDING' || chore.status !== 'SUBMITTED') {
          throw new ConflictException('Submission has already been processed');
        }

        await tx
          .update(choreSubmissions)
          .set({
            status: 'APPROVED',
            reviewerMemberId: current.id,
            resolvedAt: new Date(),
          })
          .where(eq(choreSubmissions.id, sub.id));

        await tx
          .update(chores)
          .set({ status: 'DONE' })
          .where(eq(chores.id, chore.id));

        const [reviewerUserRow] = await tx
          .select({ displayName: users.displayName })
          .from(users)
          .where(eq(users.id, current.userId));

        return {
          choreTitle: chore.title,
          submitterId: sub.submittedByMemberId,
          reviewerName: reviewerUserRow?.displayName ?? '',
        };
      },
    );

    this.events.publish('chore:changed', { roomId: actor.roomId, choreId });
    await this.notifications.notifyMembers([submitterId], {
      roomId: actor.roomId,
      type: 'chore.approved',
      title: `Đã duyệt: ${choreTitle}`,
      body: `${reviewerName} đã xác nhận hoàn thành`,
      data: { choreId, submissionId },
      actorUserId: actor.userId,
    });

    return this.getSubmissionById(this.db, submissionId, 'DONE');
  }

  async redo(
    actor: RoomMembership,
    choreId: string,
    submissionId: string,
    dto: RedoChoreSubmissionDto,
  ): Promise<ChoreSubmissionDto> {
    const { choreTitle, submitterId, submitterActive } =
      await this.db.transaction(async (tx) => {
        const current = await this.lockActiveMember(tx, actor);
        if (!hasChoreReviewPermission(current)) {
          throw new ForbiddenException(
            'You do not have permission to review chore submissions',
          );
        }
        const chore = await this.lockChore(tx, actor.roomId, choreId);
        const sub = await this.lockSubmission(
          tx,
          actor.roomId,
          choreId,
          submissionId,
        );
        if (sub.submittedByMemberId === current.id) {
          throw new ForbiddenException('You cannot review your own submission');
        }
        if (sub.status !== 'PENDING' || chore.status !== 'SUBMITTED') {
          throw new ConflictException('Submission has already been processed');
        }

        await tx
          .update(choreSubmissions)
          .set({
            status: 'REJECTED',
            reviewerMemberId: current.id,
            reviewNote: dto.reviewNote,
            resolvedAt: new Date(),
          })
          .where(eq(choreSubmissions.id, sub.id));

        // Someone who left cannot redo it, so the chore waits for a new assignee.
        const [submitter] = await tx
          .select({ status: roomMembers.status })
          .from(roomMembers)
          .where(eq(roomMembers.id, sub.submittedByMemberId));
        const submitterActive = submitter?.status === 'ACTIVE';
        await tx
          .update(chores)
          .set({
            status: 'TODO',
            assigneeMemberId: submitterActive ? undefined : null,
          })
          .where(eq(chores.id, chore.id));

        return {
          choreTitle: chore.title,
          submitterId: sub.submittedByMemberId,
          submitterActive,
        };
      });

    this.events.publish('chore:changed', { roomId: actor.roomId, choreId });
    if (submitterActive) {
      await this.notifications.notifyMembers([submitterId], {
        roomId: actor.roomId,
        type: 'chore.redo',
        title: `Cần làm lại: ${choreTitle}`,
        body: dto.reviewNote,
        data: { choreId, submissionId },
        actorUserId: actor.userId,
      });
    }

    return this.getSubmissionById(this.db, submissionId, 'TODO');
  }

  async stats(actor: RoomMembership): Promise<ChoreStatsDto> {
    const cutoff = new Date(Date.now() - STATS_WINDOW_DAYS * DAY_MS);
    const [activeMembers, approvedRows] = await Promise.all([
      this.db
        .select({
          id: roomMembers.id,
          name: users.displayName,
          avatarUrl: users.avatarUrl,
          avatarFileId: users.avatarFileId,
        })
        .from(roomMembers)
        .innerJoin(users, eq(users.id, roomMembers.userId))
        .where(
          and(
            eq(roomMembers.roomId, actor.roomId),
            eq(roomMembers.status, 'ACTIVE'),
          ),
        ),
      this.db
        .select({
          submittedByMemberId: choreSubmissions.submittedByMemberId,
          submittedAt: choreSubmissions.submittedAt,
          dueAt: chores.dueAt,
        })
        .from(choreSubmissions)
        .innerJoin(
          chores,
          and(
            eq(chores.roomId, choreSubmissions.roomId),
            eq(chores.id, choreSubmissions.choreId),
          ),
        )
        .where(
          and(
            eq(choreSubmissions.roomId, actor.roomId),
            eq(choreSubmissions.status, 'APPROVED'),
            gte(choreSubmissions.submittedAt, cutoff),
            isNull(chores.deletedAt),
          ),
        ),
    ]);

    const tally = new Map<string, { approved: number; onTime: number }>();
    for (const row of approvedRows) {
      const current = tally.get(row.submittedByMemberId) ?? {
        approved: 0,
        onTime: 0,
      };
      current.approved += 1;
      if (isOnTime(row.submittedAt, row.dueAt)) current.onTime += 1;
      tally.set(row.submittedByMemberId, current);
    }

    const items: ChoreMemberStatDto[] = activeMembers
      .map((m) => {
        const counts = tally.get(m.id) ?? { approved: 0, onTime: 0 };
        return {
          member: {
            id: m.id,
            name: m.name,
            avatarUrl: this.fileUrls.resolveAvatarUrl(
              m.avatarFileId,
              m.avatarUrl,
            ),
          },
          approved: counts.approved,
          onTime: counts.onTime,
          rate: computeOnTimeRate(counts.approved, counts.onTime),
        };
      })
      .sort((a, b) => {
        if (a.rate === null && b.rate !== null) return 1;
        if (a.rate !== null && b.rate === null) return -1;
        if (a.rate !== null && b.rate !== null && b.rate !== a.rate) {
          return b.rate - a.rate;
        }
        if (b.approved !== a.approved) return b.approved - a.approved;
        return a.member.name.localeCompare(b.member.name, 'vi');
      });

    return { windowDays: STATS_WINDOW_DAYS, items };
  }

  private async lockActiveMember(
    tx: Transaction,
    actor: RoomMembership,
  ): Promise<RoomMembership> {
    const [room] = await tx
      .select({ status: rooms.status })
      .from(rooms)
      .where(eq(rooms.id, actor.roomId))
      .for('share');
    if (room?.status !== 'ACTIVE') throw new ForbiddenException();

    const [member] = await tx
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
          eq(roomMembers.id, actor.id),
          eq(roomMembers.roomId, actor.roomId),
          eq(roomMembers.status, 'ACTIVE'),
        ),
      )
      .for('share');
    if (!member) throw new ForbiddenException();
    return member;
  }

  private async lockChore(tx: Transaction, roomId: string, choreId: string) {
    const [chore] = await tx
      .select({
        id: chores.id,
        title: chores.title,
        status: chores.status,
        assigneeMemberId: chores.assigneeMemberId,
      })
      .from(chores)
      .where(visibleChore(roomId, choreId))
      .for('update');
    if (!chore) throw new NotFoundException('Chore not found');
    return chore;
  }

  private async lockSubmission(
    tx: Transaction,
    roomId: string,
    choreId: string,
    submissionId: string,
  ) {
    const [sub] = await tx
      .select({
        id: choreSubmissions.id,
        status: choreSubmissions.status,
        submittedByMemberId: choreSubmissions.submittedByMemberId,
      })
      .from(choreSubmissions)
      .where(
        and(
          eq(choreSubmissions.roomId, roomId),
          eq(choreSubmissions.choreId, choreId),
          eq(choreSubmissions.id, submissionId),
        ),
      )
      .for('update');
    if (!sub) throw new NotFoundException('Submission not found');
    return sub;
  }

  private async requireRoomImage(
    tx: Transaction,
    roomId: string,
    fileId: string,
  ) {
    const [file] = await tx
      .select({ id: files.id })
      .from(files)
      .where(
        and(
          eq(files.id, fileId),
          eq(files.roomId, roomId),
          like(files.mimeType, 'image/%'),
        ),
      )
      .for('key share');
    if (!file) {
      throw new UnprocessableEntityException(
        'Photo must be an image uploaded to this room',
      );
    }
  }

  private selectSubmissions(db: Db) {
    return db
      .select({
        id: choreSubmissions.id,
        choreId: choreSubmissions.choreId,
        status: choreSubmissions.status,
        photoFileId: choreSubmissions.photoFileId,
        note: choreSubmissions.note,
        reviewNote: choreSubmissions.reviewNote,
        submittedAt: choreSubmissions.submittedAt,
        resolvedAt: choreSubmissions.resolvedAt,
        submittedByMemberId: choreSubmissions.submittedByMemberId,
        submitterName: submitterUser.displayName,
        submitterAvatarUrl: submitterUser.avatarUrl,
        submitterAvatarFileId: submitterUser.avatarFileId,
        reviewerMemberId: choreSubmissions.reviewerMemberId,
        reviewerName: reviewerUser.displayName,
        reviewerAvatarUrl: reviewerUser.avatarUrl,
        reviewerAvatarFileId: reviewerUser.avatarFileId,
      })
      .from(choreSubmissions)
      .innerJoin(
        submitterMember,
        eq(submitterMember.id, choreSubmissions.submittedByMemberId),
      )
      .innerJoin(submitterUser, eq(submitterUser.id, submitterMember.userId))
      .leftJoin(
        reviewerMember,
        eq(reviewerMember.id, choreSubmissions.reviewerMemberId),
      )
      .leftJoin(reviewerUser, eq(reviewerUser.id, reviewerMember.userId));
  }

  private async getSubmissionById(
    db: Db,
    submissionId: string,
    choreStatus: ChoreSubmissionDto['choreStatus'],
  ): Promise<ChoreSubmissionDto> {
    const [row] = await this.selectSubmissions(db).where(
      eq(choreSubmissions.id, submissionId),
    );
    if (!row) throw new NotFoundException('Submission not found');
    return this.toSubmissionDto(row, choreStatus);
  }

  private toMember(
    id: string | null,
    name: string | null,
    avatarFileId: string | null,
    avatarUrl: string | null,
  ): ChoreAssigneeDto | null {
    if (!id || !name) return null;
    return {
      id,
      name,
      avatarUrl: this.fileUrls.resolveAvatarUrl(avatarFileId, avatarUrl),
    };
  }

  private toSubmissionDto(
    row: Awaited<
      ReturnType<ChoreSubmissionsService['selectSubmissions']>
    >[number],
    choreStatus: ChoreSubmissionDto['choreStatus'],
  ): ChoreSubmissionDto {
    const submitter = this.toMember(
      row.submittedByMemberId,
      row.submitterName,
      row.submitterAvatarFileId,
      row.submitterAvatarUrl,
    )!;
    return {
      id: row.id,
      choreId: row.choreId,
      status: row.status,
      choreStatus,
      photoFileId: row.photoFileId,
      photoUrl: this.fileUrls.signUrl(row.photoFileId).url,
      note: row.note,
      reviewNote: row.reviewNote,
      submittedAt: row.submittedAt.toISOString(),
      resolvedAt: row.resolvedAt ? row.resolvedAt.toISOString() : null,
      submitter,
      reviewer: this.toMember(
        row.reviewerMemberId,
        row.reviewerName,
        row.reviewerAvatarFileId,
        row.reviewerAvatarUrl,
      ),
    };
  }
}
