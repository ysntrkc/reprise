package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.session.dto.response.SummarySet;

class SummaryReadsIT extends AbstractIntegrationTest {

  private static final LocalDate FROM = LocalDate.of(2026, 9, 1);
  private static final LocalDate TO = LocalDate.of(2026, 9, 30);
  private static final Timestamp TOMBSTONE = Timestamp.from(Instant.parse("2026-09-30T12:00:00Z"));

  @Autowired private SessionReader sessions;
  @Autowired private JdbcTemplate jdbc;

  @BeforeEach
  @AfterEach
  void cleanUp() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_returnEveryCompletedLiveSetIncludingUnkeyedEntries_when_summarySetsRead() {
    // Given
    SummaryFixture data = seedSummary();

    // When
    List<SummarySet> rows = sessions.summarySets(data.userId(), FROM, TO);

    // Then
    assertThat(rows)
        .containsExactly(
            new SummarySet(data.sessionId(), data.exerciseId(), "STRENGTH", "WORKING"),
            new SummarySet(data.sessionId(), data.exerciseId(), "STRENGTH", "WARMUP"),
            new SummarySet(data.sessionId(), data.exerciseId(), "CARDIO", "WORKING"),
            new SummarySet(data.sessionId(), null, "STRENGTH", "WORKING"));
  }

  @Test
  void should_returnOneDatePerCompletedLiveSession_when_completedSessionDatesRead() {
    // Given
    SummaryFixture data = seedSummary();

    // When
    List<LocalDate> dates = sessions.completedSessionDates(data.userId(), FROM, TO);

    // Then: includes the empty session and both range boundaries, in date order.
    assertThat(dates).containsExactly(FROM, TO);
  }

  @Test
  void should_excludeTombstonedEntry_when_summarySetsRead() {
    // Given
    SummaryFixture data = seedSummary();
    UUID entry = insertEntry(data.sessionId(), data.exerciseId(), 3, "HOLD", true);
    insertSet(entry, 0, "WORKING", true, false);

    // When
    List<SummarySet> rows = sessions.summarySets(data.userId(), FROM, TO);

    // Then
    assertThat(rows)
        .containsExactly(
            new SummarySet(data.sessionId(), data.exerciseId(), "STRENGTH", "WORKING"),
            new SummarySet(data.sessionId(), data.exerciseId(), "STRENGTH", "WARMUP"),
            new SummarySet(data.sessionId(), data.exerciseId(), "CARDIO", "WORKING"),
            new SummarySet(data.sessionId(), null, "STRENGTH", "WORKING"));
  }

  @Test
  void should_preserveRepeatedDates_when_completedSessionsShareADay() {
    // Given
    SummaryFixture data = seedSummary();
    insertSession(data.userId(), FROM, "COMPLETED", false);

    // When
    List<LocalDate> dates = sessions.completedSessionDates(data.userId(), FROM, TO);

    // Then: one element per session, rather than distinct dates.
    assertThat(dates).containsExactly(FROM, FROM, TO);
  }

  private SummaryFixture seedSummary() {
    UUID user = insertUser("summary-a");
    UUID other = insertUser("summary-b");
    UUID exercise = insertExercise(user);
    // Insert the empty session first to distinguish date order from insertion order.
    insertSession(user, TO, "COMPLETED", false);
    UUID session = insertSession(user, FROM, "COMPLETED", false);
    UUID strength = insertEntry(session, exercise, 0, "STRENGTH", false);
    insertSet(strength, 0, "WORKING", true, false);
    insertSet(strength, 1, "WARMUP", true, false);
    insertSet(strength, 2, "WORKING", false, false);
    insertSet(strength, 3, "WORKING", true, true);
    insertSet(insertEntry(session, exercise, 1, "CARDIO", false), 0, "WORKING", true, false);
    insertSet(insertEntry(session, null, 2, "STRENGTH", false), 0, "WORKING", true, false);
    seedExcludedSession(user, exercise, FROM.plusDays(1), "DRAFT", false);
    seedExcludedSession(user, exercise, FROM.plusDays(2), "COMPLETED", true);
    seedExcludedSession(user, exercise, LocalDate.of(2026, 10, 1), "COMPLETED", false);
    seedExcludedSession(user, exercise, FROM.minusDays(1), "COMPLETED", false);
    seedExcludedSession(other, exercise, FROM.plusDays(3), "COMPLETED", false);
    return new SummaryFixture(user, session, exercise);
  }

  private void seedExcludedSession(
      UUID user, UUID exercise, LocalDate on, String status, boolean tombstoned) {
    UUID session = insertSession(user, on, status, tombstoned);
    insertSet(insertEntry(session, exercise, 0, "STRENGTH", false), 0, "WORKING", true, false);
  }

  private UUID insertUser(String local) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        uniqueEmail(local),
        "$2a$12$notarealhash",
        "Summary Probe");
    return id;
  }

  private UUID insertExercise(UUID owner) {
    UUID id = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO exercises (id, owner_id, name, name_normalized, source, version)
        VALUES (?, ?, 'Summary exercise', 'summary exercise', 'USER', 0)
        """,
        id,
        owner);
    return id;
  }

  private UUID insertSession(UUID user, LocalDate on, String status, boolean tombstoned) {
    UUID id = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO workout_sessions
            (id, user_id, performed_on, status, completed_at, deleted_at, version)
        VALUES (?, ?, ?, ?, ?, ?, 0)
        """,
        id,
        user,
        on,
        status,
        "COMPLETED".equals(status) ? Timestamp.valueOf(on.atStartOfDay()) : null,
        tombstoned ? TOMBSTONE : null);
    return id;
  }

  private UUID insertEntry(
      UUID session, UUID exercise, int order, String kind, boolean tombstoned) {
    UUID id = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO session_exercises
            (id, session_id, exercise_id, custom_name, order_index, kind, deleted_at, version)
        VALUES (?, ?, ?, ?, ?, ?, ?, 0)
        """,
        id,
        session,
        exercise,
        exercise == null ? "Sled" : null,
        order,
        kind,
        tombstoned ? TOMBSTONE : null);
    return id;
  }

  private void insertSet(
      UUID entry, int index, String type, boolean completed, boolean tombstoned) {
    jdbc.update(
        """
        INSERT INTO exercise_sets
            (id, session_exercise_id, set_index, set_type, is_completed, deleted_at, version)
        VALUES (?, ?, ?, ?, ?, ?, 0)
        """,
        UuidV7.generate(),
        entry,
        index,
        type,
        completed,
        tombstoned ? TOMBSTONE : null);
  }

  private record SummaryFixture(UUID userId, UUID sessionId, UUID exerciseId) {}
}
