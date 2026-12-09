-- Sub-project 4: the training model schema.
--
-- Four groups. Each is close to free while these tables are empty and ranges from expensive to
-- impossible once v1 accumulates history; the reasoning for each is in
-- docs/superpowers/specs/2026-08-24-training-model-schema-design.md.

-- 1. The prescription, recorded on the session rather than read back from a routine that may have
--    been edited since. target_reps is smallint here and varchar(20) on routine_exercises: a
--    routine is a template ("8-12"), a session is what was asked for on one day.
ALTER TABLE session_exercises
    ADD COLUMN target_sets             smallint,
    ADD COLUMN target_reps             smallint,
    ADD COLUMN target_weight_kg        numeric(6,2),
    ADD COLUMN target_duration_seconds integer,
    ADD COLUMN target_rest_seconds     smallint;

-- 2. Superset grouping. Adjacent rows sharing a value form one unit. A uuid rather than an ordinal
--    because two devices working offline can both mint "1" and merge into one wrong group of four.
--    Deliberately no index: both child lists are already loaded by parent in order_index order, so
--    the grouping is a pass over a list in memory and no query would use one.
ALTER TABLE routine_exercises ADD COLUMN superset_group uuid;
ALTER TABLE session_exercises ADD COLUMN superset_group uuid;

-- 3. Bodyweight. When true, exercise_sets.weight_kg means ADDED load — a dip belt — and not the
--    total moved. Without it, progression has nothing to add a step to and NULL vs 0.00 carries no
--    defined meaning.
ALTER TABLE routine_exercises ADD COLUMN is_bodyweight boolean NOT NULL DEFAULT false;
ALTER TABLE session_exercises ADD COLUMN is_bodyweight boolean NOT NULL DEFAULT false;

-- 4. Effort. RIR and RPE are the same judgement read from opposite ends (RPE 8 is RIR 2), but a set
--    keeps the scale it was logged in and is never rewritten into the other. Both widen to one
--    decimal because half-point ratings are standard on both scales.
--    The bounds are deliberately different: RIR has a real zero (a set taken to failure), while
--    RPE's floor of 6 is a convention about which sets are worth rating at all.
ALTER TABLE exercise_sets ALTER COLUMN rir TYPE numeric(3,1);
ALTER TABLE exercise_sets ADD COLUMN rpe numeric(3,1);
ALTER TABLE exercise_sets ADD CONSTRAINT chk_sets_rpe
    CHECK (rpe IS NULL OR rpe BETWEEN 6 AND 10);
ALTER TABLE exercise_sets ADD CONSTRAINT chk_sets_effort_scale
    CHECK (rir IS NULL OR rpe IS NULL);
