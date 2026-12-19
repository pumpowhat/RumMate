import { sql } from 'drizzle-orm';
import {
  check,
  index,
  jsonb,
  snakeCase,
  text,
  uniqueIndex,
  uuid,
} from 'drizzle-orm/pg-core';
import { id, timestamptz } from '../columns.js';
import { is, nonBlank, setTogether } from '../helpers.js';
import {
  reportAction,
  reportReason,
  reportStatus,
  reportTarget,
} from './enums.js';
import { users } from './identity.js';
import { rooms } from './rooms.js';

/**
 * README §6.3 moderation and audit (F25), plus notifications. Owner:
 * Nghĩa. `audit_logs` is append-only, enforced by a trigger in the custom
 * constraints migration.
 */

export const contentReports = snakeCase.table(
  'content_reports',
  {
    id: id(),
    reporterUserId: uuid()
      .notNull()
      .references(() => users.id),
    roomId: uuid().references(() => rooms.id),
    targetType: reportTarget().notNull(),
    // No FK: the target table depends on target_type.
    targetId: uuid().notNull(),
    reason: reportReason().notNull(),
    detail: text(),
    status: reportStatus().notNull().default('OPEN'),
    action: reportAction(),
    resolvedByUserId: uuid().references(() => users.id),
    resolutionNote: text(),
    createdAt: timestamptz().notNull().defaultNow(),
    resolvedAt: timestamptz(),
  },
  (t) => [
    uniqueIndex('content_reports_one_open')
      .on(t.reporterUserId, t.targetType, t.targetId)
      .where(is(t.status, 'OPEN')),
    index('content_reports_queue_idx').on(
      t.status,
      t.createdAt.desc(),
      t.id.desc(),
    ),
    index('content_reports_target_idx').on(t.targetType, t.targetId),
    check(
      'content_reports_room',
      sql`${is(t.targetType, 'USER')} or ${t.roomId} is not null`,
    ),
    check(
      'content_reports_other_detail',
      sql`${t.reason} <> 'OTHER' or ${nonBlank(t.detail)}`,
    ),
    check(
      'content_reports_resolution',
      sql`(${is(t.status, 'OPEN')}) = (${t.resolvedAt} is null)
        and ${setTogether(t.resolvedAt, t.resolvedByUserId)}
        and ${setTogether(t.resolvedAt, t.action)}
        and (${t.status} <> 'DISMISSED' or ${is(t.action, 'NONE')})`,
    ),
  ],
);

export const auditLogs = snakeCase.table(
  'audit_logs',
  {
    id: id(),
    roomId: uuid().references(() => rooms.id),
    // Null for scheduled jobs.
    actorUserId: uuid().references(() => users.id),
    // `<entity>.<verb>`, e.g. `absence.approved`.
    action: text().notNull(),
    entityType: text().notNull(),
    entityId: uuid().notNull(),
    data: jsonb(),
    createdAt: timestamptz().notNull().defaultNow(),
  },
  (t) => [
    index('audit_logs_room_idx').on(t.roomId, t.createdAt.desc()),
    index('audit_logs_entity_idx').on(
      t.entityType,
      t.entityId,
      t.createdAt.desc(),
    ),
    index('audit_logs_actor_idx').on(t.actorUserId, t.createdAt.desc()),
    check(
      'audit_logs_action_key',
      sql`${t.action} ~ '^[a-z][a-z_]*\\.[a-z][a-z_]*$'`,
    ),
    check('audit_logs_entity_type_nonblank', nonBlank(t.entityType)),
  ],
);

/**
 * The in-app notification list (README §5.5). FCM only delivers; this is the
 * record. `payload` holds `title`, `body`, `category` (the bottom-bar tab)
 * and the ids the app opens. Chat messages are pushed but not stored here.
 */
export const notifications = snakeCase.table(
  'notifications',
  {
    id: id(),
    userId: uuid()
      .notNull()
      .references(() => users.id, { onDelete: 'cascade' }),
    roomId: uuid().references(() => rooms.id, { onDelete: 'cascade' }),
    type: text().notNull(),
    payload: jsonb()
      .notNull()
      .default(sql`'{}'::jsonb`),
    readAt: timestamptz(),
    createdAt: timestamptz().notNull().defaultNow(),
  },
  (t) => [
    index('notifications_inbox_idx').on(t.userId, t.createdAt.desc()),
    index('notifications_unread_idx')
      .on(t.userId)
      .where(sql`${t.readAt} is null`),
    check('notifications_type_nonblank', nonBlank(t.type)),
  ],
);
