package com.reprise.routine;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.exercise.ExerciseVisibility;

/**
 * The query behind the cross-user rule, against real rows. {@code
 * RoutineExerciseResolverVisibilityTest} mocks the port and therefore proves the resolver's
 * branching and nothing about the {@code WHERE} clause; a wrong predicate there is invisible to it
 * and returns a stranger's exercise to whoever asks.
 */
class RoutineExerciseVisibilityIT extends AbstractIntegrationTest {

  @Autowired private ExerciseVisibility exerciseVisibility;
  @Autowired private JdbcTemplate jdbc;

  // Copied from CustomExerciseIT:604, with only the probe's display name changed —
  // AbstractIntegrationTest supplies neither jdbc nor this helper, and lifting it into a shared
  // fixture waits on a forcing change, not to be done here. See RoutineMappingIT. This is the
  // nineteenth file in api/src/test to declare it.
  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Routine Visibility Probe");
    return id;
  }

  /**
   * Inserts straight through jdbc: this test is about the query, not about the write path.
   *
   * <p>{@code source} follows the owner, because {@code chk_exercises_source} admits only {@code
   * FREE_EXERCISE_DB} and {@code USER} — an owned row is a {@code USER} row and a global one comes
   * from the feed.
   */
  private UUID insertExercise(UUID ownerId, String name, boolean deleted) {
    UUID id = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO exercises (id, owner_id, name, name_normalized, primary_muscles,
                               secondary_muscles, image_paths, source, deleted_at,
                               created_at, updated_at)
        VALUES (?, ?, ?, ?, '{}', '{}', '{}', ?, ?, now(), now())
        """,
        id,
        ownerId,
        name,
        name.toLowerCase(Locale.ROOT),
        ownerId == null ? "FREE_EXERCISE_DB" : "USER",
        deleted ? Timestamp.from(Instant.parse("2026-08-01T00:00:00Z")) : null);
    return id;
  }

  @Test
  void should_excludeAStrangersExerciseAndATombstone_when_visibilityIsResolved() {
    // given
    UUID caller = insertUser("routines-vis-caller@example.com");
    UUID stranger = insertUser("routines-vis-stranger@example.com");
    UUID globalRow = insertExercise(null, "Global Squat", false);
    UUID own = insertExercise(caller, "My Lift", false);
    UUID strangers = insertExercise(stranger, "Their Lift", false);
    UUID ownTombstoned = insertExercise(caller, "Old Lift", true);

    // when
    Set<UUID> visible =
        exerciseVisibility.visibleIds(caller, List.of(globalRow, own, strangers, ownTombstoned));

    // then
    assertThat(visible).containsExactlyInAnyOrder(globalRow, own);
  }

  /**
   * An id naming no row at all is absent rather than an error, so the resolver refuses it by the
   * same path as a stranger's — the caller cannot tell the two apart, which is the point.
   */
  @Test
  void should_returnNothing_when_theIdNamesNoRow() {
    // given
    UUID caller = insertUser("routines-vis-unknown@example.com");

    // when
    Set<UUID> visible = exerciseVisibility.visibleIds(caller, List.of(UuidV7.generate()));

    // then
    assertThat(visible).isEmpty();
  }

  /**
   * The resolver never asks about an empty list, but this port is the seam sub-project 2b will use
   * for {@code session_exercises}, so the empty case is pinned rather than left to be discovered.
   *
   * <p>Named for what it can observe. An earlier name claimed the call issues no query, which this
   * test cannot see from out here — it holds the port, not the statement log. The early return in
   * {@code ExerciseVisibilityService} that skips the query is an optimisation and nothing more:
   * removing it leaves this green, because Hibernate renders the empty list as {@code where 1=0}
   * rather than an empty {@code IN ()}.
   */
  @Test
  void should_returnNothing_when_noIdsAreAsked() {
    // given
    UUID caller = insertUser("routines-vis-empty@example.com");

    // when / then
    assertThat(exerciseVisibility.visibleIds(caller, List.of())).isEmpty();
  }
}
