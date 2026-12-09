package com.reprise.export;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.exercise.ExerciseArchiveReader;
import com.reprise.exercise.dto.response.ExerciseDetailResponse;
import com.reprise.fixture.UserFixture;
import com.reprise.place.PlaceArchiveReader;
import com.reprise.place.dto.response.PlaceResponse;
import com.reprise.routine.RoutineArchiveReader;
import com.reprise.routine.dto.response.RoutineDetailResponse;
import com.reprise.routine.dto.response.RoutineExerciseResponse;
import com.reprise.user.UserProfileReader;
import com.reprise.user.dto.response.UserResponse;

@Transactional
class ArchiveReadersIT extends AbstractIntegrationTest {

  @Autowired private UserProfileReader userProfileReader;
  @Autowired private PlaceArchiveReader placeArchiveReader;
  @Autowired private RoutineArchiveReader routineArchiveReader;
  @Autowired private ExerciseArchiveReader exerciseArchiveReader;
  @Autowired private JdbcTemplate jdbc;

  // Every row this class seeds is removed on both sides, as the rest of the suite does: a later IT
  // that clears exercises would otherwise trip over another user's routine or session left here.
  @BeforeEach
  @AfterEach
  void cleanUp() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_includeArchivedLiveRows_when_exportingAllPersonalData() {
    // Given: A and B each own live rows; A also has archived and tombstoned rows.
    UserFixture a = fixture.user();
    UserFixture b = fixture.user();

    Instant pastTombstone = Instant.parse("2026-09-01T00:00:00Z");

    UUID aLivePlace = insertPlace(a.id(), "A Live Place", false, null);
    UUID aArchivedPlace = insertPlace(a.id(), "A Archived Place", true, null);
    UUID aDeletedPlace = insertPlace(a.id(), "A Deleted Place", false, pastTombstone);

    UUID bPlace = insertPlace(b.id(), "B Live Place", false, null);
    UUID bArchivedPlace = insertPlace(b.id(), "B Archived Place", true, null);
    UUID bDeletedPlace = insertPlace(b.id(), "B Deleted Place", false, pastTombstone);

    UUID aLiveRoutine = insertRoutine(a.id(), "A Live Routine", false, null);
    UUID aLiveRoutineEx = insertRoutineExercise(aLiveRoutine, null, "Pushup", 0, null);
    UUID aDeletedRoutineEx =
        insertRoutineExercise(aLiveRoutine, null, "Old Pushup", 1, pastTombstone);

    UUID aArchivedRoutine = insertRoutine(a.id(), "A Archived Routine", true, null);
    UUID aArchivedRoutineEx = insertRoutineExercise(aArchivedRoutine, null, "Situp", 0, null);

    UUID aDeletedRoutine = insertRoutine(a.id(), "A Deleted Routine", false, pastTombstone);

    UUID bRoutine = insertRoutine(b.id(), "B Live Routine", false, null);
    UUID bLiveRoutineEx = insertRoutineExercise(bRoutine, null, "Pullup", 0, null);
    UUID bArchivedRoutine = insertRoutine(b.id(), "B Archived Routine", true, null);
    UUID bDeletedRoutine = insertRoutine(b.id(), "B Deleted Routine", false, pastTombstone);

    UUID catalogue = insertExercise(null, "Global Bench Press", "FREE_EXERCISE_DB", null);

    UUID aCustom = insertExercise(a.id(), "A Custom Exercise", "USER", null);
    UUID aDeletedCustom = insertExercise(a.id(), "A Deleted Exercise", "USER", pastTombstone);

    UUID bCustom = insertExercise(b.id(), "B Custom Exercise", "USER", null);
    UUID bDeletedCustom = insertExercise(b.id(), "B Deleted Exercise", "USER", pastTombstone);

    int bPlacesCountBefore =
        jdbc.queryForObject(
            "SELECT count(p.id) FROM places p WHERE p.owner_id = ?", Integer.class, b.id());
    int bRoutinesCountBefore =
        jdbc.queryForObject(
            "SELECT count(r.id) FROM routines r WHERE r.owner_id = ?", Integer.class, b.id());
    int bExercisesCountBefore =
        jdbc.queryForObject(
            "SELECT count(e.id) FROM exercises e WHERE e.owner_id = ?", Integer.class, b.id());

    // When
    UserResponse aProfile = userProfileReader.profile(a.id());
    List<PlaceResponse> aPlaces = placeArchiveReader.allLive(a.id());
    List<RoutineDetailResponse> aRoutines = routineArchiveReader.allLive(a.id());
    List<ExerciseDetailResponse> aExercises = exerciseArchiveReader.allLiveCustom(a.id());

    // Then
    assertThat(aProfile.id()).isEqualTo(a.id());

    assertThat(aPlaces)
        .extracting(PlaceResponse::id)
        .contains(aArchivedPlace, aLivePlace)
        .doesNotContain(aDeletedPlace, bPlace, bArchivedPlace, bDeletedPlace);

    assertThat(aRoutines)
        .extracting(RoutineDetailResponse::id)
        .contains(aArchivedRoutine, aLiveRoutine)
        .doesNotContain(aDeletedRoutine, bRoutine, bArchivedRoutine, bDeletedRoutine);

    RoutineDetailResponse liveRoutineDetail =
        aRoutines.stream().filter(r -> r.id().equals(aLiveRoutine)).findFirst().orElseThrow();
    assertThat(liveRoutineDetail.exercises())
        .extracting(RoutineExerciseResponse::id)
        .contains(aLiveRoutineEx)
        .doesNotContain(aDeletedRoutineEx);

    RoutineDetailResponse archivedRoutineDetail =
        aRoutines.stream().filter(r -> r.id().equals(aArchivedRoutine)).findFirst().orElseThrow();
    assertThat(archivedRoutineDetail.exercises())
        .extracting(RoutineExerciseResponse::id)
        .contains(aArchivedRoutineEx);

    assertThat(aExercises)
        .extracting(ExerciseDetailResponse::id)
        .contains(aCustom)
        .doesNotContain(catalogue, aDeletedCustom, bCustom, bDeletedCustom);

    // B unchanged by named-column JDBC counts
    assertThat(
            jdbc.queryForObject(
                "SELECT count(p.id) FROM places p WHERE p.owner_id = ?", Integer.class, b.id()))
        .isEqualTo(bPlacesCountBefore);
    assertThat(
            jdbc.queryForObject(
                "SELECT count(r.id) FROM routines r WHERE r.owner_id = ?", Integer.class, b.id()))
        .isEqualTo(bRoutinesCountBefore);
    assertThat(
            jdbc.queryForObject(
                "SELECT count(e.id) FROM exercises e WHERE e.owner_id = ?", Integer.class, b.id()))
        .isEqualTo(bExercisesCountBefore);

    // And B's archive readers return B's live rows and never A's
    assertThat(placeArchiveReader.allLive(b.id()))
        .extracting(PlaceResponse::id)
        .contains(bArchivedPlace, bPlace)
        .doesNotContain(bDeletedPlace, aLivePlace, aArchivedPlace, aDeletedPlace);
    assertThat(routineArchiveReader.allLive(b.id()))
        .extracting(RoutineDetailResponse::id)
        .contains(bArchivedRoutine, bRoutine)
        .doesNotContain(bDeletedRoutine, aLiveRoutine, aArchivedRoutine, aDeletedRoutine);
    assertThat(exerciseArchiveReader.allLiveCustom(b.id()))
        .extracting(ExerciseDetailResponse::id)
        .contains(bCustom)
        .doesNotContain(catalogue, aCustom, bDeletedCustom, aDeletedCustom);
    assertThat(userProfileReader.profile(b.id()).id()).isEqualTo(b.id());
  }

  private UUID insertPlace(UUID ownerId, String name, boolean archived, Instant deletedAt) {
    UUID id = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO places (id, owner_id, name, is_archived, deleted_at)
        VALUES (?, ?, ?, ?, ?)
        """,
        id,
        ownerId,
        name,
        archived,
        deletedAt == null ? null : Timestamp.from(deletedAt));
    return id;
  }

  private UUID insertRoutine(UUID ownerId, String name, boolean archived, Instant deletedAt) {
    UUID id = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO routines (id, owner_id, name, is_archived, deleted_at)
        VALUES (?, ?, ?, ?, ?)
        """,
        id,
        ownerId,
        name,
        archived,
        deletedAt == null ? null : Timestamp.from(deletedAt));
    return id;
  }

  private UUID insertRoutineExercise(
      UUID routineId, UUID exerciseId, String customName, int orderIndex, Instant deletedAt) {
    UUID id = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO routine_exercises (id, routine_id, exercise_id, custom_name, order_index, deleted_at)
        VALUES (?, ?, ?, ?, ?, ?)
        """,
        id,
        routineId,
        exerciseId,
        customName,
        orderIndex,
        deletedAt == null ? null : Timestamp.from(deletedAt));
    return id;
  }

  private UUID insertExercise(UUID ownerId, String name, String source, Instant deletedAt) {
    UUID id = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO exercises (id, owner_id, name, name_normalized, source, deleted_at)
        VALUES (?, ?, ?, ?, ?, ?)
        """,
        id,
        ownerId,
        name,
        name.toLowerCase(Locale.ROOT),
        source,
        deletedAt == null ? null : Timestamp.from(deletedAt));
    return id;
  }
}
