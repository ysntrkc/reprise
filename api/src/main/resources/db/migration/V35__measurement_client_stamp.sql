-- Body measurements become a sixth offline-mutated root: the client stamp columns V33/V34 gave
-- the other five, and the change-feed index the sync walk orders by.
ALTER TABLE body_measurements ADD COLUMN client_updated_at timestamptz;
ALTER TABLE body_measurements ADD COLUMN client_stamp_version integer;
ALTER TABLE body_measurements ADD COLUMN client_mutation_id uuid;
CREATE INDEX idx_measurements_sync ON body_measurements (user_id, updated_at);
