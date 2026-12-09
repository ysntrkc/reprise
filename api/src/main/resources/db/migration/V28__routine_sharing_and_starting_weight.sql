-- Sub-project 47: routine sharing (F-18) and a routine entry's starting weight (F-04).
-- routine_shares has never been written by any route, so widening share_token loses nothing.
ALTER TABLE routine_exercises
    ADD COLUMN target_weight_kg numeric(6,2),
    ADD CONSTRAINT chk_routine_exercises_target_weight
        CHECK (target_weight_kg IS NULL OR target_weight_kg >= 0);

ALTER TABLE routine_shares
    ALTER COLUMN share_token TYPE char(64),
    ADD COLUMN reusable      boolean NOT NULL DEFAULT false,
    ADD COLUMN link_share_id uuid,
    ADD CONSTRAINT fk_routine_shares_link
        FOREIGN KEY (link_share_id) REFERENCES routine_shares (id);
CREATE INDEX idx_routine_shares_link ON routine_shares (link_share_id);
