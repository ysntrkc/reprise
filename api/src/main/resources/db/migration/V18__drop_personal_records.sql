-- Sub-project 9: personal records are derived on read, not stored.
--
-- V6 created this table and CLAUDE.md documented SessionCompletedEvent recalculating into it.
-- Neither was ever built: no Java has ever referenced this table, so it is empty in every
-- environment and this drop loses no data.
--
-- Why derive instead: a stored record needs an invalidation path for session completion AND for
-- every later edit or soft-delete of an old session, and a missed path leaves a wrong number that
-- survives silently. A derived value cannot drift. Reasoning in full:
-- docs/superpowers/specs/2026-09-11-progression-analysis-design.md §2 (R2).
--
-- The unique index idx_pr_user_exercise and the foreign keys to users, exercises and
-- workout_sessions are dropped with the table, as are V10's indexes on its foreign-key columns.
-- V6 and V10 are released and are not edited; migrations are append-only.

DROP TABLE personal_records;
