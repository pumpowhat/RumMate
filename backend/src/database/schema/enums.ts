import { pgEnum } from 'drizzle-orm/pg-core';

/**
 * Enums shared by several tables (README §6). A value list here is the API
 * contract too: DTOs and the Android client use the same strings.
 */

// Identity
export const systemRole = pgEnum('system_role', ['USER', 'ADMIN']);
export const userStatus = pgEnum('user_status', ['ACTIVE', 'LOCKED']);
export const revokeReason = pgEnum('revoke_reason', [
  'ROTATED',
  'LOGOUT',
  'REUSE',
  'ACCOUNT_LOCKED',
  'PASSWORD_RESET',
]);
export const accountActionPurpose = pgEnum('account_action_purpose', [
  'VERIFY_EMAIL',
  'RESET_PASSWORD',
]);

// Rooms and requests
export const roomStatus = pgEnum('room_status', ['ACTIVE', 'ARCHIVED']);
export const memberRole = pgEnum('member_role', ['OWNER', 'MEMBER']);
export const memberStatus = pgEnum('member_status', [
  'ACTIVE',
  'LEFT',
  'REMOVED',
]);
export const inviteStatus = pgEnum('invite_status', [
  'ACTIVE',
  'REVOKED',
  'EXPIRED',
]);
export const joinSource = pgEnum('join_source', ['QR', 'CODE']);
/** Submit → approve lifecycle of README §7.1. */
export const requestStatus = pgEnum('request_status', [
  'PENDING',
  'APPROVED',
  'REJECTED',
  'CANCELLED',
  'EXPIRED',
]);
export const leaveStatus = pgEnum('leave_status', [
  'PENDING',
  'APPROVED',
  'REJECTED',
  'CANCELLED',
]);
export const absenceReason = pgEnum('absence_reason', [
  'HOMETOWN',
  'BUSINESS_TRIP',
  'TRAVEL',
  'OTHER',
]);
export const ownershipReason = pgEnum('ownership_reason', [
  'MANUAL',
  'LEAVE',
  'ACCOUNT_LOCKED',
]);

// Finance
export const splitMode = pgEnum('split_mode', [
  'EQUAL',
  'PERCENT',
  'FIXED',
  'DAYS',
]);
export const expenseCategory = pgEnum('expense_category', [
  'FOOD',
  'UTILITIES',
  'RENT',
  'HOUSEHOLD',
  'REPAIR',
  'OTHER',
]);
export const expenseSource = pgEnum('expense_source', [
  'MANUAL',
  'RECEIPT',
  'RECURRING',
  'UTILITY',
  'SHOPPING',
  'ISSUE',
]);
export const chargeCycle = pgEnum('charge_cycle', ['MONTHLY', 'WEEKLY']);
export const chargeStatus = pgEnum('charge_status', [
  'ACTIVE',
  'PAUSED',
  'ENDED',
]);
/** Payments and fund transactions: confirmed by a person, never expire. */
export const paymentStatus = pgEnum('payment_status', [
  'PENDING',
  'CONFIRMED',
  'REJECTED',
  'CANCELLED',
]);
/** `CANCELLED`: the member left before the deposit was confirmed. */
export const depositStatus = pgEnum('deposit_status', [
  'UNPAID',
  'PENDING',
  'PAID',
  'CANCELLED',
]);
export const paymentRejectReason = pgEnum('payment_reject_reason', [
  'NOT_RECEIVED',
  'WRONG_AMOUNT',
  'UNCLEAR_PROOF',
  'OTHER',
]);
export const fundTxnKind = pgEnum('fund_txn_kind', [
  'CONTRIBUTE',
  'SPEND',
  'REFUND',
]);
export const settlementKind = pgEnum('settlement_kind', ['PERIOD', 'LEAVE']);
export const receiptStatus = pgEnum('receipt_status', [
  'DRAFT',
  'CONFIRMED',
  'CANCELLED',
]);
export const utilityKind = pgEnum('utility_kind', ['ELECTRIC', 'WATER']);
export const pricingMode = pgEnum('pricing_mode', ['FLAT', 'TIERED']);

// Collaboration
export const messageType = pgEnum('message_type', [
  'TEXT',
  'IMAGE',
  'RECEIPT',
  'EXPENSE_CARD',
  'POLL_CARD',
  'SYSTEM',
]);
export const pollStatus = pgEnum('poll_status', ['OPEN', 'CLOSED']);
export const issuePriority = pgEnum('issue_priority', ['NORMAL', 'URGENT']);
export const issueStatus = pgEnum('issue_status', [
  'NEW',
  'IN_PROGRESS',
  'DONE',
]);

// Household
export const chorePriority = pgEnum('chore_priority', [
  'LOW',
  'NORMAL',
  'HIGH',
]);
export const choreCadence = pgEnum('chore_cadence', [
  'DAILY',
  'WEEKLY',
  'MONTHLY',
]);
export const choreStatus = pgEnum('chore_status', [
  'TODO',
  'SUBMITTED',
  'DONE',
]);
export const shoppingOrigin = pgEnum('shopping_origin', [
  'MANUAL',
  'LOW_STOCK',
]);
export const shoppingStatus = pgEnum('shopping_status', [
  'NEEDED',
  'CLAIMED',
  'BOUGHT',
]);
export const assetCondition = pgEnum('asset_condition', [
  'GOOD',
  'WORN',
  'NEEDS_REPAIR',
  'BROKEN',
]);
export const assetLoanStatus = pgEnum('asset_loan_status', [
  'PENDING',
  'BORROWED',
  'DECLINED',
  'RETURN_PENDING',
  'RETURNED',
]);

// Moderation
export const reportTarget = pgEnum('report_target', [
  'MESSAGE',
  'ANNOUNCEMENT',
  'USER',
  'ROOM',
]);
export const reportReason = pgEnum('report_reason', [
  'SPAM',
  'HARASSMENT',
  'INAPPROPRIATE',
  'SCAM',
  'OTHER',
]);
export const reportStatus = pgEnum('report_status', [
  'OPEN',
  'RESOLVED',
  'DISMISSED',
]);
export const reportAction = pgEnum('report_action', [
  'NONE',
  'CONTENT_HIDDEN',
  'USER_LOCKED',
]);

/**
 * Delegable permission keys stored in `room_members.permissions` (README
 * §7.6). Owner-only actions come from `role = OWNER`, not from this list.
 */
export const PERMISSIONS = [
  'expense.create',
  'payment.approve',
  'fund.manage',
  'chore.assign',
  'inventory.manage',
  'member.approve',
] as const;
export type Permission = (typeof PERMISSIONS)[number];
