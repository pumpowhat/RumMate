ALTER TYPE "chore_cadence" ADD VALUE 'DAILY' BEFORE 'WEEKLY';--> statement-breakpoint
ALTER TYPE "chore_cadence" ADD VALUE 'MONTHLY';--> statement-breakpoint
ALTER TABLE "chore_rotations" DROP CONSTRAINT "chore_rotations_weekday";--> statement-breakpoint
ALTER TABLE "chores" DROP CONSTRAINT "chores_period_monday";--> statement-breakpoint
ALTER TABLE "chore_rotations" ADD COLUMN "interval" integer DEFAULT 1 NOT NULL;--> statement-breakpoint
ALTER TABLE "chore_rotations" ADD COLUMN "start_date" date;--> statement-breakpoint
ALTER TABLE "chore_rotations" ADD COLUMN "queue_since" date;--> statement-breakpoint
ALTER TABLE "chore_rotations" ADD COLUMN "deleted_at" timestamp(3) with time zone;--> statement-breakpoint
-- Weekly rules keep their weekday: they now start on its next occurrence.
UPDATE "chore_rotations" SET "start_date" = current_date + ("due_weekday" - extract(isodow from current_date)::int + 7) % 7;--> statement-breakpoint
UPDATE "chore_rotations" SET "queue_since" = "start_date";--> statement-breakpoint
ALTER TABLE "chore_rotations" ALTER COLUMN "start_date" SET NOT NULL;--> statement-breakpoint
ALTER TABLE "chore_rotations" ALTER COLUMN "queue_since" SET NOT NULL;--> statement-breakpoint
-- A generated chore is now keyed by the day of its turn, not by the Monday of its week.
UPDATE "chores" SET "period_start" = ("due_at" at time zone 'Asia/Ho_Chi_Minh')::date WHERE "rotation_id" is not null;--> statement-breakpoint
ALTER TABLE "chore_rotations" DROP COLUMN "due_weekday";--> statement-breakpoint
DROP INDEX "chore_rotations_enabled_idx";--> statement-breakpoint
CREATE INDEX "chore_rotations_enabled_idx" ON "chore_rotations" ("room_id","id") WHERE "enabled" and "deleted_at" is null;--> statement-breakpoint
ALTER TABLE "chore_rotations" ADD CONSTRAINT "chore_rotations_interval" CHECK ("interval" between 1 and 30);