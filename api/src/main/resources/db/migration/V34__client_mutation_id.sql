ALTER TABLE workout_sessions ADD COLUMN client_mutation_id uuid;
ALTER TABLE routines ADD COLUMN client_mutation_id uuid;
ALTER TABLE places ADD COLUMN client_mutation_id uuid;
ALTER TABLE symptom_entries ADD COLUMN client_mutation_id uuid;
ALTER TABLE symptom_issues ADD COLUMN client_mutation_id uuid;