package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;

/**
 * The three rulings of the design's §2.2, against real rows. Each test here fails for a different
 * reason if the query is written the obvious way instead of the specified way.
 *
 * <p>{@code @Transactional}, matching {@code SessionRepositoryIT} and {@code SessionMappingIT} in
 * this package: this class inserts real rows into {@code users} through {@link
 * #insertUser(String)}, and one Postgres container serves every IT class in a run. The rollback
 * this annotation buys keeps the shared container clean of this class's fixtures once each test
 * method ends.
 */
@Transactional
class LastValuesQueryIT extends AbstractIntegrationTest {

  // Arbitrary constant used in tombstone helpers; the exact date does not matter, so we avoid
  // reading the system clock (constraint 9: inject java.time.Clock instead).
  private static final LocalDate TOMBSTONED_AT = LocalDate.of(2026, 8, 20);

  @Autowired private WorkoutSessionRepository workoutSessionRepository;
  @Autowired private JdbcTemplate jdbc;

  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Last Values Probe");
    return id;
  }

  private UUID insertExercise(String name) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO exercises (id, name, name_normalized, source, version) "
            + "VALUES (?, ?, ?, 'USER', 0)",
        id,
        name,
        name.toLowerCase());
    return id;
  }

  private UUID insertSession(UUID userId, LocalDate performedOn, String status, UUID id) {
    return insertSession(userId, performedOn, status, id, false);
  }

  private UUID insertSession(
      UUID userId, LocalDate performedOn, String status, UUID id, boolean tombstoned) {
    jdbc.update(
        "INSERT INTO workout_sessions "
            + "(id, user_id, performed_on, status, completed_at, deleted_at, version) "
            + "VALUES (?, ?, ?, ?, ?, ?, 0)",
        id,
        userId,
        performedOn,
        status,
        "COMPLETED".equals(status) ? java.sql.Timestamp.valueOf(performedOn.atStartOfDay()) : null,
        tombstoned ? java.sql.Timestamp.valueOf(TOMBSTONED_AT.atStartOfDay()) : null);
    return id;
  }

  private void insertEntry(UUID sessionId, UUID exerciseId, boolean tombstoned) {
    jdbc.update(
        "INSERT INTO session_exercises "
            + "(id, session_id, exercise_id, order_index, kind, deleted_at, version) "
            + "VALUES (?, ?, ?, 0, 'STRENGTH', ?, 0)",
        UuidV7.generate(),
        sessionId,
        exerciseId,
        tombstoned ? java.sql.Timestamp.valueOf(TOMBSTONED_AT.atStartOfDay()) : null);
  }

  @Test
  void should_ignoreADraft_when_aCompletedSessionIsOlder() {
    // given — the draft is more recent, and must still lose
    UUID user = insertUser("lv-draft@example.com");
    UUID exercise = insertExercise("Bench Press LV Draft");
    UUID older = insertSession(user, LocalDate.of(2026, 8, 1), "COMPLETED", UuidV7.generate());
    UUID newerDraft = insertSession(user, LocalDate.of(2026, 8, 10), "DRAFT", UuidV7.generate());
    insertEntry(older, exercise, false);
    insertEntry(newerDraft, exercise, false);

    // when
    List<LastSessionRow> rows =
        workoutSessionRepository.findLastCompletedPerExercise(user, List.of(exercise));

    // then
    assertThat(rows)
        .singleElement()
        .satisfies(
            row -> {
              assertThat(row.getSessionId()).isEqualTo(older);
              assertThat(row.getPerformedOn()).isEqualTo(LocalDate.of(2026, 8, 1));
            });
  }

  @Test
  void should_breakATieByIdDescending_when_twoCompletedSessionsShareADate() {
    // given
    UUID user = insertUser("lv-tie@example.com");
    UUID exercise = insertExercise("Squat LV Tie");
    UUID lower = UUID.fromString("018f5b10-0000-7000-8000-00000000000a");
    UUID higher = UUID.fromString("018f5b10-0000-7000-8000-00000000000b");
    LocalDate sameDay = LocalDate.of(2026, 8, 5);
    insertSession(user, sameDay, "COMPLETED", lower);
    insertSession(user, sameDay, "COMPLETED", higher);
    insertEntry(lower, exercise, false);
    insertEntry(higher, exercise, false);

    // when
    List<LastSessionRow> rows =
        workoutSessionRepository.findLastCompletedPerExercise(user, List.of(exercise));

    // then
    assertThat(rows)
        .singleElement()
        .satisfies(row -> assertThat(row.getSessionId()).isEqualTo(higher));
  }

  @Test
  void should_ignoreATombstonedEntry_when_itIsTheOnlyOneInTheNewerSession() {
    // given
    UUID user = insertUser("lv-tombstone@example.com");
    UUID exercise = insertExercise("Row LV Tombstone");
    UUID older = insertSession(user, LocalDate.of(2026, 8, 1), "COMPLETED", UuidV7.generate());
    UUID newer = insertSession(user, LocalDate.of(2026, 8, 9), "COMPLETED", UuidV7.generate());
    insertEntry(older, exercise, false);
    insertEntry(newer, exercise, true);

    // when
    List<LastSessionRow> rows =
        workoutSessionRepository.findLastCompletedPerExercise(user, List.of(exercise));

    // then
    assertThat(rows)
        .singleElement()
        .satisfies(row -> assertThat(row.getSessionId()).isEqualTo(older));
  }

  @Test
  void should_ignoreATombstonedSession_when_anOlderLiveSessionExists() {
    // given — the newer session is tombstoned, the older live one must win despite losing the
    // date comparison outright
    UUID user = insertUser("lv-session-tombstone@example.com");
    UUID exercise = insertExercise("Deadlift LV Session Tombstone");
    UUID older = insertSession(user, LocalDate.of(2026, 8, 1), "COMPLETED", UuidV7.generate());
    UUID newerTombstoned =
        insertSession(user, LocalDate.of(2026, 8, 9), "COMPLETED", UuidV7.generate(), true);
    insertEntry(older, exercise, false);
    insertEntry(newerTombstoned, exercise, false);

    // when
    List<LastSessionRow> rows =
        workoutSessionRepository.findLastCompletedPerExercise(user, List.of(exercise));

    // then
    assertThat(rows)
        .singleElement()
        .satisfies(row -> assertThat(row.getSessionId()).isEqualTo(older));
  }

  @Test
  void should_returnNothing_when_theSessionBelongsToAnotherUser() {
    // given
    UUID owner = insertUser("lv-owner@example.com");
    UUID stranger = insertUser("lv-stranger@example.com");
    UUID exercise = insertExercise("Curl LV Owner");
    UUID session = insertSession(owner, LocalDate.of(2026, 8, 3), "COMPLETED", UuidV7.generate());
    insertEntry(session, exercise, false);

    // when
    List<LastSessionRow> rows =
        workoutSessionRepository.findLastCompletedPerExercise(stranger, List.of(exercise));

    // then
    assertThat(rows).isEmpty();
  }

  @Test
  void should_answerPerExercise_when_severalAreAsked() {
    // given
    UUID user = insertUser("lv-multi@example.com");
    UUID first = insertExercise("Press LV Multi");
    UUID second = insertExercise("Deadlift LV Multi");
    UUID early = insertSession(user, LocalDate.of(2026, 8, 2), "COMPLETED", UuidV7.generate());
    UUID late = insertSession(user, LocalDate.of(2026, 8, 8), "COMPLETED", UuidV7.generate());
    insertEntry(early, first, false);
    insertEntry(late, second, false);

    // when
    List<LastSessionRow> rows =
        workoutSessionRepository.findLastCompletedPerExercise(user, List.of(first, second));

    // then
    assertThat(rows).hasSize(2);
    assertThat(rows)
        .extracting(LastSessionRow::getExerciseId)
        .containsExactlyInAnyOrder(first, second);
  }
}
