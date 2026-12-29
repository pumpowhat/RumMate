import {
  ConflictException,
  ForbiddenException,
  Inject,
  Injectable,
  NotFoundException,
  UnprocessableEntityException,
} from '@nestjs/common';
import { InjectDrizzle } from '@nestjs/drizzle';
import { and, asc, desc, eq, inArray, isNull, sql } from 'drizzle-orm';
import type { CursorPage } from '../../common/dto/cursor-page.dto.js';
import type { AccessUser } from '../../common/guards/access.types.js';
import { decodeCursor, encodeCursor } from '../../common/utils/cursor.js';
import type { Database, Transaction } from '../../database/database.types.js';
import {
  announcements,
  auditLogs,
  contentReports,
  messageAttachments,
  messages,
  roomMembers,
  rooms,
  users,
} from '../../database/schema/index.js';
import { ChatGateway } from '../chat/chat.gateway.js';
import { FileUrlSigner } from '../files/file-url-signer.js';
import { AdminUsersService, type AccountLock } from './admin-users.service.js';
import type {
  ContentReportCreatedDto,
  ContentReportDto,
  CreateContentReportDto,
  ListContentReportsQueryDto,
  ReportedContentDto,
  ReportTarget,
  ResolveContentReportDto,
} from './admin.dto.js';

type Reader = Database | Transaction;

const personColumns = {
  userId: users.id,
  displayName: users.displayName,
  avatarUrl: users.avatarUrl,
  avatarFileId: users.avatarFileId,
  status: users.status,
};
type PersonRow = Pick<
  typeof users.$inferSelect,
  'displayName' | 'avatarUrl' | 'avatarFileId' | 'status'
> & { userId: string };

function unprocessable(field: string, message: string) {
  return new UnprocessableEntityException({
    message,
    details: [{ field, message }],
  });
}

/** Reports of bad content: members send them, administrators resolve them (F25). */
@Injectable()
export class ContentReportsService {
  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(AdminUsersService) private readonly accounts: AdminUsersService,
    @Inject(ChatGateway) private readonly events: ChatGateway,
    @Inject(FileUrlSigner) private readonly fileUrls: FileUrlSigner,
  ) {}

  async create(
    reporter: AccessUser,
    dto: CreateContentReportDto,
  ): Promise<ContentReportCreatedDto> {
    const roomId = dto.roomId.toLowerCase();
    const targetId = dto.targetId.toLowerCase();
    const [membership] = await this.db
      .select({ id: roomMembers.id })
      .from(roomMembers)
      .innerJoin(rooms, eq(rooms.id, roomMembers.roomId))
      .where(
        and(
          eq(roomMembers.roomId, roomId),
          eq(roomMembers.userId, reporter.sub),
          eq(roomMembers.status, 'ACTIVE'),
          eq(rooms.status, 'ACTIVE'),
        ),
      );
    if (!membership) {
      throw new ForbiddenException('Active room membership is required');
    }
    const authorId = await this.findAuthor(dto.targetType, roomId, targetId);
    if (authorId === reporter.sub) {
      throw unprocessable('targetId', 'You cannot report yourself');
    }
    const [created] = await this.db
      .insert(contentReports)
      .values({
        reporterUserId: reporter.sub,
        roomId,
        targetType: dto.targetType,
        targetId,
        reason: dto.reason,
        detail: dto.detail ?? null,
      })
      .onConflictDoNothing()
      .returning({
        id: contentReports.id,
        status: contentReports.status,
        createdAt: contentReports.createdAt,
      });
    if (!created) throw new ConflictException('You already reported this');
    return created;
  }

  async list(
    query: ListContentReportsQueryDto,
  ): Promise<CursorPage<ContentReportDto>> {
    const after = query.cursor ? decodeCursor(query.cursor) : null;
    const rows = await this.select()
      .where(
        and(
          query.status ? eq(contentReports.status, query.status) : undefined,
          after
            ? sql`(${contentReports.createdAt}, ${contentReports.id}) < (${after.createdAt}::timestamptz, ${after.id}::uuid)`
            : undefined,
        ),
      )
      .orderBy(desc(contentReports.createdAt), desc(contentReports.id))
      .limit(query.limit + 1);
    const page = rows.slice(0, query.limit);
    const last = page.at(-1);
    return {
      items: await this.withTargets(page),
      nextCursor:
        rows.length > query.limit && last
          ? encodeCursor({
              createdAt: last.createdAt.toISOString(),
              id: last.id,
            })
          : null,
    };
  }

  /** Closes a report and applies its action in one transaction. */
  async resolve(
    admin: AccessUser,
    reportId: string,
    dto: ResolveContentReportDto,
  ): Promise<ContentReportDto> {
    const { status, action } = dto;
    if (status === 'DISMISSED' && action !== 'NONE') {
      throw unprocessable('action', 'A dismissed report takes no action');
    }
    const { report, lock } = await this.db.transaction(async (tx) => {
      const [report] = await tx
        .select()
        .from(contentReports)
        .where(eq(contentReports.id, reportId))
        .for('update');
      if (!report) throw new NotFoundException('Report not found');
      if (report.status !== 'OPEN') {
        throw new ConflictException('The report is already closed');
      }
      let lock: AccountLock | null = null;
      if (action === 'CONTENT_HIDDEN') {
        await this.hide(tx, report.targetType, report.targetId);
      } else if (action === 'USER_LOCKED') {
        const [target] = await this.targets(tx, report.targetType, [
          report.targetId,
        ]);
        if (!target?.content.author) {
          throw new ConflictException('There is no account to lock');
        }
        lock = await this.accounts.lockAccount(
          tx,
          admin,
          target.content.author.userId,
          { reportId: report.id },
        );
      }
      await tx
        .update(contentReports)
        .set({
          status,
          action,
          resolvedByUserId: admin.sub,
          resolutionNote: dto.note || null,
          resolvedAt: sql`clock_timestamp()`,
        })
        .where(eq(contentReports.id, report.id));
      await tx.insert(auditLogs).values({
        roomId: report.roomId,
        actorUserId: admin.sub,
        entityType: 'content_report',
        entityId: report.id,
        action: `content_report.${status.toLowerCase()}`,
        data: {
          action,
          targetType: report.targetType,
          targetId: report.targetId,
        },
      });
      return { report, lock };
    });

    if (lock) await this.accounts.announce(lock);
    if (
      action === 'CONTENT_HIDDEN' &&
      report.targetType === 'MESSAGE' &&
      report.roomId
    ) {
      this.events.publish('message:deleted', {
        roomId: report.roomId,
        messageId: report.targetId,
      });
    }
    const rows = await this.select().where(eq(contentReports.id, report.id));
    const [resolved] = await this.withTargets(rows);
    return resolved;
  }

  private async hide(tx: Transaction, type: ReportTarget, id: string) {
    const deletedAt = sql`clock_timestamp()`;
    if (type === 'MESSAGE') {
      await tx
        .update(messages)
        .set({ deletedAt })
        .where(and(eq(messages.id, id), isNull(messages.deletedAt)));
    } else if (type === 'ANNOUNCEMENT') {
      await tx
        .update(announcements)
        .set({ deletedAt })
        .where(and(eq(announcements.id, id), isNull(announcements.deletedAt)));
    } else {
      throw unprocessable(
        'action',
        'Only messages and announcements can be hidden',
      );
    }
  }

  /** Checks that the target exists in the room, and returns who answers for it. */
  private async findAuthor(
    type: ReportTarget,
    roomId: string,
    targetId: string,
  ): Promise<string> {
    const { db } = this;
    let rows: { userId: string }[];
    switch (type) {
      case 'MESSAGE':
        // A SYSTEM message has no sender, so it is not found here.
        rows = await db
          .select({ userId: roomMembers.userId })
          .from(messages)
          .innerJoin(roomMembers, eq(roomMembers.id, messages.senderMemberId))
          .where(
            and(
              eq(messages.id, targetId),
              eq(messages.roomId, roomId),
              isNull(messages.deletedAt),
            ),
          );
        break;
      case 'ANNOUNCEMENT':
        rows = await db
          .select({ userId: roomMembers.userId })
          .from(announcements)
          .innerJoin(
            roomMembers,
            eq(roomMembers.id, announcements.authorMemberId),
          )
          .where(
            and(
              eq(announcements.id, targetId),
              eq(announcements.roomId, roomId),
              isNull(announcements.deletedAt),
            ),
          );
        break;
      case 'USER':
        rows = await db
          .select({ userId: roomMembers.userId })
          .from(roomMembers)
          .where(
            and(
              eq(roomMembers.userId, targetId),
              eq(roomMembers.roomId, roomId),
            ),
          )
          .limit(1);
        break;
      case 'ROOM':
        rows =
          targetId === roomId
            ? await db
                .select({ userId: roomMembers.userId })
                .from(rooms)
                .innerJoin(roomMembers, eq(roomMembers.id, rooms.ownerMemberId))
                .where(eq(rooms.id, roomId))
            : [];
        break;
    }
    if (rows.length === 0) {
      throw new NotFoundException('Nothing to report with this ID in the room');
    }
    return rows[0].userId;
  }

  private select() {
    return this.db
      .select({
        id: contentReports.id,
        targetType: contentReports.targetType,
        targetId: contentReports.targetId,
        reason: contentReports.reason,
        detail: contentReports.detail,
        status: contentReports.status,
        action: contentReports.action,
        resolutionNote: contentReports.resolutionNote,
        createdAt: contentReports.createdAt,
        resolvedAt: contentReports.resolvedAt,
        reporter: { userId: users.id, displayName: users.displayName },
        room: { id: rooms.id, name: rooms.name },
      })
      .from(contentReports)
      .innerJoin(users, eq(users.id, contentReports.reporterUserId))
      .leftJoin(rooms, eq(rooms.id, contentReports.roomId))
      .$dynamic();
  }

  /** Adds what was reported; deleted content is still shown to the admin. */
  private async withTargets(
    rows: Omit<ContentReportDto, 'target'>[],
  ): Promise<ContentReportDto[]> {
    const found = new Map<string, ReportedContentDto>();
    for (const type of new Set(rows.map((row) => row.targetType))) {
      const ids = new Set(
        rows
          .filter((row) => row.targetType === type)
          .map((row) => row.targetId),
      );
      for (const { id, content } of await this.targets(this.db, type, [
        ...ids,
      ])) {
        found.set(`${type}:${id}`, content);
      }
    }
    return rows.map((row) => ({
      ...row,
      target: found.get(`${row.targetType}:${row.targetId}`) ?? {
        author: null,
        text: null,
        messageType: null,
        photoUrls: [],
        hidden: true,
      },
    }));
  }

  private async targets(
    db: Reader,
    type: ReportTarget,
    ids: string[],
  ): Promise<{ id: string; content: ReportedContentDto }[]> {
    const none = { messageType: null, photoUrls: [], hidden: false };
    switch (type) {
      case 'MESSAGE': {
        const rows = await db
          .select({
            id: messages.id,
            text: messages.content,
            type: messages.type,
            deletedAt: messages.deletedAt,
            author: personColumns,
          })
          .from(messages)
          .innerJoin(roomMembers, eq(roomMembers.id, messages.senderMemberId))
          .innerJoin(users, eq(users.id, roomMembers.userId))
          .where(inArray(messages.id, ids));
        const photos = await db
          .select({
            messageId: messageAttachments.messageId,
            fileId: messageAttachments.fileId,
          })
          .from(messageAttachments)
          .where(inArray(messageAttachments.messageId, ids))
          .orderBy(asc(messageAttachments.position));
        return rows.map((row) => ({
          id: row.id,
          content: {
            author: this.person(row.author),
            text: row.text,
            messageType: row.type,
            photoUrls: photos
              .filter((photo) => photo.messageId === row.id)
              .map((photo) => this.fileUrls.signUrl(photo.fileId).url),
            hidden: row.deletedAt !== null,
          },
        }));
      }
      case 'ANNOUNCEMENT': {
        const rows = await db
          .select({
            id: announcements.id,
            title: announcements.title,
            body: announcements.body,
            imageFileId: announcements.imageFileId,
            deletedAt: announcements.deletedAt,
            author: personColumns,
          })
          .from(announcements)
          .innerJoin(
            roomMembers,
            eq(roomMembers.id, announcements.authorMemberId),
          )
          .innerJoin(users, eq(users.id, roomMembers.userId))
          .where(inArray(announcements.id, ids));
        return rows.map((row) => ({
          id: row.id,
          content: {
            author: this.person(row.author),
            text: row.title ? `${row.title}\n${row.body}` : row.body,
            messageType: null,
            photoUrls: row.imageFileId
              ? [this.fileUrls.signUrl(row.imageFileId).url]
              : [],
            hidden: row.deletedAt !== null,
          },
        }));
      }
      case 'USER': {
        const rows = await db
          .select(personColumns)
          .from(users)
          .where(inArray(users.id, ids));
        return rows.map((row) => ({
          id: row.userId,
          content: { ...none, author: this.person(row), text: null },
        }));
      }
      case 'ROOM': {
        const rows = await db
          .select({ id: rooms.id, name: rooms.name, author: personColumns })
          .from(rooms)
          .leftJoin(roomMembers, eq(roomMembers.id, rooms.ownerMemberId))
          .leftJoin(users, eq(users.id, roomMembers.userId))
          .where(inArray(rooms.id, ids));
        return rows.map((row) => ({
          id: row.id,
          content: {
            ...none,
            author: row.author ? this.person(row.author) : null,
            text: row.name,
          },
        }));
      }
    }
  }

  private person({ avatarFileId, avatarUrl, ...person }: PersonRow) {
    return {
      ...person,
      avatarUrl: this.fileUrls.resolveAvatarUrl(avatarFileId, avatarUrl),
    };
  }
}
