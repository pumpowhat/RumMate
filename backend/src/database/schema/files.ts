import { sql } from 'drizzle-orm';
import {
  bigint,
  check,
  index,
  snakeCase,
  text,
  unique,
  uuid,
} from 'drizzle-orm/pg-core';
import { id, timestamptz } from '../columns.js';
import { nonBlank } from '../helpers.js';
import { users } from './identity.js';
import { rooms } from './rooms.js';

/** README §6.3, `FILE`. Owner: Nhật. */

export const files = snakeCase.table(
  'files',
  {
    id: id(),
    // Null for a personal or not-yet-attached upload.
    roomId: uuid().references(() => rooms.id),
    uploaderUserId: uuid()
      .notNull()
      .references(() => users.id),
    storageKey: text().notNull().unique(),
    mimeType: text().notNull(),
    sizeBytes: bigint({ mode: 'number' }).notNull(),
    sha256: text().notNull(),
    createdAt: timestamptz().notNull().defaultNow(),
  },
  (t) => [
    // Target of every same-room FK to a file: (room_id, file_id).
    unique('files_room_id_id_key').on(t.roomId, t.id),
    index('files_room_sha256_idx').on(t.roomId, t.sha256),
    index('files_uploader_idx').on(t.uploaderUserId, t.createdAt.desc()),
    check('files_mime_nonblank', nonBlank(t.mimeType)),
    check('files_size_positive', sql`${t.sizeBytes} > 0`),
    check('files_sha256_hex', sql`${t.sha256} ~ '^[0-9a-f]{64}$'`),
  ],
);
