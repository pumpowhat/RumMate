import { sql } from 'drizzle-orm';
import {
  type AnyPgColumn,
  boolean,
  check,
  index,
  snakeCase,
  text,
  unique,
  uniqueIndex,
  uuid,
} from 'drizzle-orm/pg-core';
import { id, timestamptz } from '../columns.js';
import { nonBlank, setTogether } from '../helpers.js';
import {
  accountActionPurpose,
  revokeReason,
  systemRole,
  userStatus,
} from './enums.js';
import { files } from './files.js';

/** README §6.1 (F1). Owner: Nhật. */

export const users = snakeCase.table(
  'users',
  {
    id: id(),
    email: text().notNull().unique(),
    passwordHash: text(),
    googleSub: text().unique(),
    displayName: text().notNull(),
    avatarUrl: text(),
    avatarFileId: uuid().references((): AnyPgColumn => files.id, {
      onDelete: 'set null',
    }),
    systemRole: systemRole().notNull().default('USER'),
    status: userStatus().notNull().default('ACTIVE'),
    emailVerifiedAt: timestamptz(),
    // F1: signed up while the server could send email, so the account gets no
    // session until the email is verified. Older accounts stay false.
    emailVerificationRequired: boolean().notNull().default(false),
    // F17: where roommates transfer money to this user (VietQR). All three are
    // set together, or none.
    bankBin: text(),
    bankAccountNumber: text(),
    bankAccountName: text(),
    createdAt: timestamptz().notNull().defaultNow(),
  },
  (t) => [
    check(
      'users_email_normalized',
      sql`${t.email} = lower(btrim(${t.email})) and ${t.email} <> ''`,
    ),
    check('users_display_name_nonblank', nonBlank(t.displayName)),
    check(
      'users_login_method',
      sql`${t.passwordHash} is not null or ${t.googleSub} is not null`,
    ),
    check(
      'users_google_sub_nonblank',
      sql`${t.googleSub} is null or ${nonBlank(t.googleSub)}`,
    ),
    check(
      'users_bank_account_complete',
      sql`${setTogether(t.bankBin, t.bankAccountNumber)} and ${setTogether(t.bankBin, t.bankAccountName)}`,
    ),
    check(
      'users_bank_account_format',
      sql`${t.bankBin} is null or (${t.bankBin} ~ '^[0-9]{6}$'
        and ${t.bankAccountNumber} ~ '^[0-9A-Za-z]{4,19}$'
        and ${nonBlank(t.bankAccountName)})`,
    ),
  ],
);

export const refreshTokens = snakeCase.table(
  'refresh_tokens',
  {
    id: id(),
    userId: uuid()
      .notNull()
      .references(() => users.id, { onDelete: 'cascade' }),
    tokenHash: text().notNull().unique(),
    familyId: uuid().notNull(),
    // FK (user_id, family_id, replaced_token_id) is deferrable: see the
    // custom constraints migration.
    replacedTokenId: uuid().unique(),
    issuedAt: timestamptz().notNull().defaultNow(),
    expiresAt: timestamptz().notNull(),
    revokedAt: timestamptz(),
    revokeReason: revokeReason(),
  },
  (t) => [
    unique('refresh_tokens_user_family_id_key').on(t.userId, t.familyId, t.id),
    uniqueIndex('refresh_tokens_one_live_per_family')
      .on(t.userId, t.familyId)
      .where(sql`${t.revokedAt} is null`),
    uniqueIndex('refresh_tokens_one_root_per_family')
      .on(t.userId, t.familyId)
      .where(sql`${t.replacedTokenId} is null`),
    index('refresh_tokens_family_idx').on(t.userId, t.familyId, t.issuedAt),
    index('refresh_tokens_expires_idx').on(t.expiresAt),
    check(
      'refresh_tokens_expiry_after_issue',
      sql`${t.expiresAt} > ${t.issuedAt}`,
    ),
    check(
      'refresh_tokens_revocation_pair',
      setTogether(t.revokedAt, t.revokeReason),
    ),
    check(
      'refresh_tokens_revoked_after_issue',
      sql`${t.revokedAt} is null or ${t.revokedAt} >= ${t.issuedAt}`,
    ),
  ],
);

export const deviceTokens = snakeCase.table(
  'device_tokens',
  {
    id: id(),
    userId: uuid()
      .notNull()
      .references(() => users.id, { onDelete: 'cascade' }),
    fcmToken: text().notNull().unique(),
    createdAt: timestamptz().notNull().defaultNow(),
    lastSeenAt: timestamptz().notNull().defaultNow(),
  },
  (t) => [
    index('device_tokens_user_idx').on(t.userId),
    check('device_tokens_token_nonblank', nonBlank(t.fcmToken)),
  ],
);

export const accountActionTokens = snakeCase.table(
  'account_action_tokens',
  {
    id: id(),
    userId: uuid()
      .notNull()
      .references(() => users.id, { onDelete: 'cascade' }),
    purpose: accountActionPurpose().notNull(),
    tokenHash: text().notNull().unique(),
    emailAtIssue: text().notNull(),
    createdAt: timestamptz().notNull().defaultNow(),
    expiresAt: timestamptz().notNull(),
    consumedAt: timestamptz(),
  },
  (t) => [
    index('account_action_tokens_user_idx').on(
      t.userId,
      t.purpose,
      t.createdAt.desc(),
    ),
    index('account_action_tokens_expires_idx').on(t.expiresAt),
    check('account_action_tokens_expiry', sql`${t.expiresAt} > ${t.createdAt}`),
  ],
);
