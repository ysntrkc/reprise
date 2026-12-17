package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.session.dto.request.CreateSessionRequest;
import com.reprise.session.dto.request.ReplaceSessionRequest;
import com.reprise.session.dto.request.SessionExerciseFields;
import com.reprise.session.dto.response.SessionExerciseResponse;
import com.reprise.session.dto.response.WorkoutSessionResponse;

/**
 * Where {@code session_exercises.is_bodyweight} gets its default: the catalogue's own {@code
 * equipment} value, read once per session write through {@link
 * com.reprise.exercise.ExerciseVisibility#bodyweightIds}. The session-side twin of {@code
 * RoutineBodyweightSeedIT}, and deliberately its mirror image test for test — design document §5.3
 * has the seed apply when composing "a routine entry <b>or a session exercise</b>", and for one
 * branch only the routine half was wired, so the same user naming the same movement got {@code
 * true} through {@code POST /routines} and {@code false} through {@code POST /workout-sessions}.
 *
 * <p><b>The literal is {@code "body only"}</b> — the spelling the {@code free-exercise-db} feed
 * uses, which {@code CatalogImportService.apply} stores verbatim. Getting it wrong seeds every
 * entry {@code false}, which is also what an unseeded column looks like, so the feature would
 * appear to work. That is why this is an integration test: {@code
 * SessionExerciseResolverBodyweightTest} mocks the port and therefore agrees with whatever the
 * production code believes the spelling to be.
 *
 * <p>Not {@code @Transactional}, matching {@link SessionCreateIT}: {@code
 * WorkoutSessionService.create} is itself transactional and commits inside the test method's own
 * call, and its children reach the database at that commit.
 */
class SessionBodyweightSeedIT extends AbstractIntegrationTest {

  @Autowired private WorkoutSessionService workoutSessionService;
  @Autowired private JdbcTemplate jdbc;

  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Session Bodyweight Probe");
    return id;
  }

  /** A global catalogue row, which every user may reference, carrying the feed's own equipment. */
  private UUID insertCatalogueExercise(String name, String equipment) {
    UUID id = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO exercises (id, owner_id, name, name_normalized, equipment, primary_muscles,
                               secondary_muscles, image_paths, source, created_at, updated_at)
        VALUES (?, NULL, ?, ?, ?, '{}', '{}', '{}', 'FREE_EXERCISE_DB', now(), now())
        """,
        id,
        name,
        name.toLowerCase(Locale.ROOT),
        equipment);
    return id;
  }

  private Boolean storedFlag(UUID entryId) {
    return jdbc.queryForObject(
        "SELECT is_bodyweight FROM session_exercises WHERE id = ?", Boolean.class, entryId);
  }

  private WorkoutSessionResponse create(UUID owner, SessionExerciseFields... entries) {
    return workoutSessionService.create(
        owner,
        new CreateSessionRequest(
            UuidV7.generate(),
            LocalDate.parse("2026-08-15"),
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            List.of(entries)),
        null);
  }

  private static SessionExerciseFields entry(
      UUID id, UUID exerciseId, String customName, Boolean bodyweight) {
    return new SessionExerciseFields(
        id,
        exerciseId,
        customName,
        (short) 0,
        SessionExerciseKind.STRENGTH,
        null,
        bodyweight,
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
  void should_seedTheFlagFromTheCatalogue_when_theEntryOmitsIt() {
    // given: a catalogue exercise the feed calls "body only"
    UUID owner = insertUser("session-seed-bodyweight@example.com");
    UUID pullUp = insertCatalogueExercise("Pullups", "body only");
    UUID entryId = UuidV7.generate();

    // when: the client sends no flag at all
    WorkoutSessionResponse response = create(owner, entry(entryId, pullUp, null, null));

    // then: the stored column, read by name
    assertThat(storedFlag(entryId)).isTrue();

    // and: the mapped response says the same — not bypassed by reading straight from Postgres
    assertThat(response.exercises())
        .extracting(SessionExerciseResponse::bodyweight)
        .containsExactly(true);
  }

  @Test
  void should_seedFalse_when_theCatalogueExerciseNamesEquipment() {
    // given
    UUID owner = insertUser("session-seed-equipment@example.com");
    UUID benchPress = insertCatalogueExercise("Barbell Bench Press", "barbell");
    UUID entryId = UuidV7.generate();

    // when
    create(owner, entry(entryId, benchPress, null, null));

    // then
    assertThat(storedFlag(entryId)).isFalse();
  }

  /**
   * The seed is a default, not an override — the same rule the routine path applies, and the reason
   * the seed tests {@code != null} rather than {@code Boolean.TRUE.equals} on both sides.
   */
  @Test
  void should_keepTheClientsOwnFalse_when_theEntryStatesItExplicitly() {
    // given: an exercise the catalogue would seed true
    UUID owner = insertUser("session-seed-override@example.com");
    UUID pullUp = insertCatalogueExercise("Assisted Pullups", "body only");
    UUID entryId = UuidV7.generate();

    // when: the client states false
    create(owner, entry(entryId, pullUp, null, false));

    // then: the client wins
    assertThat(storedFlag(entryId)).isFalse();
  }

  @Test
  void should_seedFalse_when_theEntryNamesNoCatalogueExercise() {
    // given: a customName-only entry — there is no row to read equipment from
    UUID owner = insertUser("session-seed-custom@example.com");
    UUID entryId = UuidV7.generate();

    // when
    create(owner, entry(entryId, null, "Handstand hold", null));

    // then
    assertThat(storedFlag(entryId)).isFalse();
  }

  /**
   * The replace path seeds too. {@code SessionWritePipeline} and {@code SessionReplaceWriter} are
   * two call sites of the same resolver, and a seed wired into only one of them would make an entry
   * added by {@code PUT} differ from the identical entry added by {@code POST} — the same argument
   * {@code RoutineBodyweightSeedIT} makes for its own aggregate.
   */
  @Test
  void should_seedTheFlag_when_anEntryIsAddedByReplace() {
    // given: a session with nothing in it
    UUID owner = insertUser("session-seed-replace@example.com");
    UUID dips = insertCatalogueExercise("Bench Dips", "body only");
    UUID sessionId = UuidV7.generate();
    workoutSessionService.create(
        owner,
        new CreateSessionRequest(
            sessionId,
            LocalDate.parse("2026-08-15"),
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            List.of()),
        null);
    UUID entryId = UuidV7.generate();

    // when
    workoutSessionService.replace(
        owner,
        sessionId,
        version(sessionId),
        new ReplaceSessionRequest(
            LocalDate.parse("2026-08-15"),
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            List.of(entry(entryId, dips, null, null)),
            null),
        null);

    // then
    assertThat(storedFlag(entryId)).isTrue();
  }

  private int version(UUID sessionId) {
    return jdbc.queryForObject(
        "SELECT version FROM workout_sessions WHERE id = ?", Integer.class, sessionId);
  }
}
