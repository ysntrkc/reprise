-- Hibernate seeds @Version at 0 and always writes the column explicitly, so the DEFAULT 1
-- declared in V2-V5 never applied to rows created through the application — but it did apply
-- to seed scripts and manual inserts, which then started one version ahead of every
-- application-created row and handed the client a spurious 409 on its first edit.
-- Versions start at 0 everywhere; the default now says so.

ALTER TABLE exercises         ALTER COLUMN version SET DEFAULT 0;
ALTER TABLE routines          ALTER COLUMN version SET DEFAULT 0;
ALTER TABLE routine_exercises ALTER COLUMN version SET DEFAULT 0;
ALTER TABLE workout_sessions  ALTER COLUMN version SET DEFAULT 0;
ALTER TABLE session_exercises ALTER COLUMN version SET DEFAULT 0;
ALTER TABLE exercise_sets     ALTER COLUMN version SET DEFAULT 0;
ALTER TABLE body_measurements ALTER COLUMN version SET DEFAULT 0;
ALTER TABLE symptom_entries   ALTER COLUMN version SET DEFAULT 0;
