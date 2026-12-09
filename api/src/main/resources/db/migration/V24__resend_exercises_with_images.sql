-- ExerciseDetailResponse now carries imagePaths (sub-project 23). The change feed selects by
-- updated_at and the PWA keeps a pulled row only when its version is higher (web/src/db/sync.ts),
-- so both move, or phones that already mirror the catalogue would never see the new field.
-- EXERCISE is pull-only (SyncEntityType.EXERCISE, pushable = false): no offline edit can conflict.
UPDATE exercises
   SET updated_at = now(),
       version    = version + 1
 WHERE source = 'FREE_EXERCISE_DB'
   AND deleted_at IS NULL
   AND image_paths <> '{}';
