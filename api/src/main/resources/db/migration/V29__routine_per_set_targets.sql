ALTER TABLE routine_exercises
    ADD COLUMN target_set_reps varchar(20)[],
    ADD COLUMN target_set_weights_kg numeric(6,2)[],
    ADD CONSTRAINT chk_routine_exercises_set_reps
        CHECK (target_set_reps IS NULL OR (
            target_reps IS NULL AND kind = 'STRENGTH' AND target_sets IS NOT NULL
            AND cardinality(target_set_reps) BETWEEN 1 AND 100
            AND cardinality(target_set_reps) = target_sets)),
    ADD CONSTRAINT chk_routine_exercises_set_weights
        CHECK (target_set_weights_kg IS NULL OR (
            target_weight_kg IS NULL AND kind = 'STRENGTH' AND target_sets IS NOT NULL
            AND cardinality(target_set_weights_kg) BETWEEN 1 AND 100
            AND cardinality(target_set_weights_kg) = target_sets));
