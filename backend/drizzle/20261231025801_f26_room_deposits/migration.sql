CREATE TYPE "deposit_status" AS ENUM('UNPAID', 'PENDING', 'PAID', 'CANCELLED');--> statement-breakpoint
CREATE TABLE "room_deposits" (
	"member_id" uuid PRIMARY KEY,
	"room_id" uuid NOT NULL,
	"amount" bigint NOT NULL,
	"status" "deposit_status" DEFAULT 'UNPAID'::"deposit_status" NOT NULL,
	"proof_file_id" uuid,
	"submitted_at" timestamp(3) with time zone,
	"reject_reason" text,
	"confirmed_by_member_id" uuid,
	"paid_at" timestamp(3) with time zone,
	"created_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	"updated_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
	CONSTRAINT "room_deposits_amount_positive" CHECK ("amount" > 0),
	CONSTRAINT "room_deposits_pending_proof" CHECK ("status" <> 'PENDING' or ("proof_file_id" is not null and "submitted_at" is not null)),
	CONSTRAINT "room_deposits_paid" CHECK (("status" = 'PAID') = ("paid_at" is not null) and ("paid_at" is null) = ("confirmed_by_member_id" is null)),
	CONSTRAINT "room_deposits_reject_reason" CHECK ("reject_reason" is null or ("status" = 'UNPAID' and btrim(coalesce("reject_reason", '')) <> ''))
);
--> statement-breakpoint
ALTER TABLE "rooms" ADD COLUMN "default_deposit" bigint DEFAULT 0 NOT NULL;--> statement-breakpoint
ALTER TABLE "leave_requests" ADD COLUMN "deposit_returned" boolean;--> statement-breakpoint
CREATE INDEX "room_deposits_room_idx" ON "room_deposits" ("room_id","status");--> statement-breakpoint
ALTER TABLE "room_deposits" ADD CONSTRAINT "room_deposits_room_id_rooms_id_fkey" FOREIGN KEY ("room_id") REFERENCES "rooms"("id");--> statement-breakpoint
ALTER TABLE "room_deposits" ADD CONSTRAINT "room_deposits_member_fk" FOREIGN KEY ("room_id","member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "room_deposits" ADD CONSTRAINT "room_deposits_proof_fk" FOREIGN KEY ("room_id","proof_file_id") REFERENCES "files"("room_id","id");--> statement-breakpoint
ALTER TABLE "room_deposits" ADD CONSTRAINT "room_deposits_confirmer_fk" FOREIGN KEY ("room_id","confirmed_by_member_id") REFERENCES "room_members"("room_id","id");--> statement-breakpoint
ALTER TABLE "rooms" ADD CONSTRAINT "rooms_default_deposit" CHECK ("default_deposit" >= 0);