import {
  ForbiddenException,
  Inject,
  Injectable,
  NotFoundException,
  UnprocessableEntityException,
} from '@nestjs/common';
import { InjectDrizzle } from '@nestjs/drizzle';
import { and, count, desc, eq, isNull, like, ne, sql } from 'drizzle-orm';
import { alias } from 'drizzle-orm/pg-core';
import type {
  CursorPage,
  CursorPageQueryDto,
} from '../../common/dto/cursor-page.dto.js';
import type { RoomMembership } from '../../common/guards/access.types.js';
import {
  decodeCursor,
  encodeCursor,
  invalidCursor,
  isCursorTimestamp,
} from '../../common/utils/cursor.js';
import type { Database, Transaction } from '../../database/database.types.js';
import {
  announcementReads,
  announcements,
} from '../../database/schema/board.js';
import { files } from '../../database/schema/files.js';
import { users } from '../../database/schema/identity.js';
import { roomMembers, rooms } from '../../database/schema/rooms.js';
import { FileUrlSigner } from '../files/file-url-signer.js';
import { NotificationsService } from '../notifications/notifications.service.js';
import type {
  AnnouncementDto,
  CreateAnnouncementDto,
  UpdateAnnouncementDto,
} from './announcements.dto.js';

const author = alias(roomMembers, 'announcement_author');
const pinnedAtText = sql<
  string | null
>`to_char(${announcements.pinnedAt} at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"')`;
const createdAtText = sql<string>`to_char(${announcements.createdAt} at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"')`;

type AnnouncementRow = Omit<
  AnnouncementDto,
  'canEdit' | 'canDelete' | 'canPin' | 'author'
> & {
  author: AnnouncementDto['author'] & { avatarFileId: string | null };
  pinnedAtText: string | null;
  createdAtText: string;
};

@Injectable()
export class AnnouncementsService {
  constructor(
    @InjectDrizzle() private readonly db: Database,
    @Inject(NotificationsService)
    private readonly notifications: NotificationsService,
    @Inject(FileUrlSigner) private readonly fileUrls: FileUrlSigner,
  ) {}

  async list(
    actor: RoomMembership,
    { cursor, limit }: CursorPageQueryDto,
  ): Promise<CursorPage<AnnouncementDto>> {
    const rows = await this.selectPosts(this.db, actor)
      .where(
        and(
          this.visible(actor.roomId),
          cursor ? afterCursor(cursor) : undefined,
        ),
      )
      .orderBy(
        sql`${announcements.pinnedAt} desc nulls last`,
        desc(announcements.createdAt),
        desc(announcements.id),
      )
      .limit(limit + 1);
    const page = rows.slice(0, limit);
    const last = page.at(-1);
    return {
      items: page.map((post) => forViewer(post, actor, this.fileUrls)),
      nextCursor: rows.length > limit && last ? postCursor(last) : null,
    };
  }

  get(actor: RoomMembership, id: string) {
    return this.getPost(this.db, actor, id);
  }

  async create(actor: RoomMembership, dto: CreateAnnouncementDto) {
    const post = await this.write(actor, async (tx, member) => {
      await this.checkImage(tx, member.roomId, dto.imageFileId);
      const [post] = await tx
        .insert(announcements)
        .values({
          roomId: member.roomId,
          authorMemberId: member.id,
          title: dto.title,
          body: dto.body,
          imageFileId: dto.imageFileId,
        })
        .returning({ id: announcements.id });
      return this.getPost(tx, member, post.id);
    });
    await this.notifications.notifyRoom({
      roomId: actor.roomId,
      type: 'announcement.created',
      title: post.title ?? `Thông báo mới từ ${post.author.displayName}`,
      body: post.body.length > 200 ? `${post.body.slice(0, 200)}…` : post.body,
      data: { announcementId: post.id },
      actorUserId: actor.userId,
    });
    return post;
  }

  update(actor: RoomMembership, id: string, dto: UpdateAnnouncementDto) {
    return this.write(actor, async (tx, member) => {
      const post = await this.lockPost(tx, member.roomId, id);
      if (post.authorUserId !== member.userId) throw new ForbiddenException();
      if (
        dto.title !== undefined ||
        dto.body !== undefined ||
        dto.imageFileId !== undefined
      ) {
        await this.checkImage(tx, member.roomId, dto.imageFileId);
        await tx
          .update(announcements)
          .set({
            title: dto.title,
            body: dto.body,
            imageFileId: dto.imageFileId,
          })
          .where(eq(announcements.id, post.id));
      }
      return this.getPost(tx, member, post.id);
    });
  }

  async remove(actor: RoomMembership, id: string) {
    await this.write(actor, async (tx, member) => {
      const post = await this.lockPost(tx, member.roomId, id);
      if (post.authorUserId !== member.userId && member.role !== 'OWNER') {
        throw new ForbiddenException();
      }
      await tx
        .update(announcements)
        .set({ deletedAt: sql`clock_timestamp()` })
        .where(eq(announcements.id, post.id));
    });
  }

  async setPinned(actor: RoomMembership, id: string, pinned: boolean) {
    await this.write(actor, async (tx, member) => {
      if (member.role !== 'OWNER') throw new ForbiddenException();
      const post = await this.lockPost(tx, member.roomId, id);
      if ((post.pinnedAt !== null) === pinned) return;
      await tx
        .update(announcements)
        .set({ pinnedAt: pinned ? sql`clock_timestamp()` : null })
        .where(eq(announcements.id, post.id));
    });
  }

  async markRead(actor: RoomMembership, id: string) {
    await this.write(actor, async (tx, member) => {
      const post = await this.lockPost(tx, member.roomId, id, 'share');
      if (post.authorUserId === member.userId) return;
      await tx
        .insert(announcementReads)
        .values({
          announcementId: post.id,
          memberId: member.id,
          roomId: member.roomId,
        })
        .onConflictDoNothing({
          target: [
            announcementReads.announcementId,
            announcementReads.memberId,
          ],
        });
    });
  }

  async readers(actor: RoomMembership, id: string) {
    return this.db.transaction(async (tx) => {
      const post = await this.lockPost(tx, actor.roomId, id, 'share');
      const rows = await tx
        .select({
          displayName: users.displayName,
          avatarUrl: users.avatarUrl,
          avatarFileId: users.avatarFileId,
          readAt: announcementReads.readAt,
        })
        .from(announcementReads)
        .innerJoin(roomMembers, eq(announcementReads.memberId, roomMembers.id))
        .innerJoin(users, eq(roomMembers.userId, users.id))
        .where(
          and(
            eq(announcementReads.announcementId, post.id),
            eq(roomMembers.status, 'ACTIVE'),
            ne(roomMembers.userId, post.authorUserId),
          ),
        )
        .orderBy(desc(announcementReads.readAt), roomMembers.id);
      return rows.map(({ avatarFileId, avatarUrl, ...reader }) => ({
        ...reader,
        avatarUrl: this.fileUrls.resolveAvatarUrl(avatarFileId, avatarUrl),
      }));
    });
  }

  private selectPosts(db: Database | Transaction, actor: RoomMembership) {
    const audience = db
      .select({
        readerTotal: count(roomMembers.id).as('reader_total'),
        readCount: count(announcementReads.memberId).as('read_count'),
        readByMe:
          sql<boolean>`coalesce(bool_or(${announcementReads.memberId} = ${actor.id}), false)`.as(
            'read_by_me',
          ),
      })
      .from(roomMembers)
      .leftJoin(
        announcementReads,
        and(
          eq(announcementReads.announcementId, announcements.id),
          eq(announcementReads.memberId, roomMembers.id),
        ),
      )
      .where(
        and(
          eq(roomMembers.roomId, announcements.roomId),
          eq(roomMembers.status, 'ACTIVE'),
          ne(roomMembers.userId, author.userId),
        ),
      )
      .as('audience');

    return db
      .select({
        id: announcements.id,
        title: announcements.title,
        body: announcements.body,
        imageFileId: announcements.imageFileId,
        author: {
          memberId: author.id,
          userId: users.id,
          displayName: users.displayName,
          avatarUrl: users.avatarUrl,
          avatarFileId: users.avatarFileId,
        },
        pinnedAt: announcements.pinnedAt,
        pinnedAtText,
        createdAt: announcements.createdAt,
        createdAtText,
        updatedAt: announcements.updatedAt,
        readerTotal: audience.readerTotal,
        readCount: audience.readCount,
        readByMe: audience.readByMe,
      })
      .from(announcements)
      .innerJoin(author, eq(author.id, announcements.authorMemberId))
      .innerJoin(users, eq(users.id, author.userId))
      .crossJoinLateral(audience);
  }

  private async getPost(
    db: Database | Transaction,
    actor: RoomMembership,
    id: string,
  ) {
    const [post] = await this.selectPosts(db, actor).where(
      and(this.visible(actor.roomId), eq(announcements.id, id)),
    );
    if (!post) throw new NotFoundException('Announcement not found');
    return forViewer(post, actor, this.fileUrls);
  }

  private visible(roomId: string) {
    return and(
      eq(announcements.roomId, roomId),
      isNull(announcements.deletedAt),
    );
  }

  private async lockPost(
    tx: Transaction,
    roomId: string,
    id: string,
    lock: 'share' | 'update' = 'update',
  ) {
    const [post] = await tx
      .select({
        id: announcements.id,
        pinnedAt: announcements.pinnedAt,
        authorUserId: author.userId,
      })
      .from(announcements)
      .innerJoin(author, eq(author.id, announcements.authorMemberId))
      .where(and(this.visible(roomId), eq(announcements.id, id)))
      .for(lock, { of: announcements });
    if (!post) throw new NotFoundException('Announcement not found');
    return post;
  }

  private async checkImage(
    tx: Transaction,
    roomId: string,
    fileId?: string | null,
  ) {
    if (!fileId) return;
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
    if (!image)
      throw new UnprocessableEntityException(
        'Image must be uploaded to this room',
      );
  }

  private write<T>(
    actor: RoomMembership,
    work: (tx: Transaction, member: RoomMembership) => Promise<T>,
  ) {
    return this.db.transaction(async (tx) => {
      // Membership removals and ownership transfers take the room lock first.
      const [room] = await tx
        .select({ status: rooms.status })
        .from(rooms)
        .where(eq(rooms.id, actor.roomId))
        .for('share');
      if (room?.status !== 'ACTIVE') throw new ForbiddenException();
      const [current] = await tx
        .select({ role: roomMembers.role })
        .from(roomMembers)
        .where(
          and(
            eq(roomMembers.roomId, actor.roomId),
            eq(roomMembers.id, actor.id),
            eq(roomMembers.status, 'ACTIVE'),
          ),
        );
      if (!current) throw new ForbiddenException();
      return work(tx, { ...actor, role: current.role });
    });
  }
}

function forViewer(
  {
    pinnedAtText: _pin,
    createdAtText: _created,
    author: { avatarFileId, avatarUrl, ...authorInfo },
    ...post
  }: AnnouncementRow,
  actor: RoomMembership,
  fileUrls: FileUrlSigner,
): AnnouncementDto {
  const canEdit = authorInfo.userId === actor.userId;
  return {
    ...post,
    author: {
      ...authorInfo,
      avatarUrl: fileUrls.resolveAvatarUrl(avatarFileId, avatarUrl),
    },
    canEdit,
    canDelete: canEdit || actor.role === 'OWNER',
    canPin: actor.role === 'OWNER',
  };
}

function postCursor(post: AnnouncementRow) {
  const position = encodeCursor({ createdAt: post.createdAtText, id: post.id });
  return post.pinnedAtText ? `${position}.${post.pinnedAtText}` : position;
}

function afterCursor(cursor: string) {
  const separator = cursor.indexOf('.');
  const position = separator === -1 ? cursor : cursor.slice(0, separator);
  const { createdAt, id } = decodeCursor(position);
  const before = sql`(${announcements.createdAt}, ${announcements.id}) < (${createdAt}::timestamptz, ${id}::uuid)`;
  if (separator === -1) return and(isNull(announcements.pinnedAt), before);
  const timestamp = cursor.slice(separator + 1);
  if (!isCursorTimestamp(timestamp)) throw invalidCursor();
  return sql`(${announcements.pinnedAt} is null or ${announcements.pinnedAt} < ${timestamp}::timestamptz
    or (${announcements.pinnedAt} = ${timestamp}::timestamptz and ${before}))`;
}
