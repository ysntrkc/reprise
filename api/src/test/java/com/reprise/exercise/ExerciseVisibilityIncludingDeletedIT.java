package com.reprise.exercise;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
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
class ExerciseVisibilityIncludingDeletedIT extends AbstractIntegrationTest {

  @Autowired private ExerciseVisibility visibility;
  @Autowired private JdbcTemplate jdbc;

  @Test
  void should_acceptCatalogueAndOwnTombstonesButExcludeForeignAndAbsentExercises() {
    // given: catalogue, own, foreign, and tombstoned rows in PostgreSQL
    UUID caller = fixture.user().id();
    UUID other = fixture.user().id();
    UUID catalogue = insert(null, "Catalogue", false);
    UUID own = insert(caller, "Own", false);
    UUID ownDeleted = insert(caller, "Own deleted", true);
    UUID catalogueDeleted = insert(null, "Catalogue deleted", true);
    UUID foreign = insert(other, "Foreign", false);
    UUID absent = UuidV7.generate();

    // when / then: the new diary-specific question includes historical rows
    assertThat(visibility.isVisibleIncludingDeleted(caller, catalogue)).isTrue();
    assertThat(visibility.isVisibleIncludingDeleted(caller, own)).isTrue();
    assertThat(visibility.isVisibleIncludingDeleted(caller, ownDeleted)).isTrue();
    assertThat(visibility.isVisibleIncludingDeleted(caller, catalogueDeleted)).isTrue();
    assertThat(visibility.isVisibleIncludingDeleted(caller, foreign)).isFalse();
    assertThat(visibility.isVisibleIncludingDeleted(caller, absent)).isFalse();

    // and: the existing live-only caller contract remains unchanged
    assertThat(visibility.visibleIds(caller, List.of(own, ownDeleted))).containsExactly(own);
  }

  @Test
  void should_excludeForeignHistoricalLinks_when_twoUsersExist() {
    // Given
    UUID a = fixture.user().id();
    UUID b = fixture.user().id();

    UUID globalLive = insert(null, "Global live", false);
    UUID globalDeleted = insert(null, "Global deleted", true);
    UUID aExercise = insert(a, "A exercise", false);
    UUID aDeleted = insert(a, "A deleted", true);
    UUID bExercise = insert(b, "B exercise", false);
    UUID bDeleted = insert(b, "B deleted", true);
    UUID absent = UuidV7.generate();

    UUID aLiveSession = fixture.session(a, LocalDate.parse("2026-09-10")).id();
    UUID aDeletedSession = fixture.session(a, LocalDate.parse("2026-09-02")).id();
    UUID bSession = fixture.session(b, LocalDate.parse("2026-09-02")).id();
    UUID bDeletedSession = fixture.session(b, LocalDate.parse("2026-09-04")).id();

    jdbc.update(
        "UPDATE workout_sessions SET deleted_at = ? WHERE id = ?",
        Timestamp.from(Instant.parse("2026-09-20T12:00:00Z")),
        aDeletedSession);
    jdbc.update(
        "UPDATE workout_sessions SET deleted_at = ? WHERE id = ?",
        Timestamp.from(Instant.parse("2026-09-20T12:00:00Z")),
        bDeletedSession);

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
    assertThat(visibility.namesIncludingDeleted(a, Set.of(globalDeleted, aExercise, bExercise)))
        .containsEntry(globalDeleted, "Global deleted")
        .containsEntry(aExercise, "A exercise")
        .doesNotContainKey(bExercise);
    assertThat(visibility.namesIncludingDeleted(a, Set.of())).isEmpty();

    assertThat(
            visibility.namesIncludingDeleted(
                a,
                Set.of(
                    globalLive, globalDeleted, aExercise, aDeleted, bExercise, bDeleted, absent)))
        .containsEntry(globalLive, "Global live")
        .containsEntry(globalDeleted, "Global deleted")
        .containsEntry(aExercise, "A exercise")
        .containsEntry(aDeleted, "A deleted")
        .doesNotContainKey(bExercise)
        .doesNotContainKey(bDeleted)
        .doesNotContainKey(absent);
  }

  private UUID insert(UUID ownerId, String name, boolean deleted) {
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
        deleted ? Timestamp.from(Instant.parse("2020-04-06T00:00:00Z")) : null);
    return id;
  }
}
