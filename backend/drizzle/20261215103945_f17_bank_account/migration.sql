ALTER TABLE "users" ADD COLUMN "bank_bin" text;--> statement-breakpoint
ALTER TABLE "users" ADD COLUMN "bank_account_number" text;--> statement-breakpoint
ALTER TABLE "users" ADD COLUMN "bank_account_name" text;--> statement-breakpoint
ALTER TABLE "users" ADD CONSTRAINT "users_bank_account_complete" CHECK (("bank_bin" is null) = ("bank_account_number" is null) and ("bank_bin" is null) = ("bank_account_name" is null));--> statement-breakpoint
ALTER TABLE "users" ADD CONSTRAINT "users_bank_account_format" CHECK ("bank_bin" is null or ("bank_bin" ~ '^[0-9]{6}$'
        and "bank_account_number" ~ '^[0-9A-Za-z]{4,19}$'
        and btrim(coalesce("bank_account_name", '')) <> ''));