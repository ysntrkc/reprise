ALTER TABLE workout_sessions ADD CONSTRAINT chk_sessions_duration
    CHECK (duration_seconds IS NULL OR duration_seconds >= 0) NOT VALID;
ALTER TABLE exercise_sets ADD CONSTRAINT chk_sets_reps
    CHECK (reps IS NULL OR reps >= 0) NOT VALID;
ALTER TABLE exercise_sets ADD CONSTRAINT chk_sets_duration
    CHECK (duration_seconds IS NULL OR duration_seconds >= 0) NOT VALID;
ALTER TABLE exercise_sets ADD CONSTRAINT chk_sets_distance
    CHECK (distance_km IS NULL OR distance_km >= 0) NOT VALID;
ALTER TABLE exercise_sets ADD CONSTRAINT chk_sets_rpm
    CHECK (rpm IS NULL OR rpm >= 0) NOT VALID;
ALTER TABLE exercise_sets ADD CONSTRAINT chk_sets_rest
    CHECK (rest_seconds IS NULL OR rest_seconds >= 0) NOT VALID;
ALTER TABLE session_exercises ADD CONSTRAINT chk_session_exercises_target_sets
    CHECK (target_sets IS NULL OR target_sets >= 0) NOT VALID;
ALTER TABLE session_exercises ADD CONSTRAINT chk_session_exercises_target_reps
    CHECK (target_reps IS NULL OR target_reps >= 0) NOT VALID;
ALTER TABLE session_exercises ADD CONSTRAINT chk_session_exercises_target_duration
    CHECK (target_duration_seconds IS NULL OR target_duration_seconds >= 0) NOT VALID;
ALTER TABLE session_exercises ADD CONSTRAINT chk_session_exercises_target_rest
    CHECK (target_rest_seconds IS NULL OR target_rest_seconds >= 0) NOT VALID;
ALTER TABLE routine_exercises ADD CONSTRAINT chk_routine_exercises_target_sets
    CHECK (target_sets IS NULL OR target_sets >= 0) NOT VALID;
ALTER TABLE routine_exercises ADD CONSTRAINT chk_routine_exercises_target_rest
    CHECK (target_rest_seconds IS NULL OR target_rest_seconds >= 0) NOT VALID;

DO $$
DECLARE
    candidate record;
    violating_rows bigint;
BEGIN
    FOR candidate IN
        SELECT * FROM (VALUES
            ('workout_sessions', 'duration_seconds', 'chk_sessions_duration'),
            ('exercise_sets', 'reps', 'chk_sets_reps'),
            ('exercise_sets', 'duration_seconds', 'chk_sets_duration'),
            ('exercise_sets', 'distance_km', 'chk_sets_distance'),
            ('exercise_sets', 'rpm', 'chk_sets_rpm'),
            ('exercise_sets', 'rest_seconds', 'chk_sets_rest'),
            ('session_exercises', 'target_sets', 'chk_session_exercises_target_sets'),
            ('session_exercises', 'target_reps', 'chk_session_exercises_target_reps'),
            ('session_exercises', 'target_duration_seconds', 'chk_session_exercises_target_duration'),
            ('session_exercises', 'target_rest_seconds', 'chk_session_exercises_target_rest'),
            ('routine_exercises', 'target_sets', 'chk_routine_exercises_target_sets'),
            ('routine_exercises', 'target_rest_seconds', 'chk_routine_exercises_target_rest')
        ) AS checks(table_name, column_name, constraint_name)
    LOOP
        EXECUTE format('SELECT count(*) FROM %I WHERE %I < 0',
            candidate.table_name, candidate.column_name) INTO violating_rows;
        IF violating_rows = 0 THEN
            EXECUTE format('ALTER TABLE %I VALIDATE CONSTRAINT %I',
                candidate.table_name, candidate.constraint_name);
        ELSE
            RAISE WARNING 'Constraint % remains NOT VALID: % violating rows',
                candidate.constraint_name, violating_rows;
        END IF;
    END LOOP;
END $$;
