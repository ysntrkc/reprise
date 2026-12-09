-- A second catalogue feed (sub-project 15). Uniqueness moves from external_id to
-- (source, external_id): two feeds may share an upstream key. deleted_at is still ignored, so a
-- tombstoned row stays the key its feed entry maps to and a returning entry is undeleted.
ALTER TABLE exercises DROP CONSTRAINT chk_exercises_source;
ALTER TABLE exercises ADD CONSTRAINT chk_exercises_source
    CHECK (source IN ('FREE_EXERCISE_DB','WGER','USER'));

DROP INDEX idx_exercises_external;
CREATE UNIQUE INDEX idx_exercises_source_external ON exercises (source, external_id)
    WHERE external_id IS NOT NULL;

-- Attribution for licensed catalogue text. NULL on free-exercise-db (public domain, implied by
-- source) and on a user's own exercise.
ALTER TABLE exercises
    ADD COLUMN license_code   varchar(20),
    ADD COLUMN license_author text,
    ADD COLUMN source_url     varchar(200),
    ADD CONSTRAINT chk_exercises_license_code
        CHECK (license_code IS NULL OR license_code IN ('CC-BY-SA-3.0','CC-BY-SA-4.0','CC0-1.0'));
