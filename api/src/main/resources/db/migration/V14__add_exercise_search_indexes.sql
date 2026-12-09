-- Search moves from full-text to trigram matching. 'simple' full-text gives no stemming and no
-- substring matching, so a partial word typed into a search box finds nothing; trigram word
-- similarity tolerates both a partial word and a typo, which is what a search box needs.
CREATE EXTENSION IF NOT EXISTS pg_trgm;

-- Dropped rather than kept: nothing reads it once search is trigram-based, and every catalogue
-- import would still pay to maintain it.
DROP INDEX idx_exercises_search;

CREATE INDEX idx_exercises_name_trgm ON exercises USING GIN (name_normalized gin_trgm_ops);

-- One user may not hold two live exercises with the same normalised name. Partial on owner_id
-- because the global catalogue legitimately repeats names across equipment variants, and partial
-- on deleted_at so deleting an exercise frees its name again.
CREATE UNIQUE INDEX idx_exercises_owner_name ON exercises (owner_id, name_normalized)
    WHERE owner_id IS NOT NULL AND deleted_at IS NULL;
