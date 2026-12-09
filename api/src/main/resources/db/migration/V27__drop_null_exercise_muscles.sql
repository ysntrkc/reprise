-- Removes only NULL members from both exercise muscle arrays, keeping every name and its order, then
-- forbids NULL members. The change feed selects by updated_at and the PWA keeps a pulled row only when
-- its version is higher (web/src/db/sync.ts), so both move on live rows, or phones that mirror them
-- would keep the NULL. Tombstones are cleaned too, since the CHECK validates every row, but keep their
-- version and updated_at: re-sending a long-deleted row through the feed would change nothing a
-- client shows. EXERCISE is pull-only (SyncEntityType.EXERCISE, pushable = false): no offline edit
-- can conflict.
UPDATE exercises
   SET primary_muscles = array_remove(primary_muscles, NULL),
       secondary_muscles = array_remove(secondary_muscles, NULL),
       updated_at = CASE WHEN deleted_at IS NULL THEN now() ELSE updated_at END,
       version = CASE WHEN deleted_at IS NULL THEN version + 1 ELSE version END
 WHERE array_position(primary_muscles, NULL) IS NOT NULL
    OR array_position(secondary_muscles, NULL) IS NOT NULL;

ALTER TABLE exercises
    ADD CONSTRAINT chk_exercises_primary_muscles
        CHECK (array_position(primary_muscles, NULL) IS NULL),
    ADD CONSTRAINT chk_exercises_secondary_muscles
        CHECK (array_position(secondary_muscles, NULL) IS NULL);
