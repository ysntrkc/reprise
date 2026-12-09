ALTER TABLE session_exercises
    ADD COLUMN target_set_reps varchar(20)[],
    ADD CONSTRAINT chk_session_exercises_set_reps
        CHECK (target_set_reps IS NULL OR (
            kind = 'STRENGTH' AND cardinality(target_set_reps) BETWEEN 1 AND 100));
