import { sql } from 'drizzle-orm';
import {
  boolean,
  check,
  date,
  foreignKey,
  index,
  integer,
  jsonb,
  primaryKey,
  snakeCase,
  text,
  time,
  unique,
  uniqueIndex,
  uuid,
} from 'drizzle-orm/pg-core';
import { id, money, timestamptz } from '../columns.js';
import { is, isIn, nonBlank, setTogether } from '../helpers.js';
import {
  issuePriority,
  issueStatus,
  messageType,
  pollStatus,
  receiptStatus,
} from './enums.js';
import { files } from './files.js';
import { expenses } from './finance.js';
import { roomMembers, rooms } from './rooms.js';

/**
 * README §6.2 `RECEIPT_SCAN` and §6.3 chat, polls, events and issues
 * (F7, F9–F11, F13). Owner: Nhật. `ON DELETE SET NULL (column)` FKs to
 * expenses are in the custom constraints migration.
 */

export const polls = snakeCase.table(
  'polls',
  {
    id: id(),
    roomId: uuid()
      .notNull()
      .references(() => rooms.id),
    creatorMemberId: uuid().notNull(),
    question: text().notNull(),
    multiple: boolean().notNull().default(false),
    deadline: timestamptz().notNull(),
    status: pollStatus().notNull().default('OPEN'),
    createdAt: timestamptz().notNull().defaultNow(),
    closedAt: timestamptz(),
  },
  (t) => [
    unique('polls_room_id_id_key').on(t.roomId, t.id),
    unique('polls_room_id_id_multiple_key').on(t.roomId, t.id, t.multiple),
    foreignKey({
      name: 'polls_creator_fk',
      columns: [t.roomId, t.creatorMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    index('polls_feed_idx').on(t.roomId, t.createdAt.desc(), t.id.desc()),
    index('polls_open_deadline_idx').on(t.deadline).where(is(t.status, 'OPEN')),
    check('polls_question_nonblank', nonBlank(t.question)),
    check('polls_deadline', sql`${t.deadline} > ${t.createdAt}`),
    check(
      'polls_closed_at',
      sql`(${is(t.status, 'CLOSED')}) = (${t.closedAt} is not null)`,
    ),
  ],
);

export const pollOptions = snakeCase.table(
  'poll_options',
  {
    id: id(),
    roomId: uuid().notNull(),
    pollId: uuid().notNull(),
    label: text().notNull(),
    position: integer().notNull(),
  },
  (t) => [
    foreignKey({
      name: 'poll_options_poll_fk',
      columns: [t.roomId, t.pollId],
      foreignColumns: [polls.roomId, polls.id],
    }).onDelete('cascade'),
    unique('poll_options_position_key').on(t.pollId, t.position),
    unique('poll_options_room_poll_id_key').on(t.roomId, t.pollId, t.id),
    check('poll_options_position_positive', sql`${t.position} > 0`),
    check('poll_options_label_nonblank', nonBlank(t.label)),
  ],
);

export const votes = snakeCase.table(
  'votes',
  {
    optionId: uuid().notNull(),
    memberId: uuid().notNull(),
    roomId: uuid().notNull(),
    pollId: uuid().notNull(),
    multiple: boolean().notNull(),
    createdAt: timestamptz().notNull().defaultNow(),
  },
  (t) => [
    primaryKey({ columns: [t.optionId, t.memberId] }),
    foreignKey({
      name: 'votes_option_fk',
      columns: [t.roomId, t.pollId, t.optionId],
      foreignColumns: [pollOptions.roomId, pollOptions.pollId, pollOptions.id],
    }).onDelete('cascade'),
    foreignKey({
      name: 'votes_poll_mode_fk',
      columns: [t.roomId, t.pollId, t.multiple],
      foreignColumns: [polls.roomId, polls.id, polls.multiple],
    }).onDelete('cascade'),
    foreignKey({
      name: 'votes_member_fk',
      columns: [t.roomId, t.memberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    uniqueIndex('votes_single_choice')
      .on(t.pollId, t.memberId)
      .where(sql`not ${t.multiple}`),
    index('votes_ballot_idx').on(t.pollId, t.memberId),
  ],
);

export const messages = snakeCase.table(
  'messages',
  {
    id: id(),
    roomId: uuid()
      .notNull()
      .references(() => rooms.id),
    senderMemberId: uuid(),
    type: messageType().notNull(),
    content: text(),
    replyToMessageId: uuid(),
    expenseId: uuid(),
    pollId: uuid(),
    pinnedByMemberId: uuid(),
    pinnedAt: timestamptz(),
    createdAt: timestamptz().notNull().defaultNow(),
    deletedAt: timestamptz(),
  },
  (t) => [
    unique('messages_room_id_id_key').on(t.roomId, t.id),
    foreignKey({
      name: 'messages_sender_fk',
      columns: [t.roomId, t.senderMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    foreignKey({
      name: 'messages_reply_fk',
      columns: [t.roomId, t.replyToMessageId],
      foreignColumns: [t.roomId, t.id],
    }),
    foreignKey({
      name: 'messages_expense_fk',
      columns: [t.roomId, t.expenseId],
      foreignColumns: [expenses.roomId, expenses.id],
    }),
    foreignKey({
      name: 'messages_poll_fk',
      columns: [t.roomId, t.pollId],
      foreignColumns: [polls.roomId, polls.id],
    }),
    foreignKey({
      name: 'messages_pinned_by_fk',
      columns: [t.roomId, t.pinnedByMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    index('messages_room_cursor_idx').on(
      t.roomId,
      t.createdAt.desc(),
      t.id.desc(),
    ),
    index('messages_pinned_idx')
      .on(t.roomId, t.pinnedAt.desc())
      .where(sql`${t.pinnedAt} is not null and ${t.deletedAt} is null`),
    check(
      'messages_sender',
      sql`${is(t.type, 'SYSTEM')} or ${t.senderMemberId} is not null`,
    ),
    check(
      'messages_expense_card',
      sql`(${is(t.type, 'EXPENSE_CARD')}) = (${t.expenseId} is not null)`,
    ),
    check(
      'messages_poll_card',
      sql`(${is(t.type, 'POLL_CARD')}) = (${t.pollId} is not null)`,
    ),
    check(
      'messages_text_body',
      sql`not ${isIn(t.type, ['TEXT', 'SYSTEM'])} or ${nonBlank(t.content)}`,
    ),
    check(
      'messages_reply_not_self',
      sql`${t.replyToMessageId} is null or ${t.replyToMessageId} <> ${t.id}`,
    ),
    check('messages_pin_pair', setTogether(t.pinnedAt, t.pinnedByMemberId)),
  ],
);

export const messageAttachments = snakeCase.table(
  'message_attachments',
  {
    messageId: uuid().notNull(),
    position: integer().notNull(),
    roomId: uuid().notNull(),
    fileId: uuid().notNull(),
  },
  (t) => [
    primaryKey({ columns: [t.messageId, t.position] }),
    foreignKey({
      name: 'message_attachments_message_fk',
      columns: [t.roomId, t.messageId],
      foreignColumns: [messages.roomId, messages.id],
    }).onDelete('cascade'),
    foreignKey({
      name: 'message_attachments_file_fk',
      columns: [t.roomId, t.fileId],
      foreignColumns: [files.roomId, files.id],
    }),
    unique('message_attachments_file_key').on(t.messageId, t.fileId),
    index('message_attachments_file_idx').on(t.roomId, t.fileId),
    check('message_attachments_position', sql`${t.position} > 0`),
  ],
);

export const chatReadStates = snakeCase.table(
  'chat_read_states',
  {
    memberId: uuid().primaryKey(),
    roomId: uuid().notNull(),
    lastReadMessageId: uuid().notNull(),
    updatedAt: timestamptz().notNull().defaultNow(),
  },
  (t) => [
    foreignKey({
      name: 'chat_read_states_member_fk',
      columns: [t.roomId, t.memberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }).onDelete('cascade'),
    foreignKey({
      name: 'chat_read_states_message_fk',
      columns: [t.roomId, t.lastReadMessageId],
      foreignColumns: [messages.roomId, messages.id],
    }),
    index('chat_read_states_message_idx').on(t.roomId, t.lastReadMessageId),
  ],
);

export const messageReactions = snakeCase.table(
  'message_reactions',
  {
    messageId: uuid().notNull(),
    memberId: uuid().notNull(),
    roomId: uuid().notNull(),
    emoji: text().notNull(),
    createdAt: timestamptz().notNull().defaultNow(),
  },
  (t) => [
    primaryKey({ columns: [t.messageId, t.memberId] }),
    foreignKey({
      name: 'message_reactions_message_fk',
      columns: [t.roomId, t.messageId],
      foreignColumns: [messages.roomId, messages.id],
    }).onDelete('cascade'),
    foreignKey({
      name: 'message_reactions_member_fk',
      columns: [t.roomId, t.memberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    index('message_reactions_member_idx').on(t.roomId, t.memberId),
    check('message_reactions_emoji_nonblank', nonBlank(t.emoji)),
  ],
);

export const receiptScans = snakeCase.table(
  'receipt_scans',
  {
    id: id(),
    roomId: uuid()
      .notNull()
      .references(() => rooms.id),
    messageId: uuid().notNull().unique(),
    fileId: uuid().notNull(),
    rawText: text().notNull(),
    total: money().notNull(),
    receiptDate: date(),
    receiptTime: time(),
    store: text(),
    categoryGuess: text(),
    fieldConfidence: jsonb()
      .notNull()
      .default(sql`'{}'::jsonb`),
    duplicateExpenseId: uuid(),
    expenseId: uuid().unique(),
    status: receiptStatus().notNull().default('DRAFT'),
    createdAt: timestamptz().notNull().defaultNow(),
    resolvedAt: timestamptz(),
  },
  (t) => [
    foreignKey({
      name: 'receipt_scans_message_fk',
      columns: [t.roomId, t.messageId],
      foreignColumns: [messages.roomId, messages.id],
    }),
    foreignKey({
      name: 'receipt_scans_file_fk',
      columns: [t.roomId, t.fileId],
      foreignColumns: [files.roomId, files.id],
    }),
    foreignKey({
      name: 'receipt_scans_expense_fk',
      columns: [t.roomId, t.expenseId],
      foreignColumns: [expenses.roomId, expenses.id],
    }),
    index('receipt_scans_candidates_idx').on(
      t.roomId,
      t.total,
      t.receiptDate,
      t.createdAt.desc(),
    ),
    index('receipt_scans_file_idx').on(t.roomId, t.fileId),
    check('receipt_scans_total_positive', sql`${t.total} > 0`),
    check(
      'receipt_scans_time_needs_date',
      sql`${t.receiptTime} is null or ${t.receiptDate} is not null`,
    ),
    check(
      'receipt_scans_confirmed_expense',
      sql`(${is(t.status, 'CONFIRMED')}) = (${t.expenseId} is not null)`,
    ),
    check(
      'receipt_scans_resolution',
      sql`(${is(t.status, 'DRAFT')}) = (${t.resolvedAt} is null)
        and (${t.resolvedAt} is null or ${t.resolvedAt} >= ${t.createdAt})`,
    ),
    check(
      'receipt_scans_confidence_object',
      sql`jsonb_typeof(${t.fieldConfidence}) = 'object'`,
    ),
  ],
);

export const events = snakeCase.table(
  'events',
  {
    id: id(),
    roomId: uuid()
      .notNull()
      .references(() => rooms.id),
    creatorMemberId: uuid().notNull(),
    title: text().notNull(),
    description: text(),
    location: text(),
    startsAt: timestamptz().notNull(),
    endsAt: timestamptz(),
    remindBeforeMin: integer(),
    createdAt: timestamptz().notNull().defaultNow(),
    updatedAt: timestamptz()
      .notNull()
      .defaultNow()
      .$onUpdate(() => new Date()),
  },
  (t) => [
    unique('events_room_id_id_key').on(t.roomId, t.id),
    foreignKey({
      name: 'events_creator_fk',
      columns: [t.roomId, t.creatorMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    index('events_calendar_idx').on(t.roomId, t.startsAt, t.id),
    index('events_reminder_idx')
      .on(t.startsAt)
      .where(sql`${t.remindBeforeMin} is not null`),
    check('events_title_nonblank', nonBlank(t.title)),
    check(
      'events_end_after_start',
      sql`${t.endsAt} is null or ${t.endsAt} > ${t.startsAt}`,
    ),
    check(
      'events_reminder_positive',
      sql`${t.remindBeforeMin} is null or ${t.remindBeforeMin} > 0`,
    ),
  ],
);

export const eventParticipants = snakeCase.table(
  'event_participants',
  {
    eventId: uuid().notNull(),
    memberId: uuid().notNull(),
    roomId: uuid().notNull(),
    remindedAt: timestamptz(),
  },
  (t) => [
    primaryKey({ columns: [t.eventId, t.memberId] }),
    foreignKey({
      name: 'event_participants_event_fk',
      columns: [t.roomId, t.eventId],
      foreignColumns: [events.roomId, events.id],
    }).onDelete('cascade'),
    foreignKey({
      name: 'event_participants_member_fk',
      columns: [t.roomId, t.memberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    index('event_participants_member_idx').on(t.roomId, t.memberId, t.eventId),
  ],
);

export const issues = snakeCase.table(
  'issues',
  {
    id: id(),
    roomId: uuid()
      .notNull()
      .references(() => rooms.id),
    reporterMemberId: uuid().notNull(),
    assigneeMemberId: uuid(),
    title: text().notNull(),
    description: text().notNull(),
    location: text().notNull(),
    priority: issuePriority().notNull().default('NORMAL'),
    status: issueStatus().notNull().default('NEW'),
    scheduledRepairAt: timestamptz(),
    estimatedCost: money(),
    repairExpenseId: uuid().unique(),
    createdAt: timestamptz().notNull().defaultNow(),
    updatedAt: timestamptz()
      .notNull()
      .defaultNow()
      .$onUpdate(() => new Date()),
  },
  (t) => [
    unique('issues_room_id_id_key').on(t.roomId, t.id),
    foreignKey({
      name: 'issues_reporter_fk',
      columns: [t.roomId, t.reporterMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    foreignKey({
      name: 'issues_assignee_fk',
      columns: [t.roomId, t.assigneeMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    index('issues_list_idx').on(
      t.roomId,
      t.status,
      t.createdAt.desc(),
      t.id.desc(),
    ),
    index('issues_assignee_idx').on(t.roomId, t.assigneeMemberId, t.status),
    check('issues_title_nonblank', nonBlank(t.title)),
    check('issues_description_nonblank', nonBlank(t.description)),
    check('issues_location_nonblank', nonBlank(t.location)),
    check(
      'issues_estimated_cost',
      sql`${t.estimatedCost} is null or ${t.estimatedCost} >= 0`,
    ),
  ],
);

export const issuePhotos = snakeCase.table(
  'issue_photos',
  {
    issueId: uuid().notNull(),
    position: integer().notNull(),
    roomId: uuid().notNull(),
    fileId: uuid().notNull(),
  },
  (t) => [
    primaryKey({ columns: [t.issueId, t.position] }),
    foreignKey({
      name: 'issue_photos_issue_fk',
      columns: [t.roomId, t.issueId],
      foreignColumns: [issues.roomId, issues.id],
    }).onDelete('cascade'),
    foreignKey({
      name: 'issue_photos_file_fk',
      columns: [t.roomId, t.fileId],
      foreignColumns: [files.roomId, files.id],
    }),
    unique('issue_photos_file_key').on(t.issueId, t.fileId),
    index('issue_photos_file_idx').on(t.roomId, t.fileId),
    check('issue_photos_position', sql`${t.position} > 0`),
  ],
);

export const issueUpdates = snakeCase.table(
  'issue_updates',
  {
    id: id(),
    roomId: uuid().notNull(),
    issueId: uuid().notNull(),
    authorMemberId: uuid().notNull(),
    body: text(),
    statusAfter: issueStatus(),
    createdAt: timestamptz().notNull().defaultNow(),
  },
  (t) => [
    unique('issue_updates_room_id_id_key').on(t.roomId, t.id),
    foreignKey({
      name: 'issue_updates_issue_fk',
      columns: [t.roomId, t.issueId],
      foreignColumns: [issues.roomId, issues.id],
    }),
    foreignKey({
      name: 'issue_updates_author_fk',
      columns: [t.roomId, t.authorMemberId],
      foreignColumns: [roomMembers.roomId, roomMembers.id],
    }),
    index('issue_updates_timeline_idx').on(
      t.issueId,
      t.createdAt.desc(),
      t.id.desc(),
    ),
    // "A note, a status or at least one photo": photos are checked by the
    // service, since a CHECK cannot see the photo table.
    check(
      'issue_updates_body_nonblank',
      sql`${t.body} is null or ${nonBlank(t.body)}`,
    ),
  ],
);

export const issueUpdatePhotos = snakeCase.table(
  'issue_update_photos',
  {
    updateId: uuid().notNull(),
    position: integer().notNull(),
    roomId: uuid().notNull(),
    fileId: uuid().notNull(),
  },
  (t) => [
    primaryKey({ columns: [t.updateId, t.position] }),
    foreignKey({
      name: 'issue_update_photos_update_fk',
      columns: [t.roomId, t.updateId],
      foreignColumns: [issueUpdates.roomId, issueUpdates.id],
    }).onDelete('cascade'),
    foreignKey({
      name: 'issue_update_photos_file_fk',
      columns: [t.roomId, t.fileId],
      foreignColumns: [files.roomId, files.id],
    }),
    unique('issue_update_photos_file_key').on(t.updateId, t.fileId),
    index('issue_update_photos_file_idx').on(t.roomId, t.fileId),
    check('issue_update_photos_position', sql`${t.position} > 0`),
  ],
);
