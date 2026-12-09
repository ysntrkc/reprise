package com.reprise.session;

import java.time.LocalDate;
import java.util.UUID;

/**
 * One exercise and the completed session that most recently contained it — the first of the three
 * queries behind {@code GET /workout-sessions/last-values}.
 *
 * <p>A Spring Data interface projection over a native query. The query's aliases are
 * <b>double-quoted</b>: Postgres folds an unquoted alias to lower case, so {@code AS exerciseId}
 * would arrive as {@code exerciseid} and the projection would bind nothing.
 */
interface LastSessionRow {

  UUID getExerciseId();

  UUID getSessionId();

  LocalDate getPerformedOn();
}
