import { sql } from 'drizzle-orm';
import {
  check,
  foreignKey,
  index,
  primaryKey,
  snakeCase,
  text,
  unique,
  uuid,
} from 'drizzle-orm/pg-core';
import { id, timestamptz } from '../columns.js';
import { nonBlank } from '../helpers.js';
import { files } from './files.js';
import { roomMembers, rooms } from './rooms.js';

/** README §6.3 announcements (F8). Owner: Khang. */

export const announcements = snakeCase.table(
  'announcements',
  {
    id: id(),
    roomId: uuid()
      .notNull()
      .references(() => rooms.id),
    authorMemberId: uuid().notNull(),
    title: text(),
    body: text().notNull(),
    imageFileId: uuid(),
    createdAt: timestamptz().notNull().defaultNow(),
    updatedAt: timestamptz()
      .notNull()
      .defaultNow()
      .$onUpdate(() => new Date()),
    pinnedAt: timestamptz(),
    deletedAt: timestamptz(),
  },
  (t) => [
    unique('announcements_room_id_id_key').on(t.roomId, t.id),
    foreignKey({
      name: 'announcements_author_fk',
      columns: [t.roomId, t.authorMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    foreignKey({
      name: 'announcements_image_fk',
      columns: [t.roomId, t.imageFileId],
      foreignColumns: [files.roomId, files.id],
    }),
    index('announcements_feed_idx')
      .on(t.roomId, t.pinnedAt.desc().nullsLast(), t.createdAt.desc())
      .where(sql`${t.deletedAt} is null`),
    check('announcements_body_nonblank', nonBlank(t.body)),
    check(
      'announcements_title_nonblank',
      sql`${t.title} is null or ${nonBlank(t.title)}`,
    ),
  ],
);

export const announcementReads = snakeCase.table(
  'announcement_reads',
  {
    announcementId: uuid().notNull(),
    memberId: uuid().notNull(),
    roomId: uuid().notNull(),
    readAt: timestamptz().notNull().defaultNow(),
  },
  (t) => [
    primaryKey({ columns: [t.announcementId, t.memberId] }),
    foreignKey({
      name: 'announcement_reads_announcement_fk',
      columns: [t.roomId, t.announcementId],
      foreignColumns: [announcements.roomId, announcements.id],
    }).onDelete('cascade'),
    foreignKey({
      name: 'announcement_reads_member_fk',
      columns: [t.roomId, t.memberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
  ],
);
