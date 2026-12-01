-- Constraints that Drizzle's schema builder cannot declare (README §6).
-- Edit this file by hand; `drizzle-kit generate` never touches these objects.

CREATE EXTENSION IF NOT EXISTS btree_gist;
--> statement-breakpoint

-- 1. Foreign keys that are deferrable or use ON DELETE SET NULL (column).

-- The room points at its owner membership, which is inserted after the room
-- in the same transaction (README §6.1, ROOM).
ALTER TABLE "rooms" ADD CONSTRAINT "rooms_owner_fk"
  FOREIGN KEY ("id", "owner_member_id") REFERENCES "room_members" ("room_id", "id")
  DEFERRABLE INITIALLY DEFERRED;
--> statement-breakpoint
ALTER TABLE "rooms" ADD CONSTRAINT "rooms_photo_fk"
  FOREIGN KEY ("id", "photo_file_id") REFERENCES "files" ("room_id", "id")
  ON DELETE SET NULL ("photo_file_id");
--> statement-breakpoint
-- Deferred so a whole token family can be deleted together (README §6.1).
ALTER TABLE "refresh_tokens" ADD CONSTRAINT "refresh_tokens_predecessor_fk"
  FOREIGN KEY ("user_id", "family_id", "replaced_token_id")
  REFERENCES "refresh_tokens" ("user_id", "family_id", "id")
  DEFERRABLE INITIALLY DEFERRED;
--> statement-breakpoint
ALTER TABLE "expenses" ADD CONSTRAINT "expenses_receipt_file_fk"
  FOREIGN KEY ("room_id", "receipt_file_id") REFERENCES "files" ("room_id", "id")
  ON DELETE SET NULL ("receipt_file_id");
--> statement-breakpoint
ALTER TABLE "charge_periods" ADD CONSTRAINT "charge_periods_expense_fk"
  FOREIGN KEY ("room_id", "expense_id") REFERENCES "expenses" ("room_id", "id")
  ON DELETE SET NULL ("expense_id");
--> statement-breakpoint
ALTER TABLE "meter_readings" ADD CONSTRAINT "meter_readings_expense_fk"
  FOREIGN KEY ("room_id", "expense_id") REFERENCES "expenses" ("room_id", "id")
  ON DELETE SET NULL ("expense_id");
--> statement-breakpoint
ALTER TABLE "shopping_items" ADD CONSTRAINT "shopping_items_expense_fk"
  FOREIGN KEY ("room_id", "expense_id") REFERENCES "expenses" ("room_id", "id")
  ON DELETE SET NULL ("expense_id");
--> statement-breakpoint
ALTER TABLE "receipt_scans" ADD CONSTRAINT "receipt_scans_duplicate_fk"
  FOREIGN KEY ("room_id", "duplicate_expense_id") REFERENCES "expenses" ("room_id", "id")
  ON DELETE SET NULL ("duplicate_expense_id");
--> statement-breakpoint
ALTER TABLE "issues" ADD CONSTRAINT "issues_repair_expense_fk"
  FOREIGN KEY ("room_id", "repair_expense_id") REFERENCES "expenses" ("room_id", "id")
  ON DELETE SET NULL ("repair_expense_id");
--> statement-breakpoint
ALTER TABLE "assets" ADD CONSTRAINT "assets_photo_fk"
  FOREIGN KEY ("room_id", "photo_file_id") REFERENCES "files" ("room_id", "id")
  ON DELETE SET NULL ("photo_file_id");
--> statement-breakpoint

-- 2. Deferrable unique: reorder a rotation queue in one transaction.
ALTER TABLE "chore_rotation_members" ADD CONSTRAINT "chore_rotation_members_position_key"
  UNIQUE ("rotation_id", "position") DEFERRABLE INITIALLY DEFERRED;
--> statement-breakpoint

-- 3. Absences: no overlapping open requests per member, and the calendar index.
ALTER TABLE "absences" ADD CONSTRAINT "absences_no_overlap"
  EXCLUDE USING gist ("member_id" WITH =, daterange("start_date", "end_date", '[]') WITH &&)
  WHERE ("status" IN ('PENDING', 'APPROVED'));
--> statement-breakpoint
CREATE INDEX "absences_calendar_idx" ON "absences"
  USING gist ("room_id", daterange("start_date", "end_date", '[]'))
  WHERE "status" = 'APPROVED';
--> statement-breakpoint

-- 4. Permission arrays: distinct keys, and canonical sorted sets in the log.
CREATE FUNCTION "rm_is_distinct_set"(text[]) RETURNS boolean
  LANGUAGE sql IMMUTABLE AS $$
    SELECT cardinality($1) = (SELECT count(DISTINCT x) FROM unnest($1) AS x)
  $$;
--> statement-breakpoint
CREATE FUNCTION "rm_is_canonical_set"(text[]) RETURNS boolean
  LANGUAGE sql IMMUTABLE AS $$
    SELECT $1 = coalesce(ARRAY(
      SELECT x FROM (SELECT DISTINCT x FROM unnest($1) AS x) AS keys ORDER BY x COLLATE "C"
    ), '{}')
  $$;
--> statement-breakpoint
ALTER TABLE "room_members" ADD CONSTRAINT "room_members_permissions_distinct"
  CHECK ("rm_is_distinct_set"("permissions"));
--> statement-breakpoint
ALTER TABLE "permission_logs" ADD CONSTRAINT "permission_logs_canonical_change"
  CHECK ("rm_is_canonical_set"("before") AND "rm_is_canonical_set"("after") AND "before" <> "after");
--> statement-breakpoint

-- 5. An active room has exactly one active owner, and owner_member_id points
--    at it. Checked at commit, so ownership can move inside a transaction.
CREATE FUNCTION "rm_check_room_owner"() RETURNS trigger
  LANGUAGE plpgsql AS $$
DECLARE
  target uuid;
  room record;
  owners int;
BEGIN
  IF TG_TABLE_NAME = 'rooms' THEN
    target := NEW.id;
  ELSE
    target := NEW.room_id;
  END IF;
  SELECT r.status, r.owner_member_id INTO room FROM rooms r WHERE r.id = target;
  IF NOT FOUND OR room.status <> 'ACTIVE' THEN
    RETURN NULL;
  END IF;
  SELECT count(*) INTO owners FROM room_members m
    WHERE m.room_id = target AND m.role = 'OWNER' AND m.status = 'ACTIVE';
  IF owners <> 1 OR NOT EXISTS (
    SELECT 1 FROM room_members m
      WHERE m.id = room.owner_member_id AND m.room_id = target
        AND m.role = 'OWNER' AND m.status = 'ACTIVE'
  ) THEN
    RAISE EXCEPTION 'room % must have exactly one active owner, referenced by owner_member_id', target
      USING ERRCODE = 'check_violation', CONSTRAINT = 'rooms_active_owner';
  END IF;
  RETURN NULL;
END
$$;
--> statement-breakpoint
CREATE CONSTRAINT TRIGGER "rooms_active_owner"
  AFTER INSERT OR UPDATE ON "rooms"
  DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION "rm_check_room_owner"();
--> statement-breakpoint
CREATE CONSTRAINT TRIGGER "room_members_active_owner"
  AFTER INSERT OR UPDATE ON "room_members"
  DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION "rm_check_room_owner"();
--> statement-breakpoint

-- 6. A live expense has at least one split, the shares add up to the amount,
--    and the weights match the split mode (README §6.2, §7.2).
CREATE FUNCTION "rm_check_expense_splits"() RETURNS trigger
  LANGUAGE plpgsql AS $$
DECLARE
  target uuid;
  expense record;
  split_count int;
  share_total bigint;
  weight_total numeric;
  bad_weights int;
BEGIN
  IF TG_TABLE_NAME = 'expenses' THEN
    target := NEW.id;
  ELSIF TG_OP = 'DELETE' THEN
    target := OLD.expense_id;
  ELSE
    target := NEW.expense_id;
  END IF;
  SELECT e.amount, e.split_mode, e.deleted_at INTO expense FROM expenses e WHERE e.id = target;
  IF NOT FOUND OR expense.deleted_at IS NOT NULL THEN
    RETURN NULL;
  END IF;
  SELECT count(*), coalesce(sum(s.share), 0), sum(s.weight),
         count(*) FILTER (WHERE CASE expense.split_mode
           WHEN 'PERCENT' THEN s.weight IS NULL OR s.weight <= 0 OR s.weight > 100
           WHEN 'DAYS' THEN s.weight IS NULL OR s.weight <> trunc(s.weight)
           ELSE s.weight IS NOT NULL
         END)
    INTO split_count, share_total, weight_total, bad_weights
    FROM expense_splits s WHERE s.expense_id = target;
  IF split_count = 0
     OR share_total <> expense.amount
     OR bad_weights > 0
     OR (expense.split_mode = 'PERCENT' AND weight_total <> 100)
     OR (expense.split_mode = 'DAYS' AND weight_total <= 0) THEN
    RAISE EXCEPTION 'expense % splits must add up to % with % weights', target, expense.amount, expense.split_mode
      USING ERRCODE = 'check_violation', CONSTRAINT = 'expenses_splits_match';
  END IF;
  RETURN NULL;
END
$$;
--> statement-breakpoint
CREATE CONSTRAINT TRIGGER "expenses_splits_match"
  AFTER INSERT OR UPDATE ON "expenses"
  DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION "rm_check_expense_splits"();
--> statement-breakpoint
CREATE CONSTRAINT TRIGGER "expense_splits_match"
  AFTER INSERT OR UPDATE OR DELETE ON "expense_splits"
  DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION "rm_check_expense_splits"();
--> statement-breakpoint

-- 7. Utility tiers: a FLAT tariff has none; a TIERED one has tiers 1..n that
--    start at 0, share boundaries and end in one open-ended tier (README §6.2).
CREATE FUNCTION "rm_check_tariff_tiers"() RETURNS trigger
  LANGUAGE plpgsql AS $$
DECLARE
  targets uuid[];
  target uuid;
  tariff record;
  tier_count int;
  bad_tiers int;
BEGIN
  -- A tier moved to another tariff changes both, so check the old parent too.
  IF TG_TABLE_NAME = 'utility_tariffs' THEN
    targets := ARRAY[NEW.id];
  ELSIF TG_OP = 'DELETE' THEN
    targets := ARRAY[OLD.tariff_id];
  ELSIF TG_OP = 'UPDATE' AND OLD.tariff_id IS DISTINCT FROM NEW.tariff_id THEN
    targets := ARRAY[OLD.tariff_id, NEW.tariff_id];
  ELSE
    targets := ARRAY[NEW.tariff_id];
  END IF;
  FOREACH target IN ARRAY targets LOOP
    SELECT t.pricing_mode INTO tariff FROM utility_tariffs t WHERE t.id = target;
    IF NOT FOUND THEN
      CONTINUE;
    END IF;
    SELECT count(*) INTO tier_count FROM utility_tariff_tiers WHERE tariff_id = target;
    IF tariff.pricing_mode = 'FLAT' THEN
      bad_tiers := tier_count;
    ELSE
      SELECT count(*) INTO bad_tiers FROM (
        SELECT tier_number, lower_usage, upper_usage,
               lag(upper_usage) OVER w AS previous_upper,
               row_number() OVER w AS rn
          FROM utility_tariff_tiers
          WHERE tariff_id = target
          WINDOW w AS (ORDER BY tier_number)
      ) tiers
      WHERE tier_number <> rn
         OR (rn = 1 AND lower_usage <> 0)
         OR (rn > 1 AND lower_usage IS DISTINCT FROM previous_upper)
         OR ((upper_usage IS NULL) <> (rn = tier_count));
      IF tier_count = 0 THEN
        bad_tiers := 1;
      END IF;
    END IF;
    IF bad_tiers > 0 THEN
      RAISE EXCEPTION 'tariff % has invalid tiers for %', target, tariff.pricing_mode
        USING ERRCODE = 'check_violation', CONSTRAINT = 'utility_tariffs_tiers_valid';
    END IF;
  END LOOP;
  RETURN NULL;
END
$$;
--> statement-breakpoint
CREATE CONSTRAINT TRIGGER "utility_tariffs_tiers_valid"
  AFTER INSERT OR UPDATE ON "utility_tariffs"
  DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION "rm_check_tariff_tiers"();
--> statement-breakpoint
CREATE CONSTRAINT TRIGGER "utility_tariff_tiers_valid"
  AFTER INSERT OR UPDATE OR DELETE ON "utility_tariff_tiers"
  DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION "rm_check_tariff_tiers"();
--> statement-breakpoint

-- 8. The audit log is append-only.
CREATE FUNCTION "rm_audit_logs_append_only"() RETURNS trigger
  LANGUAGE plpgsql AS $$
BEGIN
  RAISE EXCEPTION 'audit_logs is append-only'
    USING ERRCODE = 'restrict_violation';
END
$$;
--> statement-breakpoint
CREATE TRIGGER "audit_logs_append_only"
  BEFORE UPDATE OR DELETE ON "audit_logs"
  FOR EACH ROW EXECUTE FUNCTION "rm_audit_logs_append_only"();
--> statement-breakpoint

-- 9. A join request expires 168 hours after its own submission time, also
--    when requested_at is supplied explicitly (README §6.1, JOIN_REQUEST).
CREATE FUNCTION "rm_join_request_expiry"() RETURNS trigger
  LANGUAGE plpgsql AS $$
BEGIN
  NEW.expires_at := NEW.requested_at + interval '168 hours';
  RETURN NEW;
END
$$;
--> statement-breakpoint
CREATE TRIGGER "join_requests_expiry_from_request"
  BEFORE INSERT ON "join_requests"
  FOR EACH ROW EXECUTE FUNCTION "rm_join_request_expiry"();
