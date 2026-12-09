package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.session.dto.response.SessionExportRow;

class ExportRowRepositoryIT extends AbstractIntegrationTest {

  @Autowired private ExportRowRepository repository;
  @Autowired private org.springframework.jdbc.core.JdbcTemplate jdbc;

  @Test
  @Transactional
  void should_exportFrozenPlan_when_sessionCarriesPerSetReps() {
    UUID userId = fixture.user().id();
    UUID sessionId =
        fixture
            .session(userId, LocalDate.of(2026, 10, 17))
            .withExercise("Press", 0, ex -> ex.withSet(0, 12, "60.0"))
            .id();
    jdbc.update(
        "UPDATE session_exercises SET target_set_reps=ARRAY['12','10','AMRAP'] WHERE session_id=?",
        sessionId);

    assertThat(repository.exportRows(userId, null, null))
        .singleElement()
        .satisfies(row -> assertThat(row.targetSetReps()).containsExactly("12", "10", "AMRAP"));
  }

  @Test
  void should_returnOneRowPerSet_orderedBySessionThenExerciseThenSet() {
    // Given: one session, two exercises, the second one first by order_index
    UUID userId = fixture.user().id();
    UUID sessionId =
        fixture
            .session(userId, LocalDate.of(2026, 6, 1))
            .withExercise("Bench Press", 1, ex -> ex.withSet(1, 10, "60.0").withSet(2, 8, "62.5"))
            .withExercise("Squat", 0, ex -> ex.withSet(1, 5, "100.0"))
            .id();

    // When
    List<SessionExportRow> rows = repository.exportRows(userId, null, null);

    // Then: Squat (order_index 0) precedes Bench Press (1); sets ascend within each
    assertThat(rows)
        .extracting(SessionExportRow::exerciseName, SessionExportRow::setIndex)
        .containsExactly(
            tuple("Squat", (short) 1),
            tuple("Bench Press", (short) 1),
            tuple("Bench Press", (short) 2));
    assertThat(rows).allMatch(r -> r.sessionId().equals(sessionId));
  }

  @Test
  void should_keepTheSession_when_itHasNoExercises() {
    // Given: a session with nothing in it — the lossless requirement's first edge
    UUID userId = fixture.user().id();
    UUID sessionId = fixture.session(userId, LocalDate.of(2026, 6, 2)).id();

    // When
    List<SessionExportRow> rows = repository.exportRows(userId, null, null);

    // Then: one row, session columns populated, exercise and set columns null
    assertThat(rows)
        .singleElement()
        .satisfies(
            r -> {
              assertThat(r.sessionId()).isEqualTo(sessionId);
              assertThat(r.sessionExerciseId()).isNull();
              assertThat(r.setId()).isNull();
            });
  }

  @Test
  void should_keepTheExercise_when_itHasNoSets() {
    // Given
    UUID userId = fixture.user().id();
    fixture.session(userId, LocalDate.of(2026, 6, 3)).withExercise("Plank", 0, ex -> ex);

    // When
    List<SessionExportRow> rows = repository.exportRows(userId, null, null);

    // Then
    assertThat(rows)
        .singleElement()
        .satisfies(
            r -> {
              assertThat(r.exerciseName()).isEqualTo("Plank");
              assertThat(r.setId()).isNull();
            });
  }

  @Test
  void should_excludeTombstonedRows_atEveryLevel() {
    // Given: all three levels, each with a tombstone of its own. Deleting only a set leaves the
    // name of this test writing a cheque the fixture does not cover: the session and exercise
    // filters could both be dropped from the query and it would stay green.
    UUID userId = fixture.user().id();
    fixture
        .session(userId, LocalDate.of(2026, 6, 4))
        .withExercise("Row", 0, ex -> ex.withSet(1, 10, "40.0").withDeletedSet(2, 8, "42.5"));
    UUID deletedSession =
        fixture
            .session(userId, LocalDate.of(2026, 6, 5))
            .withExercise("Deadlift", 0, ex -> ex.withSet(1, 5, "140.0"))
            .id();
    UUID sessionWithDeletedExercise =
        fixture
            .session(userId, LocalDate.of(2026, 6, 6))
            .withExercise("Curl", 0, ex -> ex.withSet(1, 12, "20.0"))
            .id();
    jdbc.update("UPDATE workout_sessions SET deleted_at = now() WHERE id = ?", deletedSession);
    jdbc.update(
        "UPDATE session_exercises SET deleted_at = now() WHERE session_id = ?",
        sessionWithDeletedExercise);

    // When
    List<SessionExportRow> rows = repository.exportRows(userId, null, null);

    // Then: the live set of the live exercise of the live session, and nothing else. The session
    // whose exercise is gone survives as a session -- it is a row the user still has, with nothing
    // logged under it -- so it arrives once, carrying no exercise.
    assertThat(rows)
        .extracting(SessionExportRow::performedOn, SessionExportRow::exerciseName)
        .containsExactlyInAnyOrder(
            tuple(LocalDate.of(2026, 6, 4), "Row"), tuple(LocalDate.of(2026, 6, 6), null));
    assertThat(rows)
        .filteredOn(r -> r.exerciseName() != null)
        .extracting(SessionExportRow::setIndex)
        .containsExactly((short) 1);
  }

  @Test
  void should_printNoOtherAccountsNames_when_aSessionSomehowReferencesTheirRows() {
    // Given: a session of ours pointing at another account's place and private exercise. No write
    // path produces this, and no foreign key forbids it either -- owner scoping has been the
    // defect twice in this project, and the export joins both tables on id alone.
    UUID userId = fixture.user().id();
    UUID stranger = fixture.user().id();
    UUID theirPlace = fixture.place(stranger, "Their Private Gym");
    UUID theirExercise = UuidV7.generate();
    jdbc.update(
        "INSERT INTO exercises (id, owner_id, name, name_normalized, source)"
            + " VALUES (?, ?, ?, ?, 'USER')",
        theirExercise,
        stranger,
        "Their Secret Lift",
        "their secret lift");
    UUID sessionId =
        fixture
            .session(userId, LocalDate.of(2026, 6, 7))
            .withPlace(theirPlace)
            .withExercise("Row", 0, ex -> ex.withSet(1, 10, "40.0"))
            .id();
    jdbc.update(
        "UPDATE session_exercises SET exercise_id = ?, custom_name = NULL WHERE session_id = ?",
        theirExercise,
        sessionId);

    // When
    List<SessionExportRow> rows = repository.exportRows(userId, null, null);

    // Then: the session is still ours and still exported -- it is our training -- but neither of
    // their names is in the file.
    assertThat(rows).singleElement().satisfies(r -> assertThat(r.place()).isNull());
    assertThat(rows).extracting(SessionExportRow::exerciseName).containsOnlyNulls();
  }

  @Test
  void should_narrowToTheRange_when_fromAndToAreGiven() {
    // Given: three sessions, one before, one inside, one after
    UUID userId = fixture.user().id();
    fixture
        .session(userId, LocalDate.of(2026, 5, 31))
        .withExercise("A", 0, ex -> ex.withSet(1, 1, "1.0"));
    fixture
        .session(userId, LocalDate.of(2026, 6, 15))
        .withExercise("B", 0, ex -> ex.withSet(1, 1, "1.0"));
    fixture
        .session(userId, LocalDate.of(2026, 7, 1))
        .withExercise("C", 0, ex -> ex.withSet(1, 1, "1.0"));

    // When: the bounds are inclusive
    List<SessionExportRow> rows =
        repository.exportRows(userId, LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 30));

    // Then
    assertThat(rows).extracting(SessionExportRow::exerciseName).containsExactly("B");
  }

  @Test
  void should_returnNothingOfAnotherUsers_when_theyShareTheDate() {
    // Given: two real users, same day — a mocked second user never catches this
    UUID mine = fixture.user().id();
    UUID theirs = fixture.user().id();
    fixture
        .session(mine, LocalDate.of(2026, 6, 5))
        .withExercise("Mine", 0, ex -> ex.withSet(1, 1, "1.0"));
    fixture
        .session(theirs, LocalDate.of(2026, 6, 5))
        .withExercise("Theirs", 0, ex -> ex.withSet(1, 1, "1.0"));

    // When
    List<SessionExportRow> rows = repository.exportRows(mine, null, null);

    // Then
    assertThat(rows).extracting(SessionExportRow::exerciseName).containsExactly("Mine");
  }

  @Test
  void should_populateEveryComponent_when_theSessionTreeIsFullyDetailed() {
    // Given: every nullable column at every level carries a distinct value. ExportRowRepository
    // binds this query's result into SessionExportRow positionally, not by alias (see its own
    // javadoc), so a column inserted, dropped or reordered on either side silently shifts every
    // value after it into the wrong component — and a null argument skips the constructor's own
    // type check. Distinct, non-null values everywhere are what makes such a shift show up here as
    // a failing assertion instead of six tests that still pass without ever reading most of the
    // record.
    UUID userId = fixture.user().id();
    UUID routineId = fixture.routine(userId, "Push Day");
    UUID placeId = fixture.place(userId, "Home Gym");
    UUID catalogueExerciseId = fixture.exercise("Barbell Bench Press");
    UUID supersetGroup = UuidV7.generate();
    Instant startedAt = Instant.parse("2026-06-10T09:00:00Z");
    Instant completedAt = Instant.parse("2026-06-10T10:15:00Z");

    fixture
        .session(userId, LocalDate.of(2026, 6, 10))
        .withRoutine(routineId)
        .withPlace(placeId)
        .withStartedAt(startedAt)
        .withCompletedAt(completedAt)
        // chk_sessions_completed requires completed_at before status can become COMPLETED
        .withStatus("COMPLETED")
        .withDurationSeconds(4500)
        .withPerceivedEffort(8)
        .withNote("Felt strong today")
        .withExercise(
            catalogueExerciseId,
            3,
            ex -> {
              ex.withBodyweight(true)
                  .withSupersetGroup(supersetGroup)
                  .withExerciseNote("Paused at the bottom")
                  .withTargets(4, 10, "82.50", 50, 100);
              // rir here, rpe on the other set — chk_sets_effort_scale forbids both on one row
              ex.fullSet(1, 6, "87.50")
                  .withType("WORKING")
                  .withRepsLabel("6 heavy")
                  .withPerSide(false)
                  .withDurationSeconds(42)
                  .withDistanceKm("1.250")
                  .withRpm(54)
                  .withRir("2.5")
                  .withRestSeconds(90)
                  .withCompleted(true)
                  .withNote("Left shoulder tight");
              ex.fullSet(2, 9, "65.00")
                  .withType("DROP")
                  .withRepsLabel("9 drop")
                  .withPerSide(true)
                  .withDurationSeconds(35)
                  .withDistanceKm("0.750")
                  .withRpm(48)
                  .withRpe("8.0")
                  .withRestSeconds(75)
                  .withCompleted(false)
                  .withNote("Grip failed");
              return ex;
            });

    // When
    List<SessionExportRow> rows = repository.exportRows(userId, null, null);

    // Then: two rows, one per set, ordered by set_index — session and session-exercise columns
    // repeat identically on both
    assertThat(rows).hasSize(2);
    SessionExportRow row1 = rows.get(0);
    SessionExportRow row2 = rows.get(1);

    for (SessionExportRow row : rows) {
      assertThat(row.routineId()).isEqualTo(routineId);
      assertThat(row.performedOn()).isEqualTo(LocalDate.of(2026, 6, 10));
      assertThat(row.place()).isEqualTo("Home Gym");
      assertThat(row.status()).isEqualTo("COMPLETED");
      assertThat(row.startedAt()).isEqualTo(startedAt);
      assertThat(row.completedAt()).isEqualTo(completedAt);
      assertThat(row.sessionDurationSeconds()).isEqualTo(4500);
      assertThat(row.perceivedEffort()).isEqualTo((short) 8);
      assertThat(row.sessionNote()).isEqualTo("Felt strong today");
      assertThat(row.orderIndex()).isEqualTo((short) 3);
      assertThat(row.exerciseId()).isEqualTo(catalogueExerciseId);
      assertThat(row.exerciseName()).isEqualTo("Barbell Bench Press");
      assertThat(row.kind()).isEqualTo("STRENGTH");
      assertThat(row.bodyweight()).isTrue();
      assertThat(row.supersetGroup()).isEqualTo(supersetGroup);
      assertThat(row.exerciseNote()).isEqualTo("Paused at the bottom");
      assertThat(row.targetSets()).isEqualTo((short) 4);
      assertThat(row.targetReps()).isEqualTo((short) 10);
      assertThat(row.targetWeightKg()).isEqualByComparingTo("82.50");
      assertThat(row.targetDurationSeconds()).isEqualTo(50);
      assertThat(row.targetRestSeconds()).isEqualTo((short) 100);
    }

    // set columns — row 1 carries rir, not rpe
    assertThat(row1.setIndex()).isEqualTo((short) 1);
    assertThat(row1.setType()).isEqualTo("WORKING");
    assertThat(row1.reps()).isEqualTo((short) 6);
    assertThat(row1.repsLabel()).isEqualTo("6 heavy");
    assertThat(row1.weightKg()).isEqualByComparingTo("87.50");
    assertThat(row1.perSide()).isFalse();
    assertThat(row1.setDurationSeconds()).isEqualTo(42);
    assertThat(row1.distanceKm()).isEqualByComparingTo("1.250");
    assertThat(row1.rpm()).isEqualTo((short) 54);
    assertThat(row1.rir()).isEqualByComparingTo("2.5");
    assertThat(row1.rpe()).isNull();
    assertThat(row1.restSeconds()).isEqualTo((short) 90);
    assertThat(row1.completed()).isTrue();
    assertThat(row1.setNote()).isEqualTo("Left shoulder tight");

    // set columns — row 2 carries rpe, not rir
    assertThat(row2.setIndex()).isEqualTo((short) 2);
    assertThat(row2.setType()).isEqualTo("DROP");
    assertThat(row2.reps()).isEqualTo((short) 9);
    assertThat(row2.repsLabel()).isEqualTo("9 drop");
    assertThat(row2.weightKg()).isEqualByComparingTo("65.00");
    assertThat(row2.perSide()).isTrue();
    assertThat(row2.setDurationSeconds()).isEqualTo(35);
    assertThat(row2.distanceKm()).isEqualByComparingTo("0.750");
    assertThat(row2.rpm()).isEqualTo((short) 48);
    assertThat(row2.rir()).isNull();
    assertThat(row2.rpe()).isEqualByComparingTo("8.0");
    assertThat(row2.restSeconds()).isEqualTo((short) 75);
    assertThat(row2.completed()).isFalse();
    assertThat(row2.setNote()).isEqualTo("Grip failed");

    // identity columns: shared session and session-exercise, distinct sets
    assertThat(row1.sessionId()).isEqualTo(row2.sessionId());
    assertThat(row1.sessionExerciseId()).isNotNull().isEqualTo(row2.sessionExerciseId());
    assertThat(row1.setId()).isNotNull().isNotEqualTo(row2.setId());
  }
}
