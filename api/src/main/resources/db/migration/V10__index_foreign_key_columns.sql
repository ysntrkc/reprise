-- Every foreign key gets a covering index. The purge pipeline (no ON DELETE CASCADE by
-- design) deletes user data table by table through these keys, and without an index each
-- parent delete is a sequential scan of the child table. body_measurements.user_id was
-- covered only by a partial unique index, which cannot serve tombstoned rows.

CREATE INDEX idx_routines_origin            ON routines (origin_routine_id);
CREATE INDEX idx_routine_exercises_exercise ON routine_exercises (exercise_id);
CREATE INDEX idx_routine_shares_routine     ON routine_shares (routine_id);
CREATE INDEX idx_routine_shares_shared_by   ON routine_shares (shared_by_user_id);
CREATE INDEX idx_sessions_routine           ON workout_sessions (routine_id);
CREATE INDEX idx_measurements_user          ON body_measurements (user_id);
CREATE INDEX idx_symptoms_session           ON symptom_entries (related_session_id);
CREATE INDEX idx_pr_exercise                ON personal_records (exercise_id);
CREATE INDEX idx_pr_session                 ON personal_records (session_id);
