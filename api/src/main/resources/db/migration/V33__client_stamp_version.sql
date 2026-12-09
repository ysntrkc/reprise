ALTER TABLE workout_sessions ADD COLUMN client_stamp_version integer;
ALTER TABLE routines ADD COLUMN client_stamp_version integer;
ALTER TABLE places ADD COLUMN client_stamp_version integer;
ALTER TABLE symptom_entries ADD COLUMN client_stamp_version integer;
ALTER TABLE symptom_issues ADD COLUMN client_stamp_version integer;
