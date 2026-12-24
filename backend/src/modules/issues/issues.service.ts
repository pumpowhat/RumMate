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
import { and, asc, desc, eq, inArray, isNull, like, sql } from 'drizzle-orm';
import { alias } from 'drizzle-orm/pg-core';
import type { CursorPage } from '../../common/dto/cursor-page.dto.js';
import type { RoomMembership } from '../../common/guards/access.types.js';
import { decodeCursor, encodeCursor } from '../../common/utils/cursor.js';
import type { Database, Transaction } from '../../database/database.types.js';
import {
  expenses,
  files,
  issuePhotos,
  issues,
  issueUpdatePhotos,
  issueUpdates,
  roomMembers,
  rooms,
  users,
} from '../../database/schema/index.js';
import type { ExpenseDetailDto } from '../expenses/dto/expense.dto.js';
import { ExpensesService } from '../expenses/expenses.service.js';
import { FileUrlSigner } from '../files/file-url-signer.js';
import { NotificationsService } from '../notifications/notifications.service.js';
import { currentLocalDate, monthRange } from '../stays/stay-days.js';
import type {
  CreateIssueDto,
  CreateIssueExpenseDto,
  CreateIssueUpdateDto,
  IssueDetailDto,
  IssueMemberDto,
  IssuePhotoDto,
  IssueSummaryDto,
  IssueUpdateDto,
  ListIssuesQueryDto,
  UpdateIssueDto,
} from './issues.dto.js';
import {
  canManageIssue,
  canRecordIssueExpense,
  canTransitionIssueStatus,
  hasUpdateContent,
} from './issues.rules.js';

type Db = Database | Transaction;

const reporterMember = alias(roomMembers, 'issue_reporter');
const reporterUser = alias(users, 'issue_reporter_user');
const assigneeMember = alias(roomMembers, 'issue_assignee');
const assigneeUser = alias(users, 'issue_assignee_user');
const updateAuthorMember = alias(roomMembers, 'issue_update_author');
const updateAuthorUser = alias(users, 'issue_update_author_user');

const createdAtText = sql<string>`to_char(${issues.createdAt} at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"')`;

@Injectable()
export class IssuesService {
  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(ExpensesService) private readonly expenses: ExpensesService,
    @Inject(NotificationsService)
    private readonly notifications: NotificationsService,
    @Inject(FileUrlSigner) private readonly fileUrls: FileUrlSigner,
  ) {}

  async list(
    actor: RoomMembership,
    query: ListIssuesQueryDto,
  ): Promise<CursorPage<IssueSummaryDto>> {
    const cursor = query.cursor ? decodeCursor(query.cursor) : undefined;
    const rows = await this.selectIssues(this.db)
      .where(
        and(
          eq(issues.roomId, actor.roomId),
          query.status ? eq(issues.status, query.status) : undefined,
          cursor
            ? sql`(${issues.createdAt}, ${issues.id}) < (${cursor.createdAt}::timestamptz, ${cursor.id}::uuid)`
            : undefined,
        ),
      )
      .orderBy(desc(issues.createdAt), desc(issues.id))
      .limit(query.limit + 1);

    const page = rows.slice(0, query.limit);
    const photoMeta = await this.loadListPhotoMeta(
      this.db,
      page.map((r) => r.id),
    );
    const items = page.map((row) => {
      const meta = photoMeta.get(row.id);
      return this.toSummary(row, meta?.count ?? 0, meta?.firstFileId ?? null);
    });
    const last = page.at(-1);
    return {
      items,
      nextCursor:
        rows.length > query.limit && last
          ? encodeCursor({ createdAt: last.createdAtText, id: last.id })
          : null,
    };
  }

  async get(actor: RoomMembership, id: string): Promise<IssueDetailDto> {
    return this.getDetail(this.db, actor, id);
  }

  async create(
    actor: RoomMembership,
    dto: CreateIssueDto,
  ): Promise<IssueDetailDto> {
    const photoIds = dto.photoFileIds ?? [];
    const createdId = await this.write(actor, async (tx, member) => {
      await this.checkImages(tx, member.roomId, photoIds);
      const [inserted] = await tx
        .insert(issues)
        .values({
          roomId: member.roomId,
          reporterMemberId: member.id,
          title: dto.title,
          description: dto.description,
          location: dto.location,
          priority: dto.priority ?? 'NORMAL',
          status: 'NEW',
        })
        .returning({ id: issues.id });

      if (photoIds.length > 0) {
        await tx.insert(issuePhotos).values(
          photoIds.map((fileId, index) => ({
            issueId: inserted.id,
            position: index + 1,
            roomId: member.roomId,
            fileId,
          })),
        );
      }

      await tx.insert(issueUpdates).values({
        roomId: member.roomId,
        issueId: inserted.id,
        authorMemberId: member.id,
        body: null,
        statusAfter: 'NEW',
      });

      return inserted.id;
    });

    await this.notifications.notifyRoom({
      roomId: actor.roomId,
      type: 'issue.created',
      title:
        dto.priority === 'URGENT' ? 'Sự cố khẩn cấp mới' : 'Báo cáo sự cố mới',
      body: `${dto.title} (${dto.location})`,
      data: { issueId: createdId },
      actorUserId: actor.userId,
    });

    return this.get(actor, createdId);
  }

  async patch(
    actor: RoomMembership,
    id: string,
    dto: UpdateIssueDto,
  ): Promise<IssueDetailDto> {
    const result = await this.write(actor, async (tx, member) => {
      const issue = await this.lockIssue(tx, member.roomId, id);
      if (!canManageIssue(member, issue)) {
        throw new ForbiddenException(
          'You do not have permission to update this issue',
        );
      }

      let newlyAssignedMemberId: string | null = null;
      // The app sends the whole plan back, so an unchanged assignee is not
      // checked: a finished issue may keep one who has left the room.
      if (
        dto.assigneeMemberId &&
        dto.assigneeMemberId !== issue.assigneeMemberId
      ) {
        const [target] = await tx
          .select({ id: roomMembers.id })
          .from(roomMembers)
          .where(
            and(
              eq(roomMembers.roomId, member.roomId),
              eq(roomMembers.id, dto.assigneeMemberId),
              eq(roomMembers.status, 'ACTIVE'),
            ),
          );
        if (!target) {
          throw new UnprocessableEntityException(
            'Assignee must be an active member of this room',
          );
        }
        newlyAssignedMemberId = target.id;
      }

      const patchValues: Partial<typeof issues.$inferInsert> = {};
      if (dto.assigneeMemberId !== undefined) {
        patchValues.assigneeMemberId = dto.assigneeMemberId;
      }
      if (dto.scheduledRepairAt !== undefined) {
        patchValues.scheduledRepairAt = dto.scheduledRepairAt
          ? new Date(dto.scheduledRepairAt)
          : null;
      }
      if (dto.estimatedCost !== undefined) {
        patchValues.estimatedCost = dto.estimatedCost;
      }

      if (Object.keys(patchValues).length > 0) {
        await tx
          .update(issues)
          .set({ ...patchValues, updatedAt: new Date() })
          .where(eq(issues.id, issue.id));
      }

      return {
        issueId: issue.id,
        title: issue.title,
        location: issue.location,
        newlyAssignedMemberId,
      };
    });

    if (result.newlyAssignedMemberId) {
      await this.notifications.notifyMembers([result.newlyAssignedMemberId], {
        roomId: actor.roomId,
        type: 'issue.assigned',
        title: 'Bạn được giao xử lý sự cố',
        body: `${result.title} (${result.location})`,
        data: { issueId: result.issueId },
        actorUserId: actor.userId,
      });
    }

    return this.get(actor, id);
  }

  async addUpdate(
    actor: RoomMembership,
    id: string,
    dto: CreateIssueUpdateDto,
  ): Promise<IssueDetailDto> {
    const photoIds = dto.photoFileIds ?? [];
    if (
      !hasUpdateContent({
        body: dto.body,
        status: dto.status,
        photoFileIds: photoIds,
      })
    ) {
      throw new BadRequestException(
        'Update must include a note, a status, or at least one photo',
      );
    }

    await this.write(actor, async (tx, member) => {
      const issue = await this.lockIssue(tx, member.roomId, id);
      if (!canManageIssue(member, issue)) {
        throw new ForbiddenException(
          'You do not have permission to update this issue',
        );
      }

      if (
        dto.status !== undefined &&
        !canTransitionIssueStatus(issue.status, dto.status)
      ) {
        throw new ConflictException(
          `Cannot move issue status backwards from ${issue.status} to ${dto.status}`,
        );
      }

      await this.checkImages(tx, member.roomId, photoIds);

      const [update] = await tx
        .insert(issueUpdates)
        .values({
          roomId: member.roomId,
          issueId: issue.id,
          authorMemberId: member.id,
          body: dto.body ?? null,
          statusAfter: dto.status ?? null,
        })
        .returning({ id: issueUpdates.id });

      if (photoIds.length > 0) {
        await tx.insert(issueUpdatePhotos).values(
          photoIds.map((fileId, index) => ({
            updateId: update.id,
            position: index + 1,
            roomId: member.roomId,
            fileId,
          })),
        );
      }

      if (dto.status !== undefined && dto.status !== issue.status) {
        await tx
          .update(issues)
          .set({ status: dto.status, updatedAt: new Date() })
          .where(eq(issues.id, issue.id));
      }
    });

    return this.get(actor, id);
  }

  async createExpense(
    actor: RoomMembership,
    id: string,
    dto: CreateIssueExpenseDto,
  ): Promise<ExpenseDetailDto> {
    const expenseId = await this.write(actor, async (tx, member) => {
      const issue = await this.lockIssue(tx, member.roomId, id);
      if (!canRecordIssueExpense(member, issue)) {
        throw new ForbiddenException(
          'You do not have permission to record an expense for this issue',
        );
      }

      const [existing] = await tx
        .select({ id: expenses.id })
        .from(expenses)
        .where(
          and(
            eq(expenses.source, 'ISSUE'),
            eq(expenses.sourceId, issue.id),
            isNull(expenses.deletedAt),
          ),
        );
      if (issue.repairExpenseId || existing) {
        throw new ConflictException('Expense already exists for this issue');
      }

      if (
        !dto.splits &&
        (dto.splitMode === 'PERCENT' || dto.splitMode === 'FIXED')
      ) {
        throw new BadRequestException(
          'This split mode requires member weights',
        );
      }

      const members =
        dto.splits ??
        (await tx
          .select({ memberId: roomMembers.id })
          .from(roomMembers)
          .where(
            and(
              eq(roomMembers.roomId, member.roomId),
              eq(roomMembers.status, 'ACTIVE'),
            ),
          )
          .orderBy(asc(roomMembers.id)));

      const today = currentLocalDate();
      const stay =
        dto.splitMode === 'DAYS'
          ? dto.stayFrom && dto.stayTo
            ? { from: dto.stayFrom, to: dto.stayTo }
            : monthRange(today.slice(0, 7))
          : undefined;

      const createdExpenseId = await this.expenses.createInTransaction(
        tx,
        member,
        {
          title: (dto.title ?? `Sửa chữa: ${issue.title}`).slice(0, 120),
          category: 'REPAIR',
          spentOn: dto.spentOn ?? today,
          payerMemberId: dto.payerMemberId,
          amount: dto.amount,
          splitMode: dto.splitMode,
          members,
          ...(stay ? { stayFrom: stay.from, stayTo: stay.to } : {}),
        },
        { source: 'ISSUE', sourceId: issue.id },
      );

      await tx
        .update(issues)
        .set({ repairExpenseId: createdExpenseId, updatedAt: new Date() })
        .where(eq(issues.id, issue.id));

      return createdExpenseId;
    });

    const expense = await this.expenses.get(actor, expenseId);
    await this.expenses.notifyCreated(actor, expense);
    return expense;
  }

  private selectIssues(db: Db) {
    return db
      .select({
        id: issues.id,
        title: issues.title,
        description: issues.description,
        location: issues.location,
        priority: issues.priority,
        status: issues.status,
        scheduledRepairAt: issues.scheduledRepairAt,
        estimatedCost: issues.estimatedCost,
        repairExpenseId: issues.repairExpenseId,
        createdAt: issues.createdAt,
        createdAtText,
        updatedAt: issues.updatedAt,
        reporterMemberId: reporterMember.id,
        reporterUserId: reporterUser.id,
        reporterDisplayName: reporterUser.displayName,
        reporterAvatarUrl: reporterUser.avatarUrl,
        reporterAvatarFileId: reporterUser.avatarFileId,
        assigneeMemberId: assigneeMember.id,
        assigneeUserId: assigneeUser.id,
        assigneeDisplayName: assigneeUser.displayName,
        assigneeAvatarUrl: assigneeUser.avatarUrl,
        assigneeAvatarFileId: assigneeUser.avatarFileId,
      })
      .from(issues)
      .innerJoin(reporterMember, eq(reporterMember.id, issues.reporterMemberId))
      .innerJoin(reporterUser, eq(reporterUser.id, reporterMember.userId))
      .leftJoin(assigneeMember, eq(assigneeMember.id, issues.assigneeMemberId))
      .leftJoin(assigneeUser, eq(assigneeUser.id, assigneeMember.userId));
  }

  private async getDetail(
    db: Db,
    actor: RoomMembership,
    id: string,
  ): Promise<IssueDetailDto> {
    const [row] = await this.selectIssues(db).where(
      and(eq(issues.roomId, actor.roomId), eq(issues.id, id)),
    );
    if (!row) throw new NotFoundException('Issue not found');

    const [photoRows, updateRows, expenseRow] = await Promise.all([
      db
        .select({
          fileId: issuePhotos.fileId,
          position: issuePhotos.position,
        })
        .from(issuePhotos)
        .where(eq(issuePhotos.issueId, row.id))
        .orderBy(asc(issuePhotos.position)),
      db
        .select({
          id: issueUpdates.id,
          body: issueUpdates.body,
          statusAfter: issueUpdates.statusAfter,
          createdAt: issueUpdates.createdAt,
          authorMemberId: updateAuthorMember.id,
          authorUserId: updateAuthorUser.id,
          authorDisplayName: updateAuthorUser.displayName,
          authorAvatarUrl: updateAuthorUser.avatarUrl,
          authorAvatarFileId: updateAuthorUser.avatarFileId,
        })
        .from(issueUpdates)
        .innerJoin(
          updateAuthorMember,
          eq(updateAuthorMember.id, issueUpdates.authorMemberId),
        )
        .innerJoin(
          updateAuthorUser,
          eq(updateAuthorUser.id, updateAuthorMember.userId),
        )
        .where(eq(issueUpdates.issueId, row.id))
        .orderBy(desc(issueUpdates.createdAt), desc(issueUpdates.id)),
      row.repairExpenseId
        ? db
            .select({
              id: expenses.id,
              title: expenses.title,
              amount: expenses.amount,
              spentOn: expenses.spentOn,
            })
            .from(expenses)
            .where(
              and(
                eq(expenses.id, row.repairExpenseId),
                isNull(expenses.deletedAt),
              ),
            )
            .then((rows) => rows[0] ?? null)
        : Promise.resolve(null),
    ]);

    const updateIds = updateRows.map((u) => u.id);
    const updatePhotoRows =
      updateIds.length > 0
        ? await db
            .select({
              updateId: issueUpdatePhotos.updateId,
              fileId: issueUpdatePhotos.fileId,
              position: issueUpdatePhotos.position,
            })
            .from(issueUpdatePhotos)
            .where(inArray(issueUpdatePhotos.updateId, updateIds))
            .orderBy(asc(issueUpdatePhotos.position))
        : [];

    const photosByUpdate = new Map<string, IssuePhotoDto[]>();
    for (const p of updatePhotoRows) {
      const list = photosByUpdate.get(p.updateId) ?? [];
      list.push({
        fileId: p.fileId,
        position: p.position,
        url: this.fileUrls.signUrl(p.fileId).url,
      });
      photosByUpdate.set(p.updateId, list);
    }

    const photos: IssuePhotoDto[] = photoRows.map((p) => ({
      fileId: p.fileId,
      position: p.position,
      url: this.fileUrls.signUrl(p.fileId).url,
    }));

    const updates: IssueUpdateDto[] = updateRows.map((u) => ({
      id: u.id,
      author: this.toMember({
        memberId: u.authorMemberId,
        userId: u.authorUserId,
        displayName: u.authorDisplayName,
        avatarUrl: u.authorAvatarUrl,
        avatarFileId: u.authorAvatarFileId,
      }),
      body: u.body,
      statusAfter: u.statusAfter,
      photos: photosByUpdate.get(u.id) ?? [],
      createdAt: u.createdAt,
    }));

    const summary = this.toSummary(
      row,
      photos.length,
      photos[0]?.fileId ?? null,
    );
    const ownership = {
      reporterMemberId: row.reporterMemberId,
      assigneeMemberId: row.assigneeMemberId,
    };

    return {
      id: summary.id,
      title: summary.title,
      description: summary.description,
      location: summary.location,
      priority: summary.priority,
      status: summary.status,
      reporter: summary.reporter,
      assignee: summary.assignee,
      scheduledRepairAt: summary.scheduledRepairAt,
      estimatedCost: summary.estimatedCost,
      repairExpenseId: expenseRow ? expenseRow.id : null,
      photoCount: summary.photoCount,
      thumbnailUrl: summary.thumbnailUrl,
      createdAt: summary.createdAt,
      updatedAt: summary.updatedAt,
      photos,
      updates,
      repairExpense: expenseRow,
      canManage: canManageIssue(actor, ownership),
      canRecordExpense:
        canRecordIssueExpense(actor, ownership) && expenseRow === null,
    };
  }

  private async loadListPhotoMeta(db: Db, issueIds: string[]) {
    const map = new Map<string, { count: number; firstFileId: string }>();
    if (issueIds.length === 0) return map;
    const rows = await db
      .select({
        issueId: issuePhotos.issueId,
        fileId: issuePhotos.fileId,
        position: issuePhotos.position,
      })
      .from(issuePhotos)
      .where(inArray(issuePhotos.issueId, issueIds))
      .orderBy(asc(issuePhotos.position));
    for (const row of rows) {
      const existing = map.get(row.issueId);
      if (existing) {
        existing.count += 1;
      } else {
        map.set(row.issueId, { count: 1, firstFileId: row.fileId });
      }
    }
    return map;
  }

  private toSummary(
    row: Awaited<ReturnType<IssuesService['selectIssues']>>[number],
    photoCount: number,
    firstFileId: string | null,
  ): IssueSummaryDto {
    const reporter = this.toMember({
      memberId: row.reporterMemberId,
      userId: row.reporterUserId,
      displayName: row.reporterDisplayName,
      avatarUrl: row.reporterAvatarUrl,
      avatarFileId: row.reporterAvatarFileId,
    });
    const assignee =
      row.assigneeMemberId &&
      row.assigneeUserId &&
      row.assigneeDisplayName !== null
        ? this.toMember({
            memberId: row.assigneeMemberId,
            userId: row.assigneeUserId,
            displayName: row.assigneeDisplayName,
            avatarUrl: row.assigneeAvatarUrl,
            avatarFileId: row.assigneeAvatarFileId,
          })
        : null;

    return {
      id: row.id,
      title: row.title,
      description: row.description,
      location: row.location,
      priority: row.priority,
      status: row.status,
      reporter,
      assignee,
      scheduledRepairAt: row.scheduledRepairAt,
      estimatedCost: row.estimatedCost,
      repairExpenseId: row.repairExpenseId,
      photoCount,
      thumbnailUrl: firstFileId ? this.fileUrls.signUrl(firstFileId).url : null,
      createdAt: row.createdAt,
      updatedAt: row.updatedAt,
    };
  }

  private toMember(raw: {
    memberId: string;
    userId: string;
    displayName: string;
    avatarUrl: string | null;
    avatarFileId: string | null;
  }): IssueMemberDto {
    return {
      memberId: raw.memberId,
      userId: raw.userId,
      displayName: raw.displayName,
      avatarUrl: this.fileUrls.resolveAvatarUrl(
        raw.avatarFileId,
        raw.avatarUrl,
      ),
    };
  }

  private async lockIssue(tx: Transaction, roomId: string, id: string) {
    const [issue] = await tx
      .select()
      .from(issues)
      .where(and(eq(issues.roomId, roomId), eq(issues.id, id)))
      .for('update');
    if (!issue) throw new NotFoundException('Issue not found');
    return issue;
  }

  private async checkImages(
    tx: Transaction,
    roomId: string,
    fileIds: readonly string[],
  ) {
    if (fileIds.length === 0) return;
    const rows = await tx
      .select({ id: files.id })
      .from(files)
      .where(
        and(
          eq(files.roomId, roomId),
          inArray(files.id, [...fileIds]),
          like(files.mimeType, 'image/%'),
        ),
      )
      .for('key share');
    if (rows.length !== fileIds.length) {
      throw new UnprocessableEntityException(
        'All photos must be images uploaded to this room',
      );
    }
  }

  private write<T>(
    actor: RoomMembership,
    work: (tx: Transaction, member: RoomMembership) => Promise<T>,
  ) {
    return this.db.transaction(async (tx) => {
      const [room] = await tx
        .select({ status: rooms.status })
        .from(rooms)
        .where(eq(rooms.id, actor.roomId))
        .for('share');
      if (room?.status !== 'ACTIVE') throw new ForbiddenException();

      const [current] = await tx
        .select({
          role: roomMembers.role,
          permissions: roomMembers.permissions,
        })
        .from(roomMembers)
        .where(
          and(
            eq(roomMembers.roomId, actor.roomId),
            eq(roomMembers.id, actor.id),
            eq(roomMembers.status, 'ACTIVE'),
          ),
        );
      if (!current) throw new ForbiddenException();

      return work(tx, {
        ...actor,
        role: current.role,
        permissions: current.permissions,
      });
    });
  }
}
