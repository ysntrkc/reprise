ALTER TABLE exercises
    ADD COLUMN default_kind varchar(20) NOT NULL DEFAULT 'STRENGTH',
    ADD CONSTRAINT chk_exercises_default_kind
        CHECK (default_kind IN ('STRENGTH','CARDIO','HOLD'));

-- Catalogue rows: the same mapping CatalogKinds.fromCategory applies on every weekly import.
-- updated_at moves so the change feed re-serves each changed row (§3.3).
UPDATE exercises
   SET default_kind = CASE lower(btrim(category))
                          WHEN 'stretching' THEN 'HOLD'
                          WHEN 'cardio'     THEN 'CARDIO'
                      END,
       updated_at   = now(),
       version      = version + 1
 WHERE owner_id IS NULL
   AND lower(btrim(category)) IN ('stretching','cardio');

ALTER TABLE routine_exercises
    ADD COLUMN target_duration_seconds integer,
    ADD CONSTRAINT chk_routine_exercises_target_duration
        CHECK (target_duration_seconds IS NULL OR target_duration_seconds > 0);
