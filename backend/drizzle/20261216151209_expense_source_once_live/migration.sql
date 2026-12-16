DROP INDEX "expenses_source_once";--> statement-breakpoint
CREATE UNIQUE INDEX "expenses_source_once" ON "expenses" ("source","source_id") WHERE "source" <> 'MANUAL' and "deleted_at" is null;