package com.reprise.session;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * A Spring Data interface projection over the native query behind {@code
 * SessionReader.eligibleSets}.
 *
 * <p>The query's aliases are <b>double-quoted</b> for the reason {@code LastSessionRow} records:
 * Postgres folds an unquoted alias to lower case, so {@code AS exerciseId} would arrive as {@code
 * exerciseid} and the projection would bind nothing.
 */
interface SetRow {

  UUID getExerciseId();

  UUID getSessionId();

  LocalDate getPerformedOn();

  String getSetType();

  Short getReps();

  BigDecimal getWeightKg();

  boolean getPerSide();

  Integer getDurationSeconds();

  BigDecimal getDistanceKm();

  Short getSetIndex();
}
