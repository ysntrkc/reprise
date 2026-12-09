package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;

@Transactional
class SessionOwnershipIncludingDeletedIT extends AbstractIntegrationTest {

  @Autowired private SessionReader reader;
  @Autowired private SessionHistoryReader history;
  @Autowired private JdbcTemplate jdbc;

  @Test
  void should_includeOwnTombstonesButExcludeForeignAndAbsentSessions_when_checkingOwnership() {
    // Given: two real owners, with one live and one tombstoned session for the caller.
    UUID caller = fixture.user().id();
    UUID other = fixture.user().id();
    UUID live = fixture.session(caller, LocalDate.of(2020, 4, 5)).id();
    UUID tombstoned = fixture.session(caller, LocalDate.of(2020, 4, 4)).id();
    UUID foreign = fixture.session(other, LocalDate.of(2020, 4, 5)).id();
    UUID absent = UuidV7.generate();
    jdbc.update(
        "UPDATE workout_sessions SET deleted_at = ? WHERE id = ?",
        Timestamp.from(Instant.parse("2020-04-06T00:00:00Z")),
        tombstoned);

    // When/Then
    assertThat(reader.ownsIncludingDeleted(caller, live)).isTrue();
    assertThat(reader.ownsIncludingDeleted(caller, tombstoned)).isTrue();
    assertThat(reader.ownsIncludingDeleted(caller, foreign)).isFalse();
    assertThat(reader.ownsIncludingDeleted(caller, absent)).isFalse();
  }

  @Test
  void should_excludeForeignHistoricalLinks_when_twoUsersExist() {
    // Given
    UUID a = fixture.user().id();
    UUID b = fixture.user().id();

    UUID aLive = fixture.session(a, LocalDate.parse("2026-09-10")).id();
    UUID aDeleted = fixture.session(a, LocalDate.parse("2026-09-02")).id();
    UUID bSession = fixture.session(b, LocalDate.parse("2026-09-02")).id();
    UUID bDeleted = fixture.session(b, LocalDate.parse("2026-09-04")).id();
    UUID absent = UuidV7.generate();

    jdbc.update(
        "UPDATE workout_sessions SET deleted_at = ? WHERE id = ?",
        Timestamp.from(Instant.parse("2026-09-20T12:00:00Z")),
        aDeleted);
    jdbc.update(
        "UPDATE workout_sessions SET deleted_at = ? WHERE id = ?",
        Timestamp.from(Instant.parse("2026-09-20T12:00:00Z")),
        bDeleted);

    UUID aExercise = insertExercise(a, "A exercise", false);
    UUID aDeletedExercise = insertExercise(a, "A deleted", true);
    UUID bExercise = insertExercise(b, "B exercise", false);
    UUID bDeletedExercise = insertExercise(b, "B deleted", true);
    UUID globalLive = insertExercise(null, "Global live", false);
    UUID globalDeleted = insertExercise(null, "Global deleted", true);

    UUID bIssue = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO symptom_issues (id, user_id, title_encrypted, body_region, opened_on)
        VALUES (?, ?, ?, 'CHEST', '2026-09-01')
        """,
        bIssue,
        b,
        new byte[] {1, 2, 3});
    UUID bEntry = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO symptom_entries (
            id, user_id, occurred_on, body_region, severity,
            description_encrypted, related_session_id, related_exercise_id, issue_id)
        VALUES (?, ?, '2026-09-10', 'CHEST', 3, ?, ?, ?, ?)
        """,
        bEntry,
        b,
        new byte[] {1, 2, 3},
        bSession,
        bExercise,
        bIssue);

    // When / Then: tombstones remain historically nameable, foreign ids reveal nothing.
    assertThat(history.performedOnIncludingDeleted(a, Set.of(aLive, aDeleted, bSession)))
        .containsEntry(aDeleted, LocalDate.parse("2026-09-02"))
        .doesNotContainKey(bSession);
    assertThat(history.deletedSessionIds(a, Set.of(aLive, aDeleted, bSession)))
        .containsExactly(aDeleted);
    assertThat(history.performedOnIncludingDeleted(a, Set.of())).isEmpty();
    assertThat(history.deletedSessionIds(a, Set.of())).isEmpty();

    assertThat(
            history.performedOnIncludingDeleted(
                a, Set.of(aLive, aDeleted, bSession, bDeleted, absent)))
        .containsEntry(aLive, LocalDate.parse("2026-09-10"))
        .containsEntry(aDeleted, LocalDate.parse("2026-09-02"))
        .doesNotContainKey(bSession)
        .doesNotContainKey(bDeleted)
        .doesNotContainKey(absent);
    assertThat(history.deletedSessionIds(a, Set.of(aLive, aDeleted, bSession, bDeleted, absent)))
        .containsExactly(aDeleted);
  }

  private UUID insertExercise(UUID ownerId, String name, boolean deleted) {
    UUID id = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO exercises
            (id, owner_id, name, name_normalized, source, deleted_at)
        VALUES (?, ?, ?, ?, ?, ?)
        """,
        id,
        ownerId,
        name,
        name.toLowerCase(Locale.ROOT),
        ownerId == null ? "FREE_EXERCISE_DB" : "USER",
        deleted ? Timestamp.from(Instant.parse("2026-09-20T12:00:00Z")) : null);
    return id;
  }
}
