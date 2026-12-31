import { sql } from 'drizzle-orm';
import {
  check,
  date,
  foreignKey,
  index,
  integer,
  snakeCase,
  text,
  unique,
  uniqueIndex,
  uuid,
} from 'drizzle-orm/pg-core';
import { id, money, timestamptz } from '../columns.js';
import { is, isIn, nonBlank, resolvedWhenNotPending } from '../helpers.js';
import {
  inviteStatus,
  joinSource,
  memberRole,
  memberStatus,
  PERMISSIONS,
  requestStatus,
  roomStatus,
  splitMode,
} from './enums.js';
import { users } from './identity.js';

/** README §6.1 (F2–F4). Owner: Khang. */

const permissionKeys = sql.raw(
  `ARRAY[${PERMISSIONS.map((p) => `'${p}'`).join(', ')}]::text[]`,
);

export const rooms = snakeCase.table(
  'rooms',
  {
    id: id(),
    name: text().notNull(),
    address: text(),
    // FK to files (SET NULL) and the deferred owner FK live in the custom
    // constraints migration.
    photoFileId: uuid(),
    maxMembers: integer().notNull(),
    ownerMemberId: uuid(),
    defaultSplitMode: splitMode().notNull().default('EQUAL'),
    // Asked from each new member on approval (F26); 0 asks for nothing.
    defaultDeposit: money().notNull().default(0),
    status: roomStatus().notNull().default('ACTIVE'),
    createdAt: timestamptz().notNull().defaultNow(),
  },
  (t) => [
    check('rooms_name_nonblank', nonBlank(t.name)),
    check('rooms_max_members_positive', sql`${t.maxMembers} > 0`),
    check('rooms_default_deposit', sql`${t.defaultDeposit} >= 0`),
    // An OCR draft uses the room default, which has no per-member weights.
    check(
      'rooms_default_split_mode',
      isIn(t.defaultSplitMode, ['EQUAL', 'DAYS']),
    ),
    check(
      'rooms_owner_when_active',
      sql`(${is(t.status, 'ACTIVE')}) = (${t.ownerMemberId} is not null)`,
    ),
  ],
);

export const roomMembers = snakeCase.table(
  'room_members',
  {
    id: id(),
    roomId: uuid()
      .notNull()
      .references(() => rooms.id),
    userId: uuid()
      .notNull()
      .references(() => users.id),
    role: memberRole().notNull().default('MEMBER'),
    permissions: text()
      .array()
      .notNull()
      .default(sql`ARRAY['expense.create']::text[]`),
    status: memberStatus().notNull().default('ACTIVE'),
    joinedAt: timestamptz().notNull().defaultNow(),
    moveInOn: date(),
    leftAt: timestamptz(),
  },
  (t) => [
    unique('room_members_room_id_id_key').on(t.roomId, t.id),
    uniqueIndex('room_members_active_user')
      .on(t.roomId, t.userId)
      .where(is(t.status, 'ACTIVE')),
    uniqueIndex('room_members_one_active_owner')
      .on(t.roomId)
      .where(sql`${is(t.role, 'OWNER')} and ${is(t.status, 'ACTIVE')}`),
    index('room_members_user_idx').on(t.userId, t.joinedAt.desc()),
    check(
      'room_members_left_at_iff_inactive',
      sql`(${is(t.status, 'ACTIVE')}) = (${t.leftAt} is null)`,
    ),
    check(
      'room_members_left_after_join',
      sql`${t.leftAt} is null or ${t.leftAt} >= ${t.joinedAt}`,
    ),
    check(
      'room_members_owner_active',
      sql`${is(t.role, 'MEMBER')} or ${is(t.status, 'ACTIVE')}`,
    ),
    check(
      'room_members_permission_keys',
      sql`${t.permissions} <@ ${permissionKeys} and array_position(${t.permissions}, null) is null`,
    ),
  ],
);

export const invites = snakeCase.table(
  'invites',
  {
    id: id(),
    roomId: uuid()
      .notNull()
      .references(() => rooms.id),
    createdByMemberId: uuid().notNull(),
    code: text().notNull().unique(),
    status: inviteStatus().notNull().default('ACTIVE'),
    createdAt: timestamptz().notNull().defaultNow(),
    expiresAt: timestamptz()
      .notNull()
      .default(sql`now() + interval '24 hours'`),
    revokedAt: timestamptz(),
    maxUses: integer(),
  },
  (t) => [
    unique('invites_room_id_id_key').on(t.roomId, t.id),
    foreignKey({
      name: 'invites_creator_fk',
      columns: [t.roomId, t.createdByMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    uniqueIndex('invites_one_active_per_room')
      .on(t.roomId)
      .where(is(t.status, 'ACTIVE')),
    index('invites_active_expiry_idx')
      .on(t.expiresAt)
      .where(is(t.status, 'ACTIVE')),
    check(
      'invites_code_normalized',
      sql`${t.code} = upper(btrim(${t.code})) and ${t.code} <> ''`,
    ),
    check('invites_expiry', sql`${t.expiresAt} > ${t.createdAt}`),
    check(
      'invites_max_uses_positive',
      sql`${t.maxUses} is null or ${t.maxUses} > 0`,
    ),
    check(
      'invites_revoked_at_iff_revoked',
      sql`(${is(t.status, 'REVOKED')}) = (${t.revokedAt} is not null)`,
    ),
  ],
);

export const joinRequests = snakeCase.table(
  'join_requests',
  {
    id: id(),
    roomId: uuid()
      .notNull()
      .references(() => rooms.id),
    userId: uuid()
      .notNull()
      .references(() => users.id),
    inviteId: uuid().notNull(),
    source: joinSource().notNull(),
    status: requestStatus().notNull().default('PENDING'),
    requestedAt: timestamptz().notNull().defaultNow(),
    // 7 days after submission (README §6.1). The default only makes the
    // column optional on insert: the join_requests_expiry_from_request
    // trigger always sets it to requested_at + 168 hours.
    expiresAt: timestamptz()
      .notNull()
      .default(sql`now() + interval '7 days'`),
    resolvedAt: timestamptz(),
    reviewedByMemberId: uuid(),
    rejectReason: text(),
  },
  (t) => [
    foreignKey({
      name: 'join_requests_invite_fk',
      columns: [t.roomId, t.inviteId],
      foreignColumns: [invites.roomId, invites.id],
    }),
    foreignKey({
      name: 'join_requests_reviewer_fk',
      columns: [t.roomId, t.reviewedByMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    uniqueIndex('join_requests_one_pending')
      .on(t.roomId, t.userId)
      .where(is(t.status, 'PENDING')),
    index('join_requests_room_idx').on(t.roomId, t.requestedAt.desc()),
    index('join_requests_user_idx').on(
      t.userId,
      t.status,
      t.requestedAt.desc(),
    ),
    index('join_requests_invite_idx').on(t.roomId, t.inviteId),
    index('join_requests_pending_expiry_idx')
      .on(t.expiresAt)
      .where(is(t.status, 'PENDING')),
    check('join_requests_expiry', sql`${t.expiresAt} > ${t.requestedAt}`),
    check(
      'join_requests_resolution',
      resolvedWhenNotPending(t.status, t.resolvedAt),
    ),
    check(
      'join_requests_reviewer',
      sql`not ${isIn(t.status, ['APPROVED', 'REJECTED'])} or ${t.reviewedByMemberId} is not null`,
    ),
    check(
      'join_requests_reject_reason',
      sql`${t.status} <> 'REJECTED' or ${nonBlank(t.rejectReason)}`,
    ),
  ],
);

export const permissionLogs = snakeCase.table(
  'permission_logs',
  {
    id: id(),
    roomId: uuid()
      .notNull()
      .references(() => rooms.id),
    memberId: uuid().notNull(),
    changedByMemberId: uuid().notNull(),
    before: text().array().notNull(),
    after: text().array().notNull(),
    createdAt: timestamptz().notNull().defaultNow(),
  },
  (t) => [
    foreignKey({
      name: 'permission_logs_member_fk',
      columns: [t.roomId, t.memberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    foreignKey({
      name: 'permission_logs_actor_fk',
      columns: [t.roomId, t.changedByMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    index('permission_logs_member_idx').on(
      t.roomId,
      t.memberId,
      t.createdAt.desc(),
    ),
    check(
      'permission_logs_keys',
      sql`${t.before} <@ ${permissionKeys} and ${t.after} <@ ${permissionKeys}`,
    ),
  ],
);
