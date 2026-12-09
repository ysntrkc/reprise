package com.reprise.importer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.exception.ForbiddenOperationException;
import com.reprise.fixture.ExportRowFixture;
import com.reprise.session.dto.response.SessionExportRow;

/**
 * Owner scoping has shipped untested twice in this project. The rule the second failure taught is
 * in this class's shape: the fixture holds two REAL users. A mocked second user cannot fail these
 * assertions, because the repository it would stand in for is the thing under test.
 */
@Transactional
class ImportOwnershipIT extends AbstractIntegrationTest {

  @Autowired private ImportOwnershipGuard guard;
  @Autowired private JdbcTemplate jdbc;

  private UUID mine;
  private UUID theirs;
  private UUID theirSession;
  private UUID theirSessionExercise;
  private UUID theirSet;

  @BeforeEach
  void twoRealUsers() {
    mine = fixture.user().id();
    theirs = fixture.user().id();
    theirSession =
        fixture
            .session(theirs, LocalDate.of(2026, 6, 1))
            .withExercise("Squat", 0, exercise -> exercise.withSet(1, 5, "100.0"))
            .id();
    theirSessionExercise =
        jdbc.queryForObject(
            "SELECT id FROM session_exercises WHERE session_id = ?", UUID.class, theirSession);
    theirSet =
        jdbc.queryForObject(
            "SELECT id FROM exercise_sets WHERE session_exercise_id = ?",
            UUID.class,
            theirSessionExercise);
  }

  @Test
  void should_refuse_when_aRowNamesAnotherUsersSession() {
    // Given: a row carrying their session id
    List<SessionExportRow> rows = List.of(ExportRowFixture.idsOnly(theirSession, null, null));

    // When/Then
    assertThatThrownBy(() -> guard.require(mine, rows))
        .isInstanceOf(ForbiddenOperationException.class)
        .hasMessageContaining("session");

    // And: their row is exactly as it was
    assertThat(ownerOf("workout_sessions", theirSession)).isEqualTo(theirs);
  }

  @Test
  void should_refuseTheWholePayload_when_onlyOneRowOfManyIsForeign() {
    // Given: nineteen of my own rows and one of theirs
    UUID myRoot = UUID.randomUUID();
    List<SessionExportRow> rows =
        new java.util.ArrayList<>(
            java.util.stream.IntStream.range(0, 19)
                .mapToObj(i -> ExportRowFixture.idsOnly(myRoot, null, null))
                .toList());
    rows.add(ExportRowFixture.idsOnly(theirSession, null, null));

    // When/Then: one foreign id fails everything -- a partial apply leaves the user unable to tell
    // which half landed
    assertThatThrownBy(() -> guard.require(mine, rows))
        .isInstanceOf(ForbiddenOperationException.class);
  }

  @Test
  void should_refuseAForeignSessionExerciseId_notOnlyASessionId() {
    // Given: my own (unknown, therefore new) session id, with their session exercise under it
    List<SessionExportRow> rows =
        List.of(ExportRowFixture.idsOnly(UUID.randomUUID(), theirSessionExercise, null));

    // When/Then: every level is checked, not just the root
    assertThatThrownBy(() -> guard.require(mine, rows))
        .isInstanceOf(ForbiddenOperationException.class)
        .hasMessageContaining("session exercise");
  }

  @Test
  void should_refuseAForeignSetId() {
    // Given: the third level
    List<SessionExportRow> rows =
        List.of(ExportRowFixture.idsOnly(UUID.randomUUID(), null, theirSet));

    // When/Then
    assertThatThrownBy(() -> guard.require(mine, rows))
        .isInstanceOf(ForbiddenOperationException.class)
        .hasMessageContaining("set");
  }

  @Test
  void should_allowIdsThatNameNoRow_becauseAClientMintsThemOffline() {
    // Given: ids nothing in the database has ever seen. This is the ordinary case -- a file
    // exported on one device and imported on another, where the rows do not exist yet.
    List<SessionExportRow> rows =
        List.of(ExportRowFixture.idsOnly(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()));

    // When/Then
    assertThatCode(() -> guard.require(mine, rows)).doesNotThrowAnyException();
  }

  @Test
  void should_allowMyOwnIds() {
    // Given: my own session, at all three levels
    UUID mySession =
        fixture
            .session(mine, LocalDate.of(2026, 6, 2))
            .withExercise("Bench", 0, exercise -> exercise.withSet(1, 5, "60.0"))
            .id();
    UUID mySessionExercise =
        jdbc.queryForObject(
            "SELECT id FROM session_exercises WHERE session_id = ?", UUID.class, mySession);
    UUID mySet =
        jdbc.queryForObject(
            "SELECT id FROM exercise_sets WHERE session_exercise_id = ?",
            UUID.class,
            mySessionExercise);

    // When/Then
    assertThatCode(
            () ->
                guard.require(
                    mine, List.of(ExportRowFixture.idsOnly(mySession, mySessionExercise, mySet))))
        .doesNotThrowAnyException();
  }

  @Test
  void should_refuseATombstonedSessionOfAnotherUser() {
    // Given: they deleted it -- a soft-deleted row still has an owner, and hiding it here would
    // report a stranger's deleted session as free to write over
    jdbc.update("UPDATE workout_sessions SET deleted_at = now() WHERE id = ?", theirSession);

    // When/Then
    assertThatThrownBy(
            () -> guard.require(mine, List.of(ExportRowFixture.idsOnly(theirSession, null, null))))
        .isInstanceOf(ForbiddenOperationException.class);
  }

  private UUID ownerOf(String table, UUID id) {
    return jdbc.queryForObject("SELECT user_id FROM " + table + " WHERE id = ?", UUID.class, id);
  }
}
