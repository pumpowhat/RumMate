CREATE TYPE "absence_reason" AS ENUM('HOMETOWN', 'BUSINESS_TRIP', 'TRAVEL', 'OTHER');--> statement-breakpoint
CREATE TYPE "account_action_purpose" AS ENUM('VERIFY_EMAIL', 'RESET_PASSWORD');--> statement-breakpoint
CREATE TYPE "asset_condition" AS ENUM('GOOD', 'WORN', 'NEEDS_REPAIR', 'BROKEN');--> statement-breakpoint
CREATE TYPE "asset_loan_status" AS ENUM('PENDING', 'BORROWED', 'DECLINED', 'RETURN_PENDING', 'RETURNED');--> statement-breakpoint
CREATE TYPE "charge_cycle" AS ENUM('MONTHLY', 'WEEKLY');--> statement-breakpoint
CREATE TYPE "charge_status" AS ENUM('ACTIVE', 'PAUSED', 'ENDED');--> statement-breakpoint
CREATE TYPE "chore_cadence" AS ENUM('WEEKLY');--> statement-breakpoint
CREATE TYPE "chore_priority" AS ENUM('LOW', 'NORMAL', 'HIGH');--> statement-breakpoint
CREATE TYPE "chore_status" AS ENUM('TODO', 'SUBMITTED', 'DONE');--> statement-breakpoint
CREATE TYPE "expense_category" AS ENUM('FOOD', 'UTILITIES', 'RENT', 'HOUSEHOLD', 'REPAIR', 'OTHER');--> statement-breakpoint
CREATE TYPE "expense_source" AS ENUM('MANUAL', 'RECEIPT', 'RECURRING', 'UTILITY', 'SHOPPING', 'ISSUE');--> statement-breakpoint
CREATE TYPE "fund_txn_kind" AS ENUM('CONTRIBUTE', 'SPEND', 'REFUND');--> statement-breakpoint
CREATE TYPE "invite_status" AS ENUM('ACTIVE', 'REVOKED', 'EXPIRED');--> statement-breakpoint
CREATE TYPE "issue_priority" AS ENUM('NORMAL', 'URGENT');--> statement-breakpoint
CREATE TYPE "issue_status" AS ENUM('NEW', 'IN_PROGRESS', 'DONE');--> statement-breakpoint
CREATE TYPE "join_source" AS ENUM('QR', 'CODE');--> statement-breakpoint
CREATE TYPE "leave_status" AS ENUM('PENDING', 'APPROVED', 'REJECTED', 'CANCELLED');--> statement-breakpoint
CREATE TYPE "member_role" AS ENUM('OWNER', 'MEMBER');--> statement-breakpoint
CREATE TYPE "member_status" AS ENUM('ACTIVE', 'LEFT', 'REMOVED');--> statement-breakpoint
CREATE TYPE "message_type" AS ENUM('TEXT', 'IMAGE', 'RECEIPT', 'EXPENSE_CARD', 'POLL_CARD', 'SYSTEM');--> statement-breakpoint
CREATE TYPE "ownership_reason" AS ENUM('MANUAL', 'LEAVE', 'ACCOUNT_LOCKED');--> statement-breakpoint
CREATE TYPE "payment_reject_reason" AS ENUM('NOT_RECEIVED', 'WRONG_AMOUNT', 'UNCLEAR_PROOF', 'OTHER');--> statement-breakpoint
CREATE TYPE "payment_status" AS ENUM('PENDING', 'CONFIRMED', 'REJECTED', 'CANCELLED');--> statement-breakpoint
CREATE TYPE "poll_status" AS ENUM('OPEN', 'CLOSED');--> statement-breakpoint
CREATE TYPE "pricing_mode" AS ENUM('FLAT', 'TIERED');--> statement-breakpoint
CREATE TYPE "receipt_status" AS ENUM('DRAFT', 'CONFIRMED', 'CANCELLED');--> statement-breakpoint
CREATE TYPE "report_action" AS ENUM('NONE', 'CONTENT_HIDDEN', 'USER_LOCKED');--> statement-breakpoint
CREATE TYPE "report_reason" AS ENUM('SPAM', 'HARASSMENT', 'INAPPROPRIATE', 'SCAM', 'OTHER');--> statement-breakpoint
CREATE TYPE "report_status" AS ENUM('OPEN', 'RESOLVED', 'DISMISSED');--> statement-breakpoint
CREATE TYPE "report_target" AS ENUM('MESSAGE', 'ANNOUNCEMENT', 'USER', 'ROOM');--> statement-breakpoint
CREATE TYPE "request_status" AS ENUM('PENDING', 'APPROVED', 'REJECTED', 'CANCELLED', 'EXPIRED');--> statement-breakpoint
CREATE TYPE "revoke_reason" AS ENUM('ROTATED', 'LOGOUT', 'REUSE', 'ACCOUNT_LOCKED', 'PASSWORD_RESET');--> statement-breakpoint
CREATE TYPE "room_status" AS ENUM('ACTIVE', 'ARCHIVED');--> statement-breakpoint
CREATE TYPE "settlement_kind" AS ENUM('PERIOD', 'LEAVE');--> statement-breakpoint
CREATE TYPE "shopping_origin" AS ENUM('MANUAL', 'LOW_STOCK');--> statement-breakpoint
CREATE TYPE "shopping_status" AS ENUM('NEEDED', 'CLAIMED', 'BOUGHT');--> statement-breakpoint
CREATE TYPE "split_mode" AS ENUM('EQUAL', 'PERCENT', 'FIXED', 'DAYS');--> statement-breakpoint
CREATE TYPE "system_role" AS ENUM('USER', 'ADMIN');--> statement-breakpoint
CREATE TYPE "user_status" AS ENUM('ACTIVE', 'LOCKED');--> statement-breakpoint
CREATE TYPE "utility_kind" AS ENUM('ELECTRIC', 'WATER');--> statement-breakpoint
CREATE TABLE "account_action_tokens" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"user_id" uuid NOT NULL,
	"purpose" "account_action_purpose" NOT NULL,
	"token_hash" text NOT NULL UNIQUE,
	"email_at_issue" text NOT NULL,
	"created_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	"expires_at" timestamp(3) with time zone NOT NULL,
	"consumed_at" timestamp(3) with time zone,
	CONSTRAINT "account_action_tokens_expiry" CHECK ("expires_at" > "created_at")
);
--> statement-breakpoint
CREATE TABLE "device_tokens" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"user_id" uuid NOT NULL,
	"fcm_token" text NOT NULL UNIQUE,
	"created_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	"last_seen_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	CONSTRAINT "device_tokens_token_nonblank" CHECK (btrim(coalesce("fcm_token", '')) <> '')
);
--> statement-breakpoint
CREATE TABLE "refresh_tokens" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"user_id" uuid NOT NULL,
	"token_hash" text NOT NULL UNIQUE,
	"family_id" uuid NOT NULL,
	"replaced_token_id" uuid UNIQUE,
	"issued_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	"expires_at" timestamp(3) with time zone NOT NULL,
	"revoked_at" timestamp(3) with time zone,
	"revoke_reason" "revoke_reason",
	CONSTRAINT "refresh_tokens_user_family_id_key" UNIQUE("user_id","family_id","id"),
	CONSTRAINT "refresh_tokens_expiry_after_issue" CHECK ("expires_at" > "issued_at"),
	CONSTRAINT "refresh_tokens_revocation_pair" CHECK (("revoked_at" is null) = ("revoke_reason" is null)),
	CONSTRAINT "refresh_tokens_revoked_after_issue" CHECK ("revoked_at" is null or "revoked_at" >= "issued_at")
);
--> statement-breakpoint
CREATE TABLE "users" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"email" text NOT NULL UNIQUE,
	"password_hash" text,
	"google_sub" text UNIQUE,
	"display_name" text NOT NULL,
	"avatar_url" text,
	"system_role" "system_role" DEFAULT 'USER'::"system_role" NOT NULL,
	"status" "user_status" DEFAULT 'ACTIVE'::"user_status" NOT NULL,
	"email_verified_at" timestamp(3) with time zone,
	"created_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	CONSTRAINT "users_email_normalized" CHECK ("email" = lower(btrim("email")) and "email" <> ''),
	CONSTRAINT "users_display_name_nonblank" CHECK (btrim(coalesce("display_name", '')) <> ''),
	CONSTRAINT "users_login_method" CHECK ("password_hash" is not null or "google_sub" is not null),
	CONSTRAINT "users_google_sub_nonblank" CHECK ("google_sub" is null or btrim(coalesce("google_sub", '')) <> '')
);
--> statement-breakpoint
CREATE TABLE "invites" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"room_id" uuid NOT NULL,
	"created_by_member_id" uuid NOT NULL,
	"code" text NOT NULL UNIQUE,
	"status" "invite_status" DEFAULT 'ACTIVE'::"invite_status" NOT NULL,
	"created_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	"expires_at" timestamp(3) with time zone DEFAULT now() + interval '24 hours' NOT NULL,
	"revoked_at" timestamp(3) with time zone,
	"max_uses" integer,
	CONSTRAINT "invites_room_id_id_key" UNIQUE("room_id","id"),
	CONSTRAINT "invites_code_normalized" CHECK ("code" = upper(btrim("code")) and "code" <> ''),
	CONSTRAINT "invites_expiry" CHECK ("expires_at" > "created_at"),
	CONSTRAINT "invites_max_uses_positive" CHECK ("max_uses" is null or "max_uses" > 0),
	CONSTRAINT "invites_revoked_at_iff_revoked" CHECK (("status" = 'REVOKED') = ("revoked_at" is not null))
);
--> statement-breakpoint
CREATE TABLE "join_requests" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"room_id" uuid NOT NULL,
	"user_id" uuid NOT NULL,
	"invite_id" uuid NOT NULL,
	"source" "join_source" NOT NULL,
	"status" "request_status" DEFAULT 'PENDING'::"request_status" NOT NULL,
	"requested_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	"expires_at" timestamp(3) with time zone DEFAULT now() + interval '7 days' NOT NULL,
	"resolved_at" timestamp(3) with time zone,
	"reviewed_by_member_id" uuid,
	"reject_reason" text,
	CONSTRAINT "join_requests_expiry" CHECK ("expires_at" > "requested_at"),
	CONSTRAINT "join_requests_resolution" CHECK (("status" = 'PENDING') = ("resolved_at" is null)),
	CONSTRAINT "join_requests_reviewer" CHECK (not "status" in ('APPROVED', 'REJECTED') or "reviewed_by_member_id" is not null),
	CONSTRAINT "join_requests_reject_reason" CHECK ("status" <> 'REJECTED' or btrim(coalesce("reject_reason", '')) <> '')
);
--> statement-breakpoint
CREATE TABLE "permission_logs" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"room_id" uuid NOT NULL,
	"member_id" uuid NOT NULL,
	"changed_by_member_id" uuid NOT NULL,
	"before" text[] NOT NULL,
	"after" text[] NOT NULL,
	"created_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	CONSTRAINT "permission_logs_keys" CHECK ("before" <@ ARRAY['expense.create', 'payment.approve', 'fund.manage', 'chore.assign', 'inventory.manage', 'member.approve']::text[] and "after" <@ ARRAY['expense.create', 'payment.approve', 'fund.manage', 'chore.assign', 'inventory.manage', 'member.approve']::text[])
);
--> statement-breakpoint
CREATE TABLE "room_members" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"room_id" uuid NOT NULL,
	"user_id" uuid NOT NULL,
	"role" "member_role" DEFAULT 'MEMBER'::"member_role" NOT NULL,
	"permissions" text[] DEFAULT ARRAY['expense.create']::text[] NOT NULL,
	"status" "member_status" DEFAULT 'ACTIVE'::"member_status" NOT NULL,
	"joined_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	"move_in_on" date,
	"left_at" timestamp(3) with time zone,
	CONSTRAINT "room_members_room_id_id_key" UNIQUE("room_id","id"),
	CONSTRAINT "room_members_left_at_iff_inactive" CHECK (("status" = 'ACTIVE') = ("left_at" is null)),
	CONSTRAINT "room_members_left_after_join" CHECK ("left_at" is null or "left_at" >= "joined_at"),
	CONSTRAINT "room_members_owner_active" CHECK ("role" = 'MEMBER' or "status" = 'ACTIVE'),
	CONSTRAINT "room_members_permission_keys" CHECK ("permissions" <@ ARRAY['expense.create', 'payment.approve', 'fund.manage', 'chore.assign', 'inventory.manage', 'member.approve']::text[] and array_position("permissions", null) is null)
);
--> statement-breakpoint
CREATE TABLE "rooms" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"name" text NOT NULL,
	"address" text,
	"photo_file_id" uuid,
	"max_members" integer NOT NULL,
	"owner_member_id" uuid,
	"default_split_mode" "split_mode" DEFAULT 'EQUAL'::"split_mode" NOT NULL,
	"status" "room_status" DEFAULT 'ACTIVE'::"room_status" NOT NULL,
	"created_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	CONSTRAINT "rooms_name_nonblank" CHECK (btrim(coalesce("name", '')) <> ''),
	CONSTRAINT "rooms_max_members_positive" CHECK ("max_members" > 0),
	CONSTRAINT "rooms_default_split_mode" CHECK ("default_split_mode" in ('EQUAL', 'DAYS')),
	CONSTRAINT "rooms_owner_when_active" CHECK (("status" = 'ACTIVE') = ("owner_member_id" is not null))
);
--> statement-breakpoint
CREATE TABLE "files" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"room_id" uuid,
	"uploader_user_id" uuid NOT NULL,
	"storage_key" text NOT NULL UNIQUE,
	"mime_type" text NOT NULL,
	"size_bytes" bigint NOT NULL,
	"sha256" text NOT NULL,
	"created_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	CONSTRAINT "files_room_id_id_key" UNIQUE("room_id","id"),
	CONSTRAINT "files_mime_nonblank" CHECK (btrim(coalesce("mime_type", '')) <> ''),
	CONSTRAINT "files_size_positive" CHECK ("size_bytes" > 0),
	CONSTRAINT "files_sha256_hex" CHECK ("sha256" ~ '^[0-9a-f]{64}$')
);
--> statement-breakpoint
CREATE TABLE "absences" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"room_id" uuid NOT NULL,
	"member_id" uuid NOT NULL,
	"start_date" date NOT NULL,
	"end_date" date NOT NULL,
	"reason" "absence_reason" NOT NULL,
	"note" text,
	"status" "request_status" DEFAULT 'PENDING'::"request_status" NOT NULL,
	"requested_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	"reviewed_by_member_id" uuid,
	"resolved_at" timestamp(3) with time zone,
	"reject_reason" text,
	CONSTRAINT "absences_dates" CHECK ("end_date" >= "start_date"),
	CONSTRAINT "absences_other_note" CHECK ("reason" <> 'OTHER' or btrim(coalesce("note", '')) <> ''),
	CONSTRAINT "absences_resolution" CHECK (("status" = 'PENDING') = ("resolved_at" is null)),
	CONSTRAINT "absences_reviewer" CHECK (not "status" in ('APPROVED', 'REJECTED') or "reviewed_by_member_id" is not null),
	CONSTRAINT "absences_reject_reason" CHECK ("status" <> 'REJECTED' or btrim(coalesce("reject_reason", '')) <> '')
);
--> statement-breakpoint
CREATE TABLE "leave_requests" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"room_id" uuid NOT NULL,
	"member_id" uuid NOT NULL,
	"successor_member_id" uuid,
	"note" text,
	"status" "leave_status" DEFAULT 'PENDING'::"leave_status" NOT NULL,
	"fund_refund" bigint DEFAULT 0 NOT NULL,
	"requested_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	"reviewed_by_member_id" uuid,
	"resolved_at" timestamp(3) with time zone,
	"reject_reason" text,
	CONSTRAINT "leave_requests_room_id_id_key" UNIQUE("room_id","id"),
	CONSTRAINT "leave_requests_refund" CHECK ("fund_refund" >= 0),
	CONSTRAINT "leave_requests_successor_differs" CHECK ("successor_member_id" is null or "successor_member_id" <> "member_id"),
	CONSTRAINT "leave_requests_resolution" CHECK (("status" = 'PENDING') = ("resolved_at" is null)),
	CONSTRAINT "leave_requests_reviewer" CHECK (not "status" in ('APPROVED', 'REJECTED') or "reviewed_by_member_id" is not null),
	CONSTRAINT "leave_requests_reject_reason" CHECK ("status" <> 'REJECTED' or btrim(coalesce("reject_reason", '')) <> '')
);
--> statement-breakpoint
CREATE TABLE "ownership_transfers" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"room_id" uuid NOT NULL,
	"from_member_id" uuid NOT NULL,
	"to_member_id" uuid NOT NULL,
	"reason" "ownership_reason" NOT NULL,
	"leave_request_id" uuid UNIQUE,
	"initiated_by_member_id" uuid,
	"created_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	CONSTRAINT "ownership_transfers_members_differ" CHECK ("from_member_id" <> "to_member_id"),
	CONSTRAINT "ownership_transfers_leave_link" CHECK (("reason" = 'LEAVE') = ("leave_request_id" is not null)),
	CONSTRAINT "ownership_transfers_initiator" CHECK (("reason" = 'MANUAL') = ("initiated_by_member_id" is not null) or "reason" = 'LEAVE')
);
--> statement-breakpoint
CREATE TABLE "charge_periods" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"room_id" uuid NOT NULL,
	"charge_id" uuid NOT NULL,
	"period_start" date NOT NULL,
	"due_on" date NOT NULL,
	"reminded_at" timestamp(3) with time zone,
	"expense_id" uuid UNIQUE,
	"created_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	CONSTRAINT "charge_periods_charge_period_key" UNIQUE("charge_id","period_start"),
	CONSTRAINT "charge_periods_due" CHECK ("due_on" >= "period_start")
);
--> statement-breakpoint
CREATE TABLE "expense_splits" (
	"expense_id" uuid,
	"member_id" uuid,
	"room_id" uuid NOT NULL,
	"share" bigint NOT NULL,
	"weight" numeric(7,2),
	CONSTRAINT "expense_splits_pkey" PRIMARY KEY("expense_id","member_id"),
	CONSTRAINT "expense_splits_share" CHECK ("share" >= 0),
	CONSTRAINT "expense_splits_weight" CHECK ("weight" is null or "weight" >= 0)
);
--> statement-breakpoint
CREATE TABLE "expenses" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"room_id" uuid NOT NULL,
	"payer_member_id" uuid NOT NULL,
	"created_by_member_id" uuid NOT NULL,
	"title" text NOT NULL,
	"amount" bigint NOT NULL,
	"category" "expense_category" DEFAULT 'OTHER'::"expense_category" NOT NULL,
	"spent_on" date NOT NULL,
	"split_mode" "split_mode" NOT NULL,
	"stay_from" date,
	"stay_to" date,
	"source" "expense_source" DEFAULT 'MANUAL'::"expense_source" NOT NULL,
	"source_id" uuid,
	"receipt_file_id" uuid,
	"note" text,
	"created_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	"updated_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	"deleted_at" timestamp(3) with time zone,
	CONSTRAINT "expenses_room_id_id_key" UNIQUE("room_id","id"),
	CONSTRAINT "expenses_title_nonblank" CHECK (btrim(coalesce("title", '')) <> ''),
	CONSTRAINT "expenses_amount_positive" CHECK ("amount" > 0),
	CONSTRAINT "expenses_stay_period" CHECK (("split_mode" = 'DAYS' and "stay_from" is not null and "stay_to" >= "stay_from")
        or ("split_mode" <> 'DAYS' and "stay_from" is null and "stay_to" is null)),
	CONSTRAINT "expenses_source_id" CHECK (("source" = 'MANUAL') = ("source_id" is null))
);
--> statement-breakpoint
CREATE TABLE "fund_txns" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"room_id" uuid NOT NULL,
	"member_id" uuid NOT NULL,
	"recorded_by_member_id" uuid NOT NULL,
	"kind" "fund_txn_kind" NOT NULL,
	"amount" bigint NOT NULL,
	"period_month" date,
	"reason" text,
	"file_id" uuid,
	"leave_request_id" uuid UNIQUE,
	"status" "payment_status" DEFAULT 'PENDING'::"payment_status" NOT NULL,
	"reviewed_by_member_id" uuid,
	"created_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	"resolved_at" timestamp(3) with time zone,
	CONSTRAINT "fund_txns_amount_positive" CHECK ("amount" > 0),
	CONSTRAINT "fund_txns_period_month" CHECK (("kind" = 'CONTRIBUTE') = ("period_month" is not null)
        and ("period_month" is null or extract(day from "period_month") = 1)),
	CONSTRAINT "fund_txns_spend_proof" CHECK ("kind" <> 'SPEND' or (btrim(coalesce("reason", '')) <> '' and "file_id" is not null)),
	CONSTRAINT "fund_txns_refund_link" CHECK (("kind" = 'REFUND') = ("leave_request_id" is not null)),
	CONSTRAINT "fund_txns_resolution" CHECK (("status" = 'PENDING') = ("resolved_at" is null)
        and ("resolved_at" is null) = ("reviewed_by_member_id" is null))
);
--> statement-breakpoint
CREATE TABLE "member_balances" (
	"member_id" uuid PRIMARY KEY,
	"room_id" uuid NOT NULL,
	"net" bigint DEFAULT 0 NOT NULL,
	"updated_at" timestamp(3) with time zone DEFAULT now() NOT NULL
);
--> statement-breakpoint
CREATE TABLE "payments" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"room_id" uuid NOT NULL,
	"from_member_id" uuid NOT NULL,
	"to_member_id" uuid NOT NULL,
	"amount" bigint NOT NULL,
	"expense_id" uuid,
	"proof_file_id" uuid NOT NULL,
	"note" text,
	"status" "payment_status" DEFAULT 'PENDING'::"payment_status" NOT NULL,
	"reject_reason" "payment_reject_reason",
	"reject_note" text,
	"resend_of_payment_id" uuid UNIQUE,
	"created_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	"resolved_at" timestamp(3) with time zone,
	CONSTRAINT "payments_room_id_id_key" UNIQUE("room_id","id"),
	CONSTRAINT "payments_members_differ" CHECK ("from_member_id" <> "to_member_id"),
	CONSTRAINT "payments_amount_positive" CHECK ("amount" > 0),
	CONSTRAINT "payments_resolution" CHECK (("status" = 'PENDING') = ("resolved_at" is null)),
	CONSTRAINT "payments_reject_reason" CHECK (("status" = 'REJECTED') = ("reject_reason" is not null)),
	CONSTRAINT "payments_reject_note" CHECK ("reject_reason" is distinct from 'OTHER' or btrim(coalesce("reject_note", '')) <> '')
);
--> statement-breakpoint
CREATE TABLE "recurring_charge_shares" (
	"charge_id" uuid,
	"member_id" uuid,
	"room_id" uuid NOT NULL,
	"weight" numeric(15,2),
	CONSTRAINT "recurring_charge_shares_pkey" PRIMARY KEY("charge_id","member_id"),
	CONSTRAINT "recurring_charge_shares_weight" CHECK ("weight" is null or "weight" > 0)
);
--> statement-breakpoint
CREATE TABLE "recurring_charges" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"room_id" uuid NOT NULL,
	"payer_member_id" uuid NOT NULL,
	"created_by_member_id" uuid NOT NULL,
	"name" text NOT NULL,
	"amount" bigint NOT NULL,
	"category" "expense_category" DEFAULT 'RENT'::"expense_category" NOT NULL,
	"cycle" "charge_cycle" DEFAULT 'MONTHLY'::"charge_cycle" NOT NULL,
	"due_day" integer NOT NULL,
	"remind_days_before" integer DEFAULT 3 NOT NULL,
	"split_mode" "split_mode" DEFAULT 'EQUAL'::"split_mode" NOT NULL,
	"all_members" boolean DEFAULT true NOT NULL,
	"starts_on" date NOT NULL,
	"ends_on" date,
	"status" "charge_status" DEFAULT 'ACTIVE'::"charge_status" NOT NULL,
	"created_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	"updated_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	CONSTRAINT "recurring_charges_room_id_id_key" UNIQUE("room_id","id"),
	CONSTRAINT "recurring_charges_name_nonblank" CHECK (btrim(coalesce("name", '')) <> ''),
	CONSTRAINT "recurring_charges_amount_positive" CHECK ("amount" > 0),
	CONSTRAINT "recurring_charges_remind_days" CHECK ("remind_days_before" between 0 and 14),
	CONSTRAINT "recurring_charges_due_day" CHECK (("cycle" = 'MONTHLY' and "due_day" between 1 and 31)
        or ("cycle" = 'WEEKLY' and "due_day" between 1 and 7)),
	CONSTRAINT "recurring_charges_end" CHECK ("ends_on" is null or "ends_on" >= "starts_on"),
	CONSTRAINT "recurring_charges_all_members_mode" CHECK (not "all_members" or "split_mode" in ('EQUAL', 'DAYS'))
);
--> statement-breakpoint
CREATE TABLE "room_funds" (
	"room_id" uuid PRIMARY KEY,
	"balance" bigint DEFAULT 0 NOT NULL,
	"monthly_contribution" bigint DEFAULT 0 NOT NULL,
	"updated_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	CONSTRAINT "room_funds_balance" CHECK ("balance" >= 0),
	CONSTRAINT "room_funds_contribution" CHECK ("monthly_contribution" >= 0)
);
--> statement-breakpoint
CREATE TABLE "settlements" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"room_id" uuid NOT NULL,
	"kind" "settlement_kind" NOT NULL,
	"period_start" date,
	"period_end" date,
	"leave_request_id" uuid UNIQUE,
	"balances" jsonb NOT NULL,
	"transfers" jsonb NOT NULL,
	"created_by_member_id" uuid,
	"created_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	CONSTRAINT "settlements_kind_fields" CHECK (("kind" = 'PERIOD' and "period_start" is not null and "period_end" >= "period_start" and "leave_request_id" is null)
        or ("kind" = 'LEAVE' and "leave_request_id" is not null)),
	CONSTRAINT "settlements_json_arrays" CHECK (jsonb_typeof("balances") = 'array' and jsonb_typeof("transfers") = 'array')
);
--> statement-breakpoint
CREATE TABLE "chat_read_states" (
	"member_id" uuid PRIMARY KEY,
	"room_id" uuid NOT NULL,
	"last_read_message_id" uuid NOT NULL,
	"updated_at" timestamp(3) with time zone DEFAULT now() NOT NULL
);
--> statement-breakpoint
CREATE TABLE "event_participants" (
	"event_id" uuid,
	"member_id" uuid,
	"room_id" uuid NOT NULL,
	"reminded_at" timestamp(3) with time zone,
	CONSTRAINT "event_participants_pkey" PRIMARY KEY("event_id","member_id")
);
--> statement-breakpoint
CREATE TABLE "events" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"room_id" uuid NOT NULL,
	"creator_member_id" uuid NOT NULL,
	"title" text NOT NULL,
	"description" text,
	"location" text,
	"starts_at" timestamp(3) with time zone NOT NULL,
	"ends_at" timestamp(3) with time zone,
	"remind_before_min" integer,
	"created_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	"updated_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	CONSTRAINT "events_room_id_id_key" UNIQUE("room_id","id"),
	CONSTRAINT "events_title_nonblank" CHECK (btrim(coalesce("title", '')) <> ''),
	CONSTRAINT "events_end_after_start" CHECK ("ends_at" is null or "ends_at" > "starts_at"),
	CONSTRAINT "events_reminder_positive" CHECK ("remind_before_min" is null or "remind_before_min" > 0)
);
--> statement-breakpoint
CREATE TABLE "issue_photos" (
	"issue_id" uuid,
	"position" integer,
	"room_id" uuid NOT NULL,
	"file_id" uuid NOT NULL,
	CONSTRAINT "issue_photos_pkey" PRIMARY KEY("issue_id","position"),
	CONSTRAINT "issue_photos_file_key" UNIQUE("issue_id","file_id"),
	CONSTRAINT "issue_photos_position" CHECK ("position" > 0)
);
--> statement-breakpoint
CREATE TABLE "issue_update_photos" (
	"update_id" uuid,
	"position" integer,
	"room_id" uuid NOT NULL,
	"file_id" uuid NOT NULL,
	CONSTRAINT "issue_update_photos_pkey" PRIMARY KEY("update_id","position"),
	CONSTRAINT "issue_update_photos_file_key" UNIQUE("update_id","file_id"),
	CONSTRAINT "issue_update_photos_position" CHECK ("position" > 0)
);
--> statement-breakpoint
CREATE TABLE "issue_updates" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"room_id" uuid NOT NULL,
	"issue_id" uuid NOT NULL,
	"author_member_id" uuid NOT NULL,
	"body" text,
	"status_after" "issue_status",
	"created_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	CONSTRAINT "issue_updates_room_id_id_key" UNIQUE("room_id","id"),
	CONSTRAINT "issue_updates_body_nonblank" CHECK ("body" is null or btrim(coalesce("body", '')) <> '')
);
--> statement-breakpoint
CREATE TABLE "issues" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"room_id" uuid NOT NULL,
	"reporter_member_id" uuid NOT NULL,
	"assignee_member_id" uuid,
	"title" text NOT NULL,
	"description" text NOT NULL,
	"location" text NOT NULL,
	"priority" "issue_priority" DEFAULT 'NORMAL'::"issue_priority" NOT NULL,
	"status" "issue_status" DEFAULT 'NEW'::"issue_status" NOT NULL,
	"scheduled_repair_at" timestamp(3) with time zone,
	"estimated_cost" bigint,
	"repair_expense_id" uuid UNIQUE,
	"created_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	"updated_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	CONSTRAINT "issues_room_id_id_key" UNIQUE("room_id","id"),
	CONSTRAINT "issues_title_nonblank" CHECK (btrim(coalesce("title", '')) <> ''),
	CONSTRAINT "issues_description_nonblank" CHECK (btrim(coalesce("description", '')) <> ''),
	CONSTRAINT "issues_location_nonblank" CHECK (btrim(coalesce("location", '')) <> ''),
	CONSTRAINT "issues_estimated_cost" CHECK ("estimated_cost" is null or "estimated_cost" >= 0)
);
--> statement-breakpoint
CREATE TABLE "message_attachments" (
	"message_id" uuid,
	"position" integer,
	"room_id" uuid NOT NULL,
	"file_id" uuid NOT NULL,
	CONSTRAINT "message_attachments_pkey" PRIMARY KEY("message_id","position"),
	CONSTRAINT "message_attachments_file_key" UNIQUE("message_id","file_id"),
	CONSTRAINT "message_attachments_position" CHECK ("position" > 0)
);
--> statement-breakpoint
CREATE TABLE "message_reactions" (
	"message_id" uuid,
	"member_id" uuid,
	"room_id" uuid NOT NULL,
	"emoji" text NOT NULL,
	"created_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	CONSTRAINT "message_reactions_pkey" PRIMARY KEY("message_id","member_id"),
	CONSTRAINT "message_reactions_emoji_nonblank" CHECK (btrim(coalesce("emoji", '')) <> '')
);
--> statement-breakpoint
CREATE TABLE "messages" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"room_id" uuid NOT NULL,
	"sender_member_id" uuid,
	"type" "message_type" NOT NULL,
	"content" text,
	"reply_to_message_id" uuid,
	"expense_id" uuid,
	"poll_id" uuid,
	"pinned_by_member_id" uuid,
	"pinned_at" timestamp(3) with time zone,
	"created_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	"deleted_at" timestamp(3) with time zone,
	CONSTRAINT "messages_room_id_id_key" UNIQUE("room_id","id"),
	CONSTRAINT "messages_sender" CHECK ("type" = 'SYSTEM' or "sender_member_id" is not null),
	CONSTRAINT "messages_expense_card" CHECK (("type" = 'EXPENSE_CARD') = ("expense_id" is not null)),
	CONSTRAINT "messages_poll_card" CHECK (("type" = 'POLL_CARD') = ("poll_id" is not null)),
	CONSTRAINT "messages_text_body" CHECK (not "type" in ('TEXT', 'SYSTEM') or btrim(coalesce("content", '')) <> ''),
	CONSTRAINT "messages_reply_not_self" CHECK ("reply_to_message_id" is null or "reply_to_message_id" <> "id"),
	CONSTRAINT "messages_pin_pair" CHECK (("pinned_at" is null) = ("pinned_by_member_id" is null))
);
--> statement-breakpoint
CREATE TABLE "poll_options" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"room_id" uuid NOT NULL,
	"poll_id" uuid NOT NULL,
	"label" text NOT NULL,
	"position" integer NOT NULL,
	CONSTRAINT "poll_options_position_key" UNIQUE("poll_id","position"),
	CONSTRAINT "poll_options_room_poll_id_key" UNIQUE("room_id","poll_id","id"),
	CONSTRAINT "poll_options_position_positive" CHECK ("position" > 0),
	CONSTRAINT "poll_options_label_nonblank" CHECK (btrim(coalesce("label", '')) <> '')
);
--> statement-breakpoint
CREATE TABLE "polls" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"room_id" uuid NOT NULL,
	"creator_member_id" uuid NOT NULL,
	"question" text NOT NULL,
	"multiple" boolean DEFAULT false NOT NULL,
	"deadline" timestamp(3) with time zone NOT NULL,
	"status" "poll_status" DEFAULT 'OPEN'::"poll_status" NOT NULL,
	"created_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	"closed_at" timestamp(3) with time zone,
	CONSTRAINT "polls_room_id_id_key" UNIQUE("room_id","id"),
	CONSTRAINT "polls_room_id_id_multiple_key" UNIQUE("room_id","id","multiple"),
	CONSTRAINT "polls_question_nonblank" CHECK (btrim(coalesce("question", '')) <> ''),
	CONSTRAINT "polls_deadline" CHECK ("deadline" > "created_at"),
	CONSTRAINT "polls_closed_at" CHECK (("status" = 'CLOSED') = ("closed_at" is not null))
);
--> statement-breakpoint
CREATE TABLE "receipt_scans" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"room_id" uuid NOT NULL,
	"message_id" uuid NOT NULL UNIQUE,
	"file_id" uuid NOT NULL,
	"raw_text" text NOT NULL,
	"total" bigint NOT NULL,
	"receipt_date" date,
	"receipt_time" time,
	"store" text,
	"category_guess" text,
	"field_confidence" jsonb DEFAULT '{}' NOT NULL,
	"duplicate_expense_id" uuid,
	"expense_id" uuid UNIQUE,
	"status" "receipt_status" DEFAULT 'DRAFT'::"receipt_status" NOT NULL,
	"created_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	"resolved_at" timestamp(3) with time zone,
	CONSTRAINT "receipt_scans_total_positive" CHECK ("total" > 0),
	CONSTRAINT "receipt_scans_time_needs_date" CHECK ("receipt_time" is null or "receipt_date" is not null),
	CONSTRAINT "receipt_scans_confirmed_expense" CHECK (("status" = 'CONFIRMED') = ("expense_id" is not null)),
	CONSTRAINT "receipt_scans_resolution" CHECK (("status" = 'DRAFT') = ("resolved_at" is null)
        and ("resolved_at" is null or "resolved_at" >= "created_at")),
	CONSTRAINT "receipt_scans_confidence_object" CHECK (jsonb_typeof("field_confidence") = 'object')
);
--> statement-breakpoint
CREATE TABLE "votes" (
	"option_id" uuid,
	"member_id" uuid,
	"room_id" uuid NOT NULL,
	"poll_id" uuid NOT NULL,
	"multiple" boolean NOT NULL,
	"created_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	CONSTRAINT "votes_pkey" PRIMARY KEY("option_id","member_id")
);
--> statement-breakpoint
CREATE TABLE "announcement_reads" (
	"announcement_id" uuid,
	"member_id" uuid,
	"room_id" uuid NOT NULL,
	"read_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	CONSTRAINT "announcement_reads_pkey" PRIMARY KEY("announcement_id","member_id")
);
--> statement-breakpoint
CREATE TABLE "announcements" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"room_id" uuid NOT NULL,
	"author_member_id" uuid NOT NULL,
	"title" text,
	"body" text NOT NULL,
	"image_file_id" uuid,
	"created_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	"updated_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	"pinned_at" timestamp(3) with time zone,
	"deleted_at" timestamp(3) with time zone,
	CONSTRAINT "announcements_room_id_id_key" UNIQUE("room_id","id"),
	CONSTRAINT "announcements_body_nonblank" CHECK (btrim(coalesce("body", '')) <> ''),
	CONSTRAINT "announcements_title_nonblank" CHECK ("title" is null or btrim(coalesce("title", '')) <> '')
);
--> statement-breakpoint
CREATE TABLE "meter_readings" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"room_id" uuid NOT NULL,
	"kind" "utility_kind" NOT NULL,
	"tariff_id" uuid NOT NULL,
	"period_start" date NOT NULL,
	"start_index" numeric(15,3) NOT NULL,
	"end_index" numeric(15,3) NOT NULL,
	"photo_file_id" uuid NOT NULL,
	"recorded_by_member_id" uuid NOT NULL,
	"recorded_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	"photo_taken_at" timestamp(3) with time zone,
	"amount" bigint NOT NULL,
	"expense_id" uuid UNIQUE,
	CONSTRAINT "meter_readings_period_key" UNIQUE("room_id","kind","period_start"),
	CONSTRAINT "meter_readings_period_month" CHECK (extract(day from "period_start") = 1),
	CONSTRAINT "meter_readings_start_index" CHECK ("start_index" >= 0),
	CONSTRAINT "meter_readings_end_index" CHECK ("end_index" >= "start_index"),
	CONSTRAINT "meter_readings_amount" CHECK ("amount" >= 0 and ("end_index" > "start_index" or "amount" = 0))
);
--> statement-breakpoint
CREATE TABLE "utility_tariff_tiers" (
	"tariff_id" uuid,
	"tier_number" integer,
	"lower_usage" numeric(15,3) NOT NULL,
	"upper_usage" numeric(15,3),
	"unit_price" bigint NOT NULL,
	CONSTRAINT "utility_tariff_tiers_pkey" PRIMARY KEY("tariff_id","tier_number"),
	CONSTRAINT "utility_tariff_tiers_number" CHECK ("tier_number" >= 1),
	CONSTRAINT "utility_tariff_tiers_lower" CHECK ("lower_usage" >= 0),
	CONSTRAINT "utility_tariff_tiers_upper" CHECK ("upper_usage" is null or "upper_usage" > "lower_usage"),
	CONSTRAINT "utility_tariff_tiers_price" CHECK ("unit_price" >= 0)
);
--> statement-breakpoint
CREATE TABLE "utility_tariffs" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"room_id" uuid NOT NULL,
	"kind" "utility_kind" NOT NULL,
	"pricing_mode" "pricing_mode" NOT NULL,
	"effective_from" date NOT NULL,
	"flat_unit_price" bigint,
	CONSTRAINT "utility_tariffs_version_key" UNIQUE("room_id","kind","effective_from"),
	CONSTRAINT "utility_tariffs_room_kind_id_key" UNIQUE("room_id","kind","id"),
	CONSTRAINT "utility_tariffs_flat_price" CHECK (("pricing_mode" = 'FLAT' and "flat_unit_price" is not null and "flat_unit_price" >= 0)
        or ("pricing_mode" = 'TIERED' and "flat_unit_price" is null))
);
--> statement-breakpoint
CREATE TABLE "chore_rotation_members" (
	"rotation_id" uuid,
	"member_id" uuid,
	"room_id" uuid NOT NULL,
	"position" integer NOT NULL,
	CONSTRAINT "chore_rotation_members_pkey" PRIMARY KEY("rotation_id","member_id"),
	CONSTRAINT "chore_rotation_members_position" CHECK ("position" > 0)
);
--> statement-breakpoint
CREATE TABLE "chore_rotations" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"room_id" uuid NOT NULL,
	"created_by_member_id" uuid NOT NULL,
	"title" text NOT NULL,
	"description" text,
	"priority" "chore_priority" DEFAULT 'NORMAL'::"chore_priority" NOT NULL,
	"cadence" "chore_cadence" DEFAULT 'WEEKLY'::"chore_cadence" NOT NULL,
	"due_weekday" integer NOT NULL,
	"due_time" time NOT NULL,
	"enabled" boolean DEFAULT true NOT NULL,
	CONSTRAINT "chore_rotations_room_id_id_key" UNIQUE("room_id","id"),
	CONSTRAINT "chore_rotations_title_nonblank" CHECK (btrim(coalesce("title", '')) <> ''),
	CONSTRAINT "chore_rotations_weekday" CHECK ("due_weekday" between 1 and 7)
);
--> statement-breakpoint
CREATE TABLE "chore_submissions" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"room_id" uuid NOT NULL,
	"chore_id" uuid NOT NULL,
	"submitted_by_member_id" uuid NOT NULL,
	"photo_file_id" uuid NOT NULL,
	"reviewer_member_id" uuid,
	"status" "request_status" DEFAULT 'PENDING'::"request_status" NOT NULL,
	"note" text,
	"review_note" text,
	"submitted_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	"expires_at" timestamp(3) with time zone,
	"resolved_at" timestamp(3) with time zone,
	CONSTRAINT "chore_submissions_resolution" CHECK (("status" = 'PENDING') = ("resolved_at" is null)),
	CONSTRAINT "chore_submissions_reviewer" CHECK (not "status" in ('APPROVED', 'REJECTED') or "reviewer_member_id" is not null),
	CONSTRAINT "chore_submissions_redo_note" CHECK ("status" <> 'REJECTED' or btrim(coalesce("review_note", '')) <> ''),
	CONSTRAINT "chore_submissions_expiry" CHECK (("expires_at" is null or "expires_at" > "submitted_at")
        and ("status" <> 'EXPIRED' or ("expires_at" is not null and "resolved_at" >= "expires_at")))
);
--> statement-breakpoint
CREATE TABLE "chore_swap_requests" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"room_id" uuid NOT NULL,
	"requester_member_id" uuid NOT NULL,
	"recipient_member_id" uuid NOT NULL,
	"offered_chore_id" uuid NOT NULL,
	"requested_chore_id" uuid NOT NULL,
	"message" text,
	"status" "request_status" DEFAULT 'PENDING'::"request_status" NOT NULL,
	"requested_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	"expires_at" timestamp(3) with time zone NOT NULL,
	"resolved_at" timestamp(3) with time zone,
	CONSTRAINT "chore_swaps_members_differ" CHECK ("requester_member_id" <> "recipient_member_id"),
	CONSTRAINT "chore_swaps_chores_differ" CHECK ("offered_chore_id" <> "requested_chore_id"),
	CONSTRAINT "chore_swaps_expiry" CHECK ("expires_at" > "requested_at"),
	CONSTRAINT "chore_swaps_resolution" CHECK (("status" = 'PENDING') = ("resolved_at" is null))
);
--> statement-breakpoint
CREATE TABLE "chores" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"room_id" uuid NOT NULL,
	"rotation_id" uuid,
	"period_start" date,
	"assigned_by_member_id" uuid NOT NULL,
	"assignee_member_id" uuid,
	"title" text NOT NULL,
	"description" text,
	"priority" "chore_priority" DEFAULT 'NORMAL'::"chore_priority" NOT NULL,
	"due_at" timestamp(3) with time zone NOT NULL,
	"status" "chore_status" DEFAULT 'TODO'::"chore_status" NOT NULL,
	"created_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	"deleted_at" timestamp(3) with time zone,
	CONSTRAINT "chores_room_id_id_key" UNIQUE("room_id","id"),
	CONSTRAINT "chores_rotation_period_key" UNIQUE("rotation_id","period_start"),
	CONSTRAINT "chores_title_nonblank" CHECK (btrim(coalesce("title", '')) <> ''),
	CONSTRAINT "chores_generated" CHECK (("rotation_id" is null) = ("period_start" is null)),
	CONSTRAINT "chores_period_monday" CHECK ("period_start" is null or extract(isodow from "period_start") = 1)
);
--> statement-breakpoint
CREATE TABLE "shopping_items" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"room_id" uuid NOT NULL,
	"name" text NOT NULL,
	"origin" "shopping_origin" DEFAULT 'MANUAL'::"shopping_origin" NOT NULL,
	"added_by_member_id" uuid,
	"created_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	"claimed_by_member_id" uuid,
	"bought_by_member_id" uuid,
	"bought_at" timestamp(3) with time zone,
	"status" "shopping_status" DEFAULT 'NEEDED'::"shopping_status" NOT NULL,
	"price" bigint,
	"expense_id" uuid UNIQUE,
	"inventory_item_id" uuid,
	CONSTRAINT "shopping_items_room_id_id_key" UNIQUE("room_id","id"),
	CONSTRAINT "shopping_items_room_item_id_key" UNIQUE("room_id","inventory_item_id","id"),
	CONSTRAINT "shopping_items_name_nonblank" CHECK (btrim(coalesce("name", '')) <> ''),
	CONSTRAINT "shopping_items_origin" CHECK (("origin" = 'MANUAL' and "added_by_member_id" is not null)
        or ("origin" = 'LOW_STOCK' and "inventory_item_id" is not null and "added_by_member_id" is null)),
	CONSTRAINT "shopping_items_claim" CHECK (("status" <> 'NEEDED' or "claimed_by_member_id" is null)
        and ("status" <> 'CLAIMED' or "claimed_by_member_id" is not null)),
	CONSTRAINT "shopping_items_purchase" CHECK (("status" = 'BOUGHT' and "bought_by_member_id" is not null and "bought_at" is not null and "price" is not null and "price" >= 0)
        or ("status" <> 'BOUGHT' and "bought_by_member_id" is null and "bought_at" is null and "price" is null and "expense_id" is null))
);
--> statement-breakpoint
CREATE TABLE "stock_movements" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"room_id" uuid NOT NULL,
	"item_id" uuid NOT NULL,
	"member_id" uuid NOT NULL,
	"shopping_item_id" uuid UNIQUE,
	"delta" numeric(15,3) NOT NULL,
	"note" text,
	"created_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	CONSTRAINT "stock_movements_delta_nonzero" CHECK ("delta" <> 0),
	CONSTRAINT "stock_movements_purchase_positive" CHECK ("shopping_item_id" is null or "delta" > 0)
);
--> statement-breakpoint
CREATE TABLE "asset_loans" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"room_id" uuid NOT NULL,
	"asset_id" uuid NOT NULL,
	"borrower_member_id" uuid NOT NULL,
	"decided_by_member_id" uuid,
	"status" "asset_loan_status" DEFAULT 'PENDING'::"asset_loan_status" NOT NULL,
	"requested_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	"due_on" date NOT NULL,
	"decided_at" timestamp(3) with time zone,
	"return_requested_at" timestamp(3) with time zone,
	"return_confirmed_by_member_id" uuid,
	"returned_at" timestamp(3) with time zone,
	CONSTRAINT "asset_loans_decision" CHECK (("status" = 'PENDING') = ("decided_at" is null)
        and ("decided_at" is null) = ("decided_by_member_id" is null)),
	CONSTRAINT "asset_loans_return_request" CHECK (("status" in ('RETURN_PENDING', 'RETURNED')) = ("return_requested_at" is not null)),
	CONSTRAINT "asset_loans_return_confirmation" CHECK (("status" = 'RETURNED') = ("returned_at" is not null)
        and ("returned_at" is null) = ("return_confirmed_by_member_id" is null)),
	CONSTRAINT "asset_loans_chronology" CHECK (("decided_at" is null or "decided_at" >= "requested_at")
        and ("return_requested_at" is null or "return_requested_at" >= "decided_at")
        and ("returned_at" is null or "returned_at" >= "return_requested_at"))
);
--> statement-breakpoint
CREATE TABLE "assets" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"room_id" uuid NOT NULL,
	"name" text NOT NULL,
	"owner_member_id" uuid,
	"photo_file_id" uuid,
	"location" text,
	"condition" "asset_condition" DEFAULT 'GOOD'::"asset_condition" NOT NULL,
	"created_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	"archived_at" timestamp(3) with time zone,
	CONSTRAINT "assets_room_id_id_key" UNIQUE("room_id","id"),
	CONSTRAINT "assets_name_nonblank" CHECK (btrim(coalesce("name", '')) <> '')
);
--> statement-breakpoint
CREATE TABLE "inventory_items" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"room_id" uuid NOT NULL,
	"name" text NOT NULL,
	"unit" text NOT NULL,
	"quantity" numeric(15,3) DEFAULT '0' NOT NULL,
	"min_quantity" numeric(15,3) DEFAULT '0' NOT NULL,
	"capacity" numeric(15,3),
	"created_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	"archived_at" timestamp(3) with time zone,
	CONSTRAINT "inventory_items_room_id_id_key" UNIQUE("room_id","id"),
	CONSTRAINT "inventory_items_name_nonblank" CHECK (btrim(coalesce("name", '')) <> ''),
	CONSTRAINT "inventory_items_unit_nonblank" CHECK (btrim(coalesce("unit", '')) <> ''),
	CONSTRAINT "inventory_items_quantities" CHECK ("quantity" >= 0 and "min_quantity" >= 0),
	CONSTRAINT "inventory_items_capacity" CHECK ("capacity" is null or "capacity" > 0)
);
--> statement-breakpoint
CREATE TABLE "audit_logs" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"room_id" uuid,
	"actor_user_id" uuid,
	"action" text NOT NULL,
	"entity_type" text NOT NULL,
	"entity_id" uuid NOT NULL,
	"data" jsonb,
	"created_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	CONSTRAINT "audit_logs_action_key" CHECK ("action" ~ '^[a-z][a-z_]*\.[a-z][a-z_]*$'),
	CONSTRAINT "audit_logs_entity_type_nonblank" CHECK (btrim(coalesce("entity_type", '')) <> '')
);
--> statement-breakpoint
CREATE TABLE "content_reports" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"reporter_user_id" uuid NOT NULL,
	"room_id" uuid,
	"target_type" "report_target" NOT NULL,
	"target_id" uuid NOT NULL,
	"reason" "report_reason" NOT NULL,
	"detail" text,
	"status" "report_status" DEFAULT 'OPEN'::"report_status" NOT NULL,
	"action" "report_action",
	"resolved_by_user_id" uuid,
	"resolution_note" text,
	"created_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	"resolved_at" timestamp(3) with time zone,
	CONSTRAINT "content_reports_room" CHECK ("target_type" = 'USER' or "room_id" is not null),
	CONSTRAINT "content_reports_other_detail" CHECK ("reason" <> 'OTHER' or btrim(coalesce("detail", '')) <> ''),
	CONSTRAINT "content_reports_resolution" CHECK (("status" = 'OPEN') = ("resolved_at" is null)
        and ("resolved_at" is null) = ("resolved_by_user_id" is null)
        and ("resolved_at" is null) = ("action" is null)
        and ("status" <> 'DISMISSED' or "action" = 'NONE'))
);
--> statement-breakpoint
CREATE TABLE "notifications" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid(),
	"user_id" uuid NOT NULL,
	"room_id" uuid,
	"type" text NOT NULL,
	"payload" jsonb DEFAULT '{}' NOT NULL,
	"read_at" timestamp(3) with time zone,
	"created_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	CONSTRAINT "notifications_type_nonblank" CHECK (btrim(coalesce("type", '')) <> '')
);
--> statement-breakpoint
CREATE INDEX "account_action_tokens_user_idx" ON "account_action_tokens" ("user_id","purpose","created_at" DESC NULLS LAST);--> statement-breakpoint
CREATE INDEX "account_action_tokens_expires_idx" ON "account_action_tokens" ("expires_at");--> statement-breakpoint
CREATE INDEX "device_tokens_user_idx" ON "device_tokens" ("user_id");--> statement-breakpoint
CREATE UNIQUE INDEX "refresh_tokens_one_live_per_family" ON "refresh_tokens" ("user_id","family_id") WHERE "revoked_at" is null;--> statement-breakpoint
CREATE UNIQUE INDEX "refresh_tokens_one_root_per_family" ON "refresh_tokens" ("user_id","family_id") WHERE "replaced_token_id" is null;--> statement-breakpoint
CREATE INDEX "refresh_tokens_family_idx" ON "refresh_tokens" ("user_id","family_id","issued_at");--> statement-breakpoint
CREATE INDEX "refresh_tokens_expires_idx" ON "refresh_tokens" ("expires_at");--> statement-breakpoint
CREATE UNIQUE INDEX "invites_one_active_per_room" ON "invites" ("room_id") WHERE "status" = 'ACTIVE';--> statement-breakpoint
CREATE INDEX "invites_active_expiry_idx" ON "invites" ("expires_at") WHERE "status" = 'ACTIVE';--> statement-breakpoint
CREATE UNIQUE INDEX "join_requests_one_pending" ON "join_requests" ("room_id","user_id") WHERE "status" = 'PENDING';--> statement-breakpoint
CREATE INDEX "join_requests_room_idx" ON "join_requests" ("room_id","requested_at" DESC NULLS LAST);--> statement-breakpoint
CREATE INDEX "join_requests_user_idx" ON "join_requests" ("user_id","status","requested_at" DESC NULLS LAST);--> statement-breakpoint
CREATE INDEX "join_requests_invite_idx" ON "join_requests" ("room_id","invite_id");--> statement-breakpoint
CREATE INDEX "join_requests_pending_expiry_idx" ON "join_requests" ("expires_at") WHERE "status" = 'PENDING';--> statement-breakpoint
CREATE INDEX "permission_logs_member_idx" ON "permission_logs" ("room_id","member_id","created_at" DESC NULLS LAST);--> statement-breakpoint
CREATE UNIQUE INDEX "room_members_active_user" ON "room_members" ("room_id","user_id") WHERE "status" = 'ACTIVE';--> statement-breakpoint
CREATE UNIQUE INDEX "room_members_one_active_owner" ON "room_members" ("room_id") WHERE "role" = 'OWNER' and "status" = 'ACTIVE';--> statement-breakpoint
CREATE INDEX "room_members_user_idx" ON "room_members" ("user_id","joined_at" DESC NULLS LAST);--> statement-breakpoint
CREATE INDEX "files_room_sha256_idx" ON "files" ("room_id","sha256");--> statement-breakpoint
CREATE INDEX "files_uploader_idx" ON "files" ("uploader_user_id","created_at" DESC NULLS LAST);--> statement-breakpoint
CREATE INDEX "absences_review_idx" ON "absences" ("room_id","status","requested_at" DESC NULLS LAST);--> statement-breakpoint
CREATE UNIQUE INDEX "leave_requests_one_pending" ON "leave_requests" ("member_id") WHERE "status" = 'PENDING';--> statement-breakpoint
CREATE INDEX "leave_requests_room_idx" ON "leave_requests" ("room_id","status","requested_at" DESC NULLS LAST);--> statement-breakpoint
CREATE INDEX "ownership_transfers_room_idx" ON "ownership_transfers" ("room_id","created_at" DESC NULLS LAST);--> statement-breakpoint
CREATE INDEX "charge_periods_unposted_idx" ON "charge_periods" ("due_on") WHERE "expense_id" is null;--> statement-breakpoint
CREATE INDEX "expense_splits_member_idx" ON "expense_splits" ("room_id","member_id","expense_id");--> statement-breakpoint
CREATE UNIQUE INDEX "expenses_source_once" ON "expenses" ("source","source_id") WHERE "source" <> 'MANUAL';--> statement-breakpoint
CREATE INDEX "expenses_ledger_idx" ON "expenses" ("room_id","spent_on" DESC NULLS LAST,"created_at" DESC NULLS LAST,"id" DESC NULLS LAST) WHERE "deleted_at" is null;--> statement-breakpoint
CREATE INDEX "expenses_category_idx" ON "expenses" ("room_id","category","spent_on") WHERE "deleted_at" is null;--> statement-breakpoint
CREATE INDEX "expenses_payer_idx" ON "expenses" ("room_id","payer_member_id","spent_on" DESC NULLS LAST) WHERE "deleted_at" is null;--> statement-breakpoint
CREATE INDEX "fund_txns_history_idx" ON "fund_txns" ("room_id","created_at" DESC NULLS LAST,"id" DESC NULLS LAST);--> statement-breakpoint
CREATE INDEX "fund_txns_month_idx" ON "fund_txns" ("room_id","period_month","member_id");--> statement-breakpoint
CREATE INDEX "fund_txns_pending_idx" ON "fund_txns" ("room_id") WHERE "status" = 'PENDING';--> statement-breakpoint
CREATE INDEX "member_balances_room_idx" ON "member_balances" ("room_id");--> statement-breakpoint
CREATE INDEX "payments_inbox_idx" ON "payments" ("room_id","to_member_id","status","created_at" DESC NULLS LAST);--> statement-breakpoint
CREATE INDEX "payments_sent_idx" ON "payments" ("room_id","from_member_id","created_at" DESC NULLS LAST);--> statement-breakpoint
CREATE INDEX "payments_history_idx" ON "payments" ("room_id","created_at" DESC NULLS LAST,"id" DESC NULLS LAST);--> statement-breakpoint
CREATE INDEX "payments_expense_idx" ON "payments" ("expense_id","status");--> statement-breakpoint
CREATE INDEX "recurring_charges_active_idx" ON "recurring_charges" ("room_id") WHERE "status" = 'ACTIVE';--> statement-breakpoint
CREATE UNIQUE INDEX "settlements_one_per_period" ON "settlements" ("room_id","period_start") WHERE "kind" = 'PERIOD';--> statement-breakpoint
CREATE INDEX "settlements_room_idx" ON "settlements" ("room_id","created_at" DESC NULLS LAST);--> statement-breakpoint
CREATE INDEX "chat_read_states_message_idx" ON "chat_read_states" ("room_id","last_read_message_id");--> statement-breakpoint
CREATE INDEX "event_participants_member_idx" ON "event_participants" ("room_id","member_id","event_id");--> statement-breakpoint
CREATE INDEX "events_calendar_idx" ON "events" ("room_id","starts_at","id");--> statement-breakpoint
CREATE INDEX "events_reminder_idx" ON "events" ("starts_at") WHERE "remind_before_min" is not null;--> statement-breakpoint
CREATE INDEX "issue_photos_file_idx" ON "issue_photos" ("room_id","file_id");--> statement-breakpoint
CREATE INDEX "issue_update_photos_file_idx" ON "issue_update_photos" ("room_id","file_id");--> statement-breakpoint
CREATE INDEX "issue_updates_timeline_idx" ON "issue_updates" ("issue_id","created_at" DESC NULLS LAST,"id" DESC NULLS LAST);--> statement-breakpoint
CREATE INDEX "issues_list_idx" ON "issues" ("room_id","status","created_at" DESC NULLS LAST,"id" DESC NULLS LAST);--> statement-breakpoint
CREATE INDEX "issues_assignee_idx" ON "issues" ("room_id","assignee_member_id","status");--> statement-breakpoint
CREATE INDEX "message_attachments_file_idx" ON "message_attachments" ("room_id","file_id");--> statement-breakpoint
CREATE INDEX "message_reactions_member_idx" ON "message_reactions" ("room_id","member_id");--> statement-breakpoint
CREATE INDEX "messages_room_cursor_idx" ON "messages" ("room_id","created_at" DESC NULLS LAST,"id" DESC NULLS LAST);--> statement-breakpoint
CREATE INDEX "messages_pinned_idx" ON "messages" ("room_id","pinned_at" DESC NULLS LAST) WHERE "pinned_at" is not null and "deleted_at" is null;--> statement-breakpoint
CREATE INDEX "polls_feed_idx" ON "polls" ("room_id","created_at" DESC NULLS LAST,"id" DESC NULLS LAST);--> statement-breakpoint
CREATE INDEX "polls_open_deadline_idx" ON "polls" ("deadline") WHERE "status" = 'OPEN';--> statement-breakpoint
CREATE INDEX "receipt_scans_candidates_idx" ON "receipt_scans" ("room_id","total","receipt_date","created_at" DESC NULLS LAST);--> statement-breakpoint
CREATE INDEX "receipt_scans_file_idx" ON "receipt_scans" ("room_id","file_id");--> statement-breakpoint
CREATE UNIQUE INDEX "votes_single_choice" ON "votes" ("poll_id","member_id") WHERE not "multiple";--> statement-breakpoint
CREATE INDEX "votes_ballot_idx" ON "votes" ("poll_id","member_id");--> statement-breakpoint
CREATE INDEX "announcements_feed_idx" ON "announcements" ("room_id","pinned_at" DESC NULLS LAST,"created_at" DESC NULLS LAST) WHERE "deleted_at" is null;--> statement-breakpoint
CREATE INDEX "chore_rotations_enabled_idx" ON "chore_rotations" ("room_id","id") WHERE "enabled";--> statement-breakpoint
CREATE UNIQUE INDEX "chore_submissions_one_pending" ON "chore_submissions" ("chore_id") WHERE "status" = 'PENDING';--> statement-breakpoint
CREATE UNIQUE INDEX "chore_submissions_one_approved" ON "chore_submissions" ("chore_id") WHERE "status" = 'APPROVED';--> statement-breakpoint
CREATE INDEX "chore_submissions_history_idx" ON "chore_submissions" ("chore_id","submitted_at" DESC NULLS LAST);--> statement-breakpoint
CREATE INDEX "chore_submissions_report_idx" ON "chore_submissions" ("room_id","submitted_by_member_id","submitted_at" DESC NULLS LAST);--> statement-breakpoint
CREATE UNIQUE INDEX "chore_swaps_one_pending_pair" ON "chore_swap_requests" (least("offered_chore_id", "requested_chore_id"),greatest("offered_chore_id", "requested_chore_id")) WHERE "status" = 'PENDING';--> statement-breakpoint
CREATE INDEX "chore_swaps_inbox_idx" ON "chore_swap_requests" ("room_id","recipient_member_id","requested_at" DESC NULLS LAST) WHERE "status" = 'PENDING';--> statement-breakpoint
CREATE INDEX "chore_swaps_offered_idx" ON "chore_swap_requests" ("offered_chore_id");--> statement-breakpoint
CREATE INDEX "chore_swaps_requested_idx" ON "chore_swap_requests" ("requested_chore_id");--> statement-breakpoint
CREATE INDEX "chore_swaps_expiry_idx" ON "chore_swap_requests" ("expires_at") WHERE "status" = 'PENDING';--> statement-breakpoint
CREATE INDEX "chores_my_chores_idx" ON "chores" ("room_id","assignee_member_id","status","due_at") WHERE "deleted_at" is null;--> statement-breakpoint
CREATE INDEX "chores_todo_deadline_idx" ON "chores" ("due_at") WHERE "status" = 'TODO' and "deleted_at" is null;--> statement-breakpoint
CREATE UNIQUE INDEX "shopping_items_one_open_per_item" ON "shopping_items" ("room_id","inventory_item_id") WHERE "inventory_item_id" is not null and "status" in ('NEEDED', 'CLAIMED');--> statement-breakpoint
CREATE INDEX "shopping_items_list_idx" ON "shopping_items" ("room_id","status","created_at" DESC NULLS LAST);--> statement-breakpoint
CREATE INDEX "stock_movements_history_idx" ON "stock_movements" ("item_id","created_at" DESC NULLS LAST,"id" DESC NULLS LAST);--> statement-breakpoint
CREATE UNIQUE INDEX "asset_loans_one_pending_request" ON "asset_loans" ("asset_id","borrower_member_id") WHERE "status" = 'PENDING';--> statement-breakpoint
CREATE UNIQUE INDEX "asset_loans_one_active_loan" ON "asset_loans" ("asset_id") WHERE "status" in ('BORROWED', 'RETURN_PENDING');--> statement-breakpoint
CREATE INDEX "asset_loans_requests_idx" ON "asset_loans" ("room_id","status","requested_at" DESC NULLS LAST);--> statement-breakpoint
CREATE INDEX "asset_loans_borrower_idx" ON "asset_loans" ("room_id","borrower_member_id","status","due_on");--> statement-breakpoint
CREATE INDEX "assets_owner_filter_idx" ON "assets" ("room_id","owner_member_id","condition","id") WHERE "archived_at" is null;--> statement-breakpoint
CREATE INDEX "assets_condition_filter_idx" ON "assets" ("room_id","condition","id") WHERE "archived_at" is null;--> statement-breakpoint
CREATE INDEX "inventory_items_active_idx" ON "inventory_items" ("room_id","name","id") WHERE "archived_at" is null;--> statement-breakpoint
CREATE INDEX "audit_logs_room_idx" ON "audit_logs" ("room_id","created_at" DESC NULLS LAST);--> statement-breakpoint
CREATE INDEX "audit_logs_entity_idx" ON "audit_logs" ("entity_type","entity_id","created_at" DESC NULLS LAST);--> statement-breakpoint
CREATE INDEX "audit_logs_actor_idx" ON "audit_logs" ("actor_user_id","created_at" DESC NULLS LAST);--> statement-breakpoint
CREATE UNIQUE INDEX "content_reports_one_open" ON "content_reports" ("reporter_user_id","target_type","target_id") WHERE "status" = 'OPEN';--> statement-breakpoint
CREATE INDEX "content_reports_queue_idx" ON "content_reports" ("status","created_at" DESC NULLS LAST,"id" DESC NULLS LAST);--> statement-breakpoint
CREATE INDEX "content_reports_target_idx" ON "content_reports" ("target_type","target_id");--> statement-breakpoint
CREATE INDEX "notifications_inbox_idx" ON "notifications" ("user_id","created_at" DESC NULLS LAST);--> statement-breakpoint
CREATE INDEX "notifications_unread_idx" ON "notifications" ("user_id") WHERE "read_at" is null;--> statement-breakpoint
ALTER TABLE "account_action_tokens" ADD CONSTRAINT "account_action_tokens_user_id_users_id_fkey" FOREIGN KEY ("user_id") REFERENCES "users"("id") ON DELETE CASCADE;--> statement-breakpoint
ALTER TABLE "device_tokens" ADD CONSTRAINT "device_tokens_user_id_users_id_fkey" FOREIGN KEY ("user_id") REFERENCES "users"("id") ON DELETE CASCADE;--> statement-breakpoint
ALTER TABLE "refresh_tokens" ADD CONSTRAINT "refresh_tokens_user_id_users_id_fkey" FOREIGN KEY ("user_id") REFERENCES "users"("id") ON DELETE CASCADE;--> statement-breakpoint
ALTER TABLE "invites" ADD CONSTRAINT "invites_room_id_rooms_id_fkey" FOREIGN KEY ("room_id") REFERENCES "rooms"("id");--> statement-breakpoint
ALTER TABLE "invites" ADD CONSTRAINT "invites_creator_fk" FOREIGN KEY ("room_id","created_by_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "join_requests" ADD CONSTRAINT "join_requests_room_id_rooms_id_fkey" FOREIGN KEY ("room_id") REFERENCES "rooms"("id");--> statement-breakpoint
ALTER TABLE "join_requests" ADD CONSTRAINT "join_requests_user_id_users_id_fkey" FOREIGN KEY ("user_id") REFERENCES "users"("id");--> statement-breakpoint
ALTER TABLE "join_requests" ADD CONSTRAINT "join_requests_invite_fk" FOREIGN KEY ("room_id","invite_id") REFERENCES "invites"("room_id","id");--> statement-breakpoint
ALTER TABLE "join_requests" ADD CONSTRAINT "join_requests_reviewer_fk" FOREIGN KEY ("room_id","reviewed_by_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "permission_logs" ADD CONSTRAINT "permission_logs_room_id_rooms_id_fkey" FOREIGN KEY ("room_id") REFERENCES "rooms"("id");--> statement-breakpoint
ALTER TABLE "permission_logs" ADD CONSTRAINT "permission_logs_member_fk" FOREIGN KEY ("room_id","member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "permission_logs" ADD CONSTRAINT "permission_logs_actor_fk" FOREIGN KEY ("room_id","changed_by_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "room_members" ADD CONSTRAINT "room_members_room_id_rooms_id_fkey" FOREIGN KEY ("room_id") REFERENCES "rooms"("id");--> statement-breakpoint
ALTER TABLE "room_members" ADD CONSTRAINT "room_members_user_id_users_id_fkey" FOREIGN KEY ("user_id") REFERENCES "users"("id");--> statement-breakpoint
ALTER TABLE "files" ADD CONSTRAINT "files_room_id_rooms_id_fkey" FOREIGN KEY ("room_id") REFERENCES "rooms"("id");--> statement-breakpoint
ALTER TABLE "files" ADD CONSTRAINT "files_uploader_user_id_users_id_fkey" FOREIGN KEY ("uploader_user_id") REFERENCES "users"("id");--> statement-breakpoint
ALTER TABLE "absences" ADD CONSTRAINT "absences_room_id_rooms_id_fkey" FOREIGN KEY ("room_id") REFERENCES "rooms"("id");--> statement-breakpoint
ALTER TABLE "absences" ADD CONSTRAINT "absences_member_fk" FOREIGN KEY ("room_id","member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "absences" ADD CONSTRAINT "absences_reviewer_fk" FOREIGN KEY ("room_id","reviewed_by_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "leave_requests" ADD CONSTRAINT "leave_requests_room_id_rooms_id_fkey" FOREIGN KEY ("room_id") REFERENCES "rooms"("id");--> statement-breakpoint
ALTER TABLE "leave_requests" ADD CONSTRAINT "leave_requests_member_fk" FOREIGN KEY ("room_id","member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "leave_requests" ADD CONSTRAINT "leave_requests_successor_fk" FOREIGN KEY ("room_id","successor_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "leave_requests" ADD CONSTRAINT "leave_requests_reviewer_fk" FOREIGN KEY ("room_id","reviewed_by_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "ownership_transfers" ADD CONSTRAINT "ownership_transfers_room_id_rooms_id_fkey" FOREIGN KEY ("room_id") REFERENCES "rooms"("id");--> statement-breakpoint
ALTER TABLE "ownership_transfers" ADD CONSTRAINT "ownership_transfers_from_fk" FOREIGN KEY ("room_id","from_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "ownership_transfers" ADD CONSTRAINT "ownership_transfers_to_fk" FOREIGN KEY ("room_id","to_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "ownership_transfers" ADD CONSTRAINT "ownership_transfers_initiator_fk" FOREIGN KEY ("room_id","initiated_by_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "ownership_transfers" ADD CONSTRAINT "ownership_transfers_leave_fk" FOREIGN KEY ("room_id","leave_request_id") REFERENCES "leave_requests"("room_id","id");--> statement-breakpoint
ALTER TABLE "charge_periods" ADD CONSTRAINT "charge_periods_charge_fk" FOREIGN KEY ("room_id","charge_id") REFERENCES "recurring_charges"("room_id","id");--> statement-breakpoint
ALTER TABLE "expense_splits" ADD CONSTRAINT "expense_splits_expense_fk" FOREIGN KEY ("room_id","expense_id") REFERENCES "expenses"("room_id","id") ON DELETE CASCADE;--> statement-breakpoint
ALTER TABLE "expense_splits" ADD CONSTRAINT "expense_splits_member_fk" FOREIGN KEY ("room_id","member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "expenses" ADD CONSTRAINT "expenses_room_id_rooms_id_fkey" FOREIGN KEY ("room_id") REFERENCES "rooms"("id");--> statement-breakpoint
ALTER TABLE "expenses" ADD CONSTRAINT "expenses_payer_fk" FOREIGN KEY ("room_id","payer_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "expenses" ADD CONSTRAINT "expenses_creator_fk" FOREIGN KEY ("room_id","created_by_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "fund_txns" ADD CONSTRAINT "fund_txns_room_id_room_funds_room_id_fkey" FOREIGN KEY ("room_id") REFERENCES "room_funds"("room_id");--> statement-breakpoint
ALTER TABLE "fund_txns" ADD CONSTRAINT "fund_txns_member_fk" FOREIGN KEY ("room_id","member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "fund_txns" ADD CONSTRAINT "fund_txns_recorder_fk" FOREIGN KEY ("room_id","recorded_by_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "fund_txns" ADD CONSTRAINT "fund_txns_reviewer_fk" FOREIGN KEY ("room_id","reviewed_by_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "fund_txns" ADD CONSTRAINT "fund_txns_file_fk" FOREIGN KEY ("room_id","file_id") REFERENCES "files"("room_id","id");--> statement-breakpoint
ALTER TABLE "fund_txns" ADD CONSTRAINT "fund_txns_leave_fk" FOREIGN KEY ("room_id","leave_request_id") REFERENCES "leave_requests"("room_id","id");--> statement-breakpoint
ALTER TABLE "member_balances" ADD CONSTRAINT "member_balances_member_fk" FOREIGN KEY ("room_id","member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "payments" ADD CONSTRAINT "payments_room_id_rooms_id_fkey" FOREIGN KEY ("room_id") REFERENCES "rooms"("id");--> statement-breakpoint
ALTER TABLE "payments" ADD CONSTRAINT "payments_from_fk" FOREIGN KEY ("room_id","from_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "payments" ADD CONSTRAINT "payments_to_fk" FOREIGN KEY ("room_id","to_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "payments" ADD CONSTRAINT "payments_expense_fk" FOREIGN KEY ("room_id","expense_id") REFERENCES "expenses"("room_id","id");--> statement-breakpoint
ALTER TABLE "payments" ADD CONSTRAINT "payments_proof_fk" FOREIGN KEY ("room_id","proof_file_id") REFERENCES "files"("room_id","id");--> statement-breakpoint
ALTER TABLE "payments" ADD CONSTRAINT "payments_resend_fk" FOREIGN KEY ("room_id","resend_of_payment_id") REFERENCES "payments"("room_id","id");--> statement-breakpoint
ALTER TABLE "recurring_charge_shares" ADD CONSTRAINT "recurring_charge_shares_charge_fk" FOREIGN KEY ("room_id","charge_id") REFERENCES "recurring_charges"("room_id","id") ON DELETE CASCADE;--> statement-breakpoint
ALTER TABLE "recurring_charge_shares" ADD CONSTRAINT "recurring_charge_shares_member_fk" FOREIGN KEY ("room_id","member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "recurring_charges" ADD CONSTRAINT "recurring_charges_room_id_rooms_id_fkey" FOREIGN KEY ("room_id") REFERENCES "rooms"("id");--> statement-breakpoint
ALTER TABLE "recurring_charges" ADD CONSTRAINT "recurring_charges_payer_fk" FOREIGN KEY ("room_id","payer_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "recurring_charges" ADD CONSTRAINT "recurring_charges_creator_fk" FOREIGN KEY ("room_id","created_by_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "room_funds" ADD CONSTRAINT "room_funds_room_id_rooms_id_fkey" FOREIGN KEY ("room_id") REFERENCES "rooms"("id");--> statement-breakpoint
ALTER TABLE "settlements" ADD CONSTRAINT "settlements_room_id_rooms_id_fkey" FOREIGN KEY ("room_id") REFERENCES "rooms"("id");--> statement-breakpoint
ALTER TABLE "settlements" ADD CONSTRAINT "settlements_leave_fk" FOREIGN KEY ("room_id","leave_request_id") REFERENCES "leave_requests"("room_id","id");--> statement-breakpoint
ALTER TABLE "settlements" ADD CONSTRAINT "settlements_creator_fk" FOREIGN KEY ("room_id","created_by_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "chat_read_states" ADD CONSTRAINT "chat_read_states_member_fk" FOREIGN KEY ("room_id","member_id") REFERENCES "room_members"("room_id","id") ON DELETE CASCADE;--> statement-breakpoint
ALTER TABLE "chat_read_states" ADD CONSTRAINT "chat_read_states_message_fk" FOREIGN KEY ("room_id","last_read_message_id") REFERENCES "messages"("room_id","id");--> statement-breakpoint
ALTER TABLE "event_participants" ADD CONSTRAINT "event_participants_event_fk" FOREIGN KEY ("room_id","event_id") REFERENCES "events"("room_id","id") ON DELETE CASCADE;--> statement-breakpoint
ALTER TABLE "event_participants" ADD CONSTRAINT "event_participants_member_fk" FOREIGN KEY ("room_id","member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "events" ADD CONSTRAINT "events_room_id_rooms_id_fkey" FOREIGN KEY ("room_id") REFERENCES "rooms"("id");--> statement-breakpoint
ALTER TABLE "events" ADD CONSTRAINT "events_creator_fk" FOREIGN KEY ("room_id","creator_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "issue_photos" ADD CONSTRAINT "issue_photos_issue_fk" FOREIGN KEY ("room_id","issue_id") REFERENCES "issues"("room_id","id") ON DELETE CASCADE;--> statement-breakpoint
ALTER TABLE "issue_photos" ADD CONSTRAINT "issue_photos_file_fk" FOREIGN KEY ("room_id","file_id") REFERENCES "files"("room_id","id");--> statement-breakpoint
ALTER TABLE "issue_update_photos" ADD CONSTRAINT "issue_update_photos_update_fk" FOREIGN KEY ("room_id","update_id") REFERENCES "issue_updates"("room_id","id") ON DELETE CASCADE;--> statement-breakpoint
ALTER TABLE "issue_update_photos" ADD CONSTRAINT "issue_update_photos_file_fk" FOREIGN KEY ("room_id","file_id") REFERENCES "files"("room_id","id");--> statement-breakpoint
ALTER TABLE "issue_updates" ADD CONSTRAINT "issue_updates_issue_fk" FOREIGN KEY ("room_id","issue_id") REFERENCES "issues"("room_id","id");--> statement-breakpoint
ALTER TABLE "issue_updates" ADD CONSTRAINT "issue_updates_author_fk" FOREIGN KEY ("room_id","author_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "issues" ADD CONSTRAINT "issues_room_id_rooms_id_fkey" FOREIGN KEY ("room_id") REFERENCES "rooms"("id");--> statement-breakpoint
ALTER TABLE "issues" ADD CONSTRAINT "issues_reporter_fk" FOREIGN KEY ("room_id","reporter_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "issues" ADD CONSTRAINT "issues_assignee_fk" FOREIGN KEY ("room_id","assignee_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "message_attachments" ADD CONSTRAINT "message_attachments_message_fk" FOREIGN KEY ("room_id","message_id") REFERENCES "messages"("room_id","id") ON DELETE CASCADE;--> statement-breakpoint
ALTER TABLE "message_attachments" ADD CONSTRAINT "message_attachments_file_fk" FOREIGN KEY ("room_id","file_id") REFERENCES "files"("room_id","id");--> statement-breakpoint
ALTER TABLE "message_reactions" ADD CONSTRAINT "message_reactions_message_fk" FOREIGN KEY ("room_id","message_id") REFERENCES "messages"("room_id","id") ON DELETE CASCADE;--> statement-breakpoint
ALTER TABLE "message_reactions" ADD CONSTRAINT "message_reactions_member_fk" FOREIGN KEY ("room_id","member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "messages" ADD CONSTRAINT "messages_room_id_rooms_id_fkey" FOREIGN KEY ("room_id") REFERENCES "rooms"("id");--> statement-breakpoint
ALTER TABLE "messages" ADD CONSTRAINT "messages_sender_fk" FOREIGN KEY ("room_id","sender_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "messages" ADD CONSTRAINT "messages_reply_fk" FOREIGN KEY ("room_id","reply_to_message_id") REFERENCES "messages"("room_id","id");--> statement-breakpoint
ALTER TABLE "messages" ADD CONSTRAINT "messages_expense_fk" FOREIGN KEY ("room_id","expense_id") REFERENCES "expenses"("room_id","id");--> statement-breakpoint
ALTER TABLE "messages" ADD CONSTRAINT "messages_poll_fk" FOREIGN KEY ("room_id","poll_id") REFERENCES "polls"("room_id","id");--> statement-breakpoint
ALTER TABLE "messages" ADD CONSTRAINT "messages_pinned_by_fk" FOREIGN KEY ("room_id","pinned_by_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "poll_options" ADD CONSTRAINT "poll_options_poll_fk" FOREIGN KEY ("room_id","poll_id") REFERENCES "polls"("room_id","id") ON DELETE CASCADE;--> statement-breakpoint
ALTER TABLE "polls" ADD CONSTRAINT "polls_room_id_rooms_id_fkey" FOREIGN KEY ("room_id") REFERENCES "rooms"("id");--> statement-breakpoint
ALTER TABLE "polls" ADD CONSTRAINT "polls_creator_fk" FOREIGN KEY ("room_id","creator_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "receipt_scans" ADD CONSTRAINT "receipt_scans_room_id_rooms_id_fkey" FOREIGN KEY ("room_id") REFERENCES "rooms"("id");--> statement-breakpoint
ALTER TABLE "receipt_scans" ADD CONSTRAINT "receipt_scans_message_fk" FOREIGN KEY ("room_id","message_id") REFERENCES "messages"("room_id","id");--> statement-breakpoint
ALTER TABLE "receipt_scans" ADD CONSTRAINT "receipt_scans_file_fk" FOREIGN KEY ("room_id","file_id") REFERENCES "files"("room_id","id");--> statement-breakpoint
ALTER TABLE "receipt_scans" ADD CONSTRAINT "receipt_scans_expense_fk" FOREIGN KEY ("room_id","expense_id") REFERENCES "expenses"("room_id","id");--> statement-breakpoint
ALTER TABLE "votes" ADD CONSTRAINT "votes_option_fk" FOREIGN KEY ("room_id","poll_id","option_id") REFERENCES "poll_options"("room_id","poll_id","id") ON DELETE CASCADE;--> statement-breakpoint
ALTER TABLE "votes" ADD CONSTRAINT "votes_poll_mode_fk" FOREIGN KEY ("room_id","poll_id","multiple") REFERENCES "polls"("room_id","id","multiple") ON DELETE CASCADE;--> statement-breakpoint
ALTER TABLE "votes" ADD CONSTRAINT "votes_member_fk" FOREIGN KEY ("room_id","member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "announcement_reads" ADD CONSTRAINT "announcement_reads_announcement_fk" FOREIGN KEY ("room_id","announcement_id") REFERENCES "announcements"("room_id","id") ON DELETE CASCADE;--> statement-breakpoint
ALTER TABLE "announcement_reads" ADD CONSTRAINT "announcement_reads_member_fk" FOREIGN KEY ("room_id","member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "announcements" ADD CONSTRAINT "announcements_room_id_rooms_id_fkey" FOREIGN KEY ("room_id") REFERENCES "rooms"("id");--> statement-breakpoint
ALTER TABLE "announcements" ADD CONSTRAINT "announcements_author_fk" FOREIGN KEY ("room_id","author_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "announcements" ADD CONSTRAINT "announcements_image_fk" FOREIGN KEY ("room_id","image_file_id") REFERENCES "files"("room_id","id");--> statement-breakpoint
ALTER TABLE "meter_readings" ADD CONSTRAINT "meter_readings_tariff_fk" FOREIGN KEY ("room_id","kind","tariff_id") REFERENCES "utility_tariffs"("room_id","kind","id");--> statement-breakpoint
ALTER TABLE "meter_readings" ADD CONSTRAINT "meter_readings_photo_fk" FOREIGN KEY ("room_id","photo_file_id") REFERENCES "files"("room_id","id");--> statement-breakpoint
ALTER TABLE "meter_readings" ADD CONSTRAINT "meter_readings_recorder_fk" FOREIGN KEY ("room_id","recorded_by_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "utility_tariff_tiers" ADD CONSTRAINT "utility_tariff_tiers_tariff_id_utility_tariffs_id_fkey" FOREIGN KEY ("tariff_id") REFERENCES "utility_tariffs"("id") ON DELETE CASCADE;--> statement-breakpoint
ALTER TABLE "utility_tariffs" ADD CONSTRAINT "utility_tariffs_room_id_rooms_id_fkey" FOREIGN KEY ("room_id") REFERENCES "rooms"("id");--> statement-breakpoint
ALTER TABLE "chore_rotation_members" ADD CONSTRAINT "chore_rotation_members_rotation_fk" FOREIGN KEY ("room_id","rotation_id") REFERENCES "chore_rotations"("room_id","id") ON DELETE CASCADE;--> statement-breakpoint
ALTER TABLE "chore_rotation_members" ADD CONSTRAINT "chore_rotation_members_member_fk" FOREIGN KEY ("room_id","member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "chore_rotations" ADD CONSTRAINT "chore_rotations_room_id_rooms_id_fkey" FOREIGN KEY ("room_id") REFERENCES "rooms"("id");--> statement-breakpoint
ALTER TABLE "chore_rotations" ADD CONSTRAINT "chore_rotations_creator_fk" FOREIGN KEY ("room_id","created_by_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "chore_submissions" ADD CONSTRAINT "chore_submissions_chore_fk" FOREIGN KEY ("room_id","chore_id") REFERENCES "chores"("room_id","id");--> statement-breakpoint
ALTER TABLE "chore_submissions" ADD CONSTRAINT "chore_submissions_submitter_fk" FOREIGN KEY ("room_id","submitted_by_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "chore_submissions" ADD CONSTRAINT "chore_submissions_reviewer_fk" FOREIGN KEY ("room_id","reviewer_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "chore_submissions" ADD CONSTRAINT "chore_submissions_photo_fk" FOREIGN KEY ("room_id","photo_file_id") REFERENCES "files"("room_id","id");--> statement-breakpoint
ALTER TABLE "chore_swap_requests" ADD CONSTRAINT "chore_swaps_requester_fk" FOREIGN KEY ("room_id","requester_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "chore_swap_requests" ADD CONSTRAINT "chore_swaps_recipient_fk" FOREIGN KEY ("room_id","recipient_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "chore_swap_requests" ADD CONSTRAINT "chore_swaps_offered_fk" FOREIGN KEY ("room_id","offered_chore_id") REFERENCES "chores"("room_id","id");--> statement-breakpoint
ALTER TABLE "chore_swap_requests" ADD CONSTRAINT "chore_swaps_requested_fk" FOREIGN KEY ("room_id","requested_chore_id") REFERENCES "chores"("room_id","id");--> statement-breakpoint
ALTER TABLE "chores" ADD CONSTRAINT "chores_room_id_rooms_id_fkey" FOREIGN KEY ("room_id") REFERENCES "rooms"("id");--> statement-breakpoint
ALTER TABLE "chores" ADD CONSTRAINT "chores_rotation_fk" FOREIGN KEY ("room_id","rotation_id") REFERENCES "chore_rotations"("room_id","id");--> statement-breakpoint
ALTER TABLE "chores" ADD CONSTRAINT "chores_assigner_fk" FOREIGN KEY ("room_id","assigned_by_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "chores" ADD CONSTRAINT "chores_assignee_fk" FOREIGN KEY ("room_id","assignee_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "shopping_items" ADD CONSTRAINT "shopping_items_room_id_rooms_id_fkey" FOREIGN KEY ("room_id") REFERENCES "rooms"("id");--> statement-breakpoint
ALTER TABLE "shopping_items" ADD CONSTRAINT "shopping_items_adder_fk" FOREIGN KEY ("room_id","added_by_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "shopping_items" ADD CONSTRAINT "shopping_items_claimer_fk" FOREIGN KEY ("room_id","claimed_by_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "shopping_items" ADD CONSTRAINT "shopping_items_buyer_fk" FOREIGN KEY ("room_id","bought_by_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "shopping_items" ADD CONSTRAINT "shopping_items_inventory_fk" FOREIGN KEY ("room_id","inventory_item_id") REFERENCES "inventory_items"("room_id","id");--> statement-breakpoint
ALTER TABLE "stock_movements" ADD CONSTRAINT "stock_movements_item_fk" FOREIGN KEY ("room_id","item_id") REFERENCES "inventory_items"("room_id","id");--> statement-breakpoint
ALTER TABLE "stock_movements" ADD CONSTRAINT "stock_movements_member_fk" FOREIGN KEY ("room_id","member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "stock_movements" ADD CONSTRAINT "stock_movements_purchase_fk" FOREIGN KEY ("room_id","item_id","shopping_item_id") REFERENCES "shopping_items"("room_id","inventory_item_id","id");--> statement-breakpoint
ALTER TABLE "asset_loans" ADD CONSTRAINT "asset_loans_asset_fk" FOREIGN KEY ("room_id","asset_id") REFERENCES "assets"("room_id","id");--> statement-breakpoint
ALTER TABLE "asset_loans" ADD CONSTRAINT "asset_loans_borrower_fk" FOREIGN KEY ("room_id","borrower_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "asset_loans" ADD CONSTRAINT "asset_loans_decider_fk" FOREIGN KEY ("room_id","decided_by_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "asset_loans" ADD CONSTRAINT "asset_loans_return_confirmer_fk" FOREIGN KEY ("room_id","return_confirmed_by_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "assets" ADD CONSTRAINT "assets_room_id_rooms_id_fkey" FOREIGN KEY ("room_id") REFERENCES "rooms"("id");--> statement-breakpoint
ALTER TABLE "assets" ADD CONSTRAINT "assets_owner_fk" FOREIGN KEY ("room_id","owner_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "inventory_items" ADD CONSTRAINT "inventory_items_room_id_rooms_id_fkey" FOREIGN KEY ("room_id") REFERENCES "rooms"("id");--> statement-breakpoint
ALTER TABLE "audit_logs" ADD CONSTRAINT "audit_logs_room_id_rooms_id_fkey" FOREIGN KEY ("room_id") REFERENCES "rooms"("id");--> statement-breakpoint
ALTER TABLE "audit_logs" ADD CONSTRAINT "audit_logs_actor_user_id_users_id_fkey" FOREIGN KEY ("actor_user_id") REFERENCES "users"("id");--> statement-breakpoint
ALTER TABLE "content_reports" ADD CONSTRAINT "content_reports_reporter_user_id_users_id_fkey" FOREIGN KEY ("reporter_user_id") REFERENCES "users"("id");--> statement-breakpoint
ALTER TABLE "content_reports" ADD CONSTRAINT "content_reports_room_id_rooms_id_fkey" FOREIGN KEY ("room_id") REFERENCES "rooms"("id");--> statement-breakpoint
ALTER TABLE "content_reports" ADD CONSTRAINT "content_reports_resolved_by_user_id_users_id_fkey" FOREIGN KEY ("resolved_by_user_id") REFERENCES "users"("id");--> statement-breakpoint
ALTER TABLE "notifications" ADD CONSTRAINT "notifications_user_id_users_id_fkey" FOREIGN KEY ("user_id") REFERENCES "users"("id") ON DELETE CASCADE;--> statement-breakpoint
ALTER TABLE "notifications" ADD CONSTRAINT "notifications_room_id_rooms_id_fkey" FOREIGN KEY ("room_id") REFERENCES "rooms"("id");