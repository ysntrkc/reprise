package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.session.dto.request.CreateSessionRequest;
import com.reprise.session.dto.request.ExerciseSetFields;
import com.reprise.session.dto.request.SessionExerciseFields;
import com.reprise.session.dto.response.ExerciseLastValues;
import com.reprise.session.dto.response.ExerciseSetResponse;
import com.reprise.session.dto.response.LastValuesResponse;

/**
 * {@link LastValuesReader#read} against real rows, built through {@link WorkoutSessionService
 * #create} rather than direct inserts — the assembly this class proves depends on the actual
 * three-query join and mapping path, not on a shape a hand-written row happens to satisfy.
 *
 * <p>{@code @Transactional}, matching {@code LastValuesQueryIT} in this package, for the identical
 * reason: this class inserts real rows into {@code users} and {@code exercises} through {@link
 * #insertUser(String)} and {@link #insertCatalogueExercise(String)}, and one Postgres container
 * serves every IT class in a run. The rollback this annotation buys keeps the shared container
 * clean of this class's fixtures once each test method ends.
 */
@Transactional
class LastValuesIT extends AbstractIntegrationTest {

  @Autowired private WorkoutSessionService workoutSessionService;
  @Autowired private LastValuesReader lastValuesReader;
  @Autowired private JdbcTemplate jdbc;

  // Copied from LastValuesQueryIT — AbstractIntegrationTest supplies neither jdbc nor these
  // helpers.
  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Last Values IT Probe");
    return id;
  }

  /** {@code owner_id IS NULL}: visible to every caller, matching {@code SessionCreateIT}'s own. */
  private UUID insertCatalogueExercise(String name) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO exercises (id, name, name_normalized, source) VALUES (?, ?, ?, 'FREE_EXERCISE_DB')",
        id,
        name,
        name.toLowerCase());
    return id;
  }

  /**
   * {@code owner_id = ownerId}: visible only to that user, per {@code
   * ExerciseRepository#findVisibleIds}.
   */
  private UUID insertPrivateExercise(String name, UUID ownerId) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO exercises (id, owner_id, name, name_normalized, source) VALUES (?, ?, ?, ?, 'USER')",
        id,
        ownerId,
        name,
        name.toLowerCase());
    return id;
  }

  private void createCompletedSession(
      UUID userId, LocalDate performedOn, List<SessionExerciseFields> exercises) {
    workoutSessionService.create(
        userId,
        new CreateSessionRequest(
            UuidV7.generate(),
            performedOn,
            null,
            SessionStatus.COMPLETED,
            null,
            Instant.parse("2026-08-10T12:00:00Z"),
            null,
            null,
            null,
            null,
            null,
            exercises),
        null);
  }

  private static SessionExerciseFields exercise(
      UUID id, UUID exerciseId, Short orderIndex, List<ExerciseSetFields> sets) {
    return new SessionExerciseFields(
        id,
        exerciseId,
        null,
        orderIndex,
        SessionExerciseKind.STRENGTH,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        sets);
  }

  private static ExerciseSetFields set(UUID id, short setIndex, SetType type, String weightKg) {
    return new ExerciseSetFields(
        id,
        setIndex,
        type,
        null,
        null,
        weightKg == null ? null : new BigDecimal(weightKg),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null);
  }

  @Test
  void should_returnEverySetIncludingWarmUps_when_theExerciseWasTrained() {
    // given — one entry with a working set and a *heavier* warm-up, so a topSet that merely picked
    // the heaviest set (ignoring type) would pick the warm-up and this test would catch it
    UUID user = insertUser(uniqueEmail("last-values-basic"));
    UUID exerciseId = insertCatalogueExercise("Last Values Bench Press");
    UUID entryId = UuidV7.generate();
    UUID warmUpId = UuidV7.generate();
    UUID workingId = UuidV7.generate();
    createCompletedSession(
        user,
        LocalDate.parse("2026-08-10"),
        List.of(
            exercise(
                entryId,
                exerciseId,
                (short) 0,
                List.of(
                    set(warmUpId, (short) 0, SetType.WARMUP, "80.00"),
                    set(workingId, (short) 1, SetType.WORKING, "60.00")))));

    // when
    LastValuesResponse response =
        lastValuesReader.read(user, new LastValuesCriteria(List.of(exerciseId)));

    // then — sets carries both, including the warm-up; topSet is the working set, not the
    // heavier warm-up
    assertThat(response.items()).hasSize(1);
    ExerciseLastValues values = response.items().getFirst();
    assertThat(values.sets())
        .extracting(ExerciseSetResponse::id)
        .containsExactlyInAnyOrder(warmUpId, workingId);
    assertThat(values.topSet()).isNotNull();
    assertThat(values.topSet().id()).isEqualTo(workingId);
  }

  @Test
  void should_omitTheId_when_theExerciseBelongsToAnotherUser() {
    // given — a private exercise, trained by its owner
    UUID owner = insertUser(uniqueEmail("last-values-owner"));
    UUID stranger = insertUser(uniqueEmail("last-values-stranger"));
    UUID exerciseId = insertPrivateExercise("Last Values Private Curl", owner);
    createCompletedSession(
        owner,
        LocalDate.parse("2026-08-10"),
        List.of(
            exercise(
                UuidV7.generate(),
                exerciseId,
                (short) 0,
                List.of(set(UuidV7.generate(), (short) 0, SetType.WORKING, "10.00")))));

    // when — a stranger asks about the same id
    LastValuesResponse response =
        lastValuesReader.read(stranger, new LastValuesCriteria(List.of(exerciseId)));

    // then — absent, not reported as "no history"
    assertThat(response.items()).isEmpty();
  }

  @Test
  void should_omitTheId_when_theExerciseHasNoCompletedHistory() {
    // given — visible, but never trained by anyone
    UUID user = insertUser(uniqueEmail("last-values-untrained"));
    UUID exerciseId = insertCatalogueExercise("Last Values Untrained Row");

    // when — a request naming only this id
    LastValuesResponse response =
        lastValuesReader.read(user, new LastValuesCriteria(List.of(exerciseId)));

    // then
    assertThat(response.items()).isEmpty();
  }

  @Test
  void should_returnBothEntriesSets_when_oneSessionNamesTheExerciseTwice() {
    // given — one session, the same catalogue exercise named by two separate entries
    UUID user = insertUser(uniqueEmail("last-values-twice"));
    UUID exerciseId = insertCatalogueExercise("Last Values Superset Press");
    UUID firstEntryId = UuidV7.generate();
    UUID secondEntryId = UuidV7.generate();
    UUID firstSetOne = UuidV7.generate();
    UUID firstSetTwo = UuidV7.generate();
    UUID secondSetOne = UuidV7.generate();
    createCompletedSession(
        user,
        LocalDate.parse("2026-08-10"),
        List.of(
            exercise(
                firstEntryId,
                exerciseId,
                (short) 0,
                List.of(
                    set(firstSetOne, (short) 0, SetType.WORKING, "40.00"),
                    set(firstSetTwo, (short) 1, SetType.WORKING, "42.50"))),
            exercise(
                secondEntryId,
                exerciseId,
                (short) 1,
                List.of(set(secondSetOne, (short) 0, SetType.WORKING, "45.00")))));

    // when
    LastValuesResponse response =
        lastValuesReader.read(user, new LastValuesCriteria(List.of(exerciseId)));

    // then — one item, but its sets carry the sum of both entries' sets
    assertThat(response.items()).hasSize(1);
    ExerciseLastValues values = response.items().getFirst();
    assertThat(values.sets())
        .extracting(ExerciseSetResponse::id)
        .containsExactlyInAnyOrder(firstSetOne, firstSetTwo, secondSetOne);
    // and — setIndex repeats: each entry numbers its own sets from zero
    assertThat(values.sets())
        .extracting(ExerciseSetResponse::setIndex)
        .containsExactly((short) 0, (short) 1, (short) 0);
  }

  @Test
  void should_returnFewerItemsThanIdsAsked_when_someAreOmitted() {
    // given — trained (visible), a stranger's private exercise (invisible), and an untrained
    // catalogue exercise (visible, no history)
    UUID user = insertUser(uniqueEmail("last-values-mixed-user"));
    UUID stranger = insertUser(uniqueEmail("last-values-mixed-stranger"));
    UUID trained = insertCatalogueExercise("Last Values Mixed Trained");
    UUID strangersPrivate = insertPrivateExercise("Last Values Mixed Private", stranger);
    UUID untrained = insertCatalogueExercise("Last Values Mixed Untrained");
    createCompletedSession(
        user,
        LocalDate.parse("2026-08-10"),
        List.of(
            exercise(
                UuidV7.generate(),
                trained,
                (short) 0,
                List.of(set(UuidV7.generate(), (short) 0, SetType.WORKING, "30.00")))));

    // when — asked about all three
    LastValuesResponse response =
        lastValuesReader.read(
            user, new LastValuesCriteria(List.of(trained, strangersPrivate, untrained)));

    // then — only the trained, visible one comes back; the caller cannot tell the other two apart
    assertThat(response.items()).hasSize(1);
    assertThat(response.items().getFirst().exerciseId()).isEqualTo(trained);
  }
}
