-- Sub-project 8b: a place may optionally describe its equipment.
--
-- mode is stored rather than derived from `equipment IS NOT NULL` because screen 08 renders three
-- states, not two: "nothing entered" with inferred lines, "described" with an Edit link, and a
-- described place whose entries happen to be empty. The third is not reachable from a nullness
-- check. See docs/superpowers/specs/2026-09-09-inference-design.md §8.
--
-- A CHECK here, where `name` has none, is deliberate: mode is a closed set the client switches on,
-- and an unknown value would send the UI down neither branch. `name` is free text.
ALTER TABLE places
    ADD COLUMN mode      varchar(10) NOT NULL DEFAULT 'INFERRED',
    ADD COLUMN equipment jsonb;

ALTER TABLE places ADD CONSTRAINT chk_places_mode
    CHECK (mode IN ('INFERRED', 'DESCRIBED'));
