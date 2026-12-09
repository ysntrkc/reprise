-- V25's checks may still be NOT VALID over legacy negative rows, and PostgreSQL enforces a
-- NOT VALID check on every row an UPDATE writes. Lift them for the flip below, then put each back
-- as V25 left it: NOT VALID, and validated again only if it was validated before.
CREATE TEMPORARY TABLE v32_checks AS
SELECT c.conrelid::regclass::text AS table_name, c.conname::text AS constraint_name,
       pg_get_constraintdef(c.oid) AS definition, c.convalidated AS was_validated
FROM pg_constraint c
WHERE c.contype = 'c'
  AND (c.conrelid::regclass::text, c.conname::text) IN (VALUES
      ('workout_sessions', 'chk_sessions_duration'),
      ('exercise_sets', 'chk_sets_reps'),
      ('exercise_sets', 'chk_sets_duration'),
      ('exercise_sets', 'chk_sets_distance'),
      ('exercise_sets', 'chk_sets_rpm'),
      ('exercise_sets', 'chk_sets_rest'));

DO $$
DECLARE
    check_row record;
BEGIN
    FOR check_row IN SELECT * FROM v32_checks LOOP
        EXECUTE format('ALTER TABLE %I DROP CONSTRAINT %I',
            check_row.table_name, check_row.constraint_name);
    END LOOP;
END $$;

WITH flipped_sets AS (
    UPDATE exercise_sets s
    SET per_side = true,
        version = s.version + 1,
        updated_at = now()
    FROM session_exercises se
    JOIN exercises e ON e.id = se.exercise_id
    WHERE s.session_exercise_id = se.id
      AND e.equipment = 'dumbbell'
      AND s.per_side = false
      AND s.deleted_at IS NULL
    RETURNING se.session_id
)
UPDATE workout_sessions ws
SET version = ws.version + 1,
    updated_at = now()
WHERE ws.id IN (SELECT session_id FROM flipped_sets);

DO $$
DECLARE
    check_row record;
BEGIN
    FOR check_row IN SELECT * FROM v32_checks LOOP
        EXECUTE format('ALTER TABLE %I ADD CONSTRAINT %I %s NOT VALID',
            check_row.table_name, check_row.constraint_name,
            regexp_replace(check_row.definition, '\s+NOT VALID$', ''));
        IF check_row.was_validated THEN
            EXECUTE format('ALTER TABLE %I VALIDATE CONSTRAINT %I',
                check_row.table_name, check_row.constraint_name);
        END IF;
    END LOOP;
END $$;

DROP TABLE v32_checks;
