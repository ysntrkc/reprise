package com.reprise.fixture;

import java.math.BigDecimal;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * A set row {@link ExerciseFixture#fullSet} has already committed, with a fluent way to fill in the
 * columns it leaves at their defaults — {@code set_type}, {@code reps_label}, {@code per_side},
 * {@code duration_seconds}, {@code distance_km}, {@code rpm}, {@code rir}/{@code rpe} and {@code
 * rest_seconds}, {@code is_completed}, {@code note}.
 *
 * <p>{@code rir} and {@code rpe} are mutually exclusive at the database level ({@code
 * chk_sets_effort_scale}), so a caller sets at most one of {@link #withRir} and {@link #withRpe}
 * per set — never both on the same row.
 */
public final class SetFixture {

  private final JdbcTemplate jdbc;
  private final UUID id;

  SetFixture(JdbcTemplate jdbc, UUID id) {
    this.jdbc = jdbc;
    this.id = id;
  }

  public UUID id() {
    return id;
  }

  public SetFixture withType(String setType) {
    return update("set_type", setType);
  }

  public SetFixture withRepsLabel(String repsLabel) {
    return update("reps_label", repsLabel);
  }

  public SetFixture withPerSide(boolean perSide) {
    return update("per_side", perSide);
  }

  public SetFixture withDurationSeconds(int seconds) {
    return update("duration_seconds", seconds);
  }

  public SetFixture withDistanceKm(String distanceKm) {
    return update("distance_km", new BigDecimal(distanceKm));
  }

  public SetFixture withRpm(int rpm) {
    return update("rpm", (short) rpm);
  }

  public SetFixture withRir(String rir) {
    return update("rir", new BigDecimal(rir));
  }

  public SetFixture withRpe(String rpe) {
    return update("rpe", new BigDecimal(rpe));
  }

  public SetFixture withRestSeconds(int restSeconds) {
    return update("rest_seconds", (short) restSeconds);
  }

  public SetFixture withCompleted(boolean completed) {
    return update("is_completed", completed);
  }

  public SetFixture withNote(String note) {
    return update("note", note);
  }

  private SetFixture update(String column, Object value) {
    jdbc.update("UPDATE exercise_sets SET " + column + " = ? WHERE id = ?", value, id);
    return this;
  }
}
