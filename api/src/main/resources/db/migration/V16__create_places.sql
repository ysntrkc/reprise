-- Places become a user-owned entity: the three values `place` has held since V3 are now three
-- renameable rows. See docs/superpowers/specs/2026-09-05-places-design.md.
--
-- version DEFAULT 0, not 1: Hibernate seeds @Version at 0 and writes the column explicitly, so a
-- DEFAULT of 1 applies only to rows created outside the application — which then sit one version
-- ahead of every application-created row and hand the client a spurious 409 on its first edit.
-- V9 corrected every table that got this wrong; this one is born correct.
CREATE TABLE places (
    id                 uuid          PRIMARY KEY,
    owner_id           uuid          NOT NULL,
    name               varchar(60)   NOT NULL,
    is_archived        boolean       NOT NULL DEFAULT false,
    version            integer       NOT NULL DEFAULT 0,
    deleted_at         timestamptz,
    client_updated_at  timestamptz,
    created_at         timestamptz   NOT NULL DEFAULT now(),
    updated_at         timestamptz   NOT NULL DEFAULT now(),
    CONSTRAINT fk_places_owner FOREIGN KEY (owner_id) REFERENCES users (id)
);

-- Deliberately NOT unique on (owner_id, name). A unique index on a syncable table turns a
-- duplicate into a push failure, which the outbox dead-letters — and two devices creating the
-- same place offline is the exact scenario this application exists for. The UI warns; the
-- database does not refuse. Design spec §3.
CREATE INDEX idx_places_owner ON places (owner_id, is_archived);

ALTER TABLE routines         ADD COLUMN place_id uuid;
ALTER TABLE workout_sessions ADD COLUMN place_id uuid;

ALTER TABLE routines
    ADD CONSTRAINT fk_routines_place FOREIGN KEY (place_id) REFERENCES places (id);
ALTER TABLE workout_sessions
    ADD CONSTRAINT fk_sessions_place FOREIGN KEY (place_id) REFERENCES places (id);

CREATE INDEX idx_routines_place ON routines (place_id);
CREATE INDEX idx_sessions_place ON workout_sessions (place_id);

-- Three per existing user. A user registering after this migration is seeded by
-- PlaceSeeder instead; the two paths must agree on names, so if you change one, change both.
INSERT INTO places (id, owner_id, name)
SELECT uuidv7(), u.id, seeded.name
FROM users u
CROSS JOIN (VALUES ('Gym'), ('Home'), ('Outdoor')) AS seeded(name);

-- Match by name, which is safe *inside this migration specifically*: the rename feature does
-- not exist until this migration has run, so no seeded row can have been renamed yet.
UPDATE routines r
SET place_id = p.id
FROM places p
WHERE p.owner_id = r.owner_id
  AND r.place IS NOT NULL
  AND p.name = initcap(lower(r.place));

UPDATE workout_sessions s
SET place_id = p.id
FROM places p
WHERE p.owner_id = s.user_id
  AND s.place IS NOT NULL
  AND p.name = initcap(lower(s.place));

-- workout_sessions.place never had a CHECK, so a value outside the three simply does not match
-- above and leaves place_id NULL with its varchar intact. That is the recovery path, not a bug.

-- Last, because until it is gone the rename this whole table exists to allow would fail on
-- every routine row the user owns.
ALTER TABLE routines DROP CONSTRAINT chk_routines_place;
