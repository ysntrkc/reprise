package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.security.CurrentUser;
import com.reprise.session.dto.request.CompleteSessionRequest;
import com.reprise.session.dto.request.CreateSessionRequest;
import com.reprise.session.dto.request.ExerciseSetFields;
import com.reprise.session.dto.request.PatchSessionRequest;
import com.reprise.session.dto.request.SessionExerciseFields;
import com.reprise.session.dto.response.ExerciseSetResponse;
import com.reprise.session.dto.response.SessionExerciseResponse;
import com.reprise.session.dto.response.WorkoutSessionResponse;
import com.reprise.user.Role;

/**
 * The patch path against real PostgreSQL: which columns a partial update writes, which it leaves
 * standing, what it costs in {@code version}, and that it cannot reach a session's own exercise
 * list — the session analogue of {@code RoutinePatchIT}, one level deeper.
 *
 * <p>Read <b>by column through {@link JdbcTemplate}</b> after {@link EntityManager#clear()}, for
 * the reason {@code RoutinePatchIT}'s own javadoc gives: the interesting claim about a patch is a
 * negative one — that a field the client did not name was not written — and only the row, through
 * {@code version}, can distinguish "unchanged" from "rewritten with the same value".
 */
@AutoConfigureMockMvc
class SessionPatchIT extends AbstractIntegrationTest {

  @Autowired private WorkoutSessionService workoutSessionService;
  @Autowired private EntityManager entityManager;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private MockMvc mockMvc;

  private static final Instant CLIENT_UPDATED_AT = Instant.parse("2026-08-14T06:30:00Z");

  @BeforeEach
  @AfterEach
  void truncateUsers() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  // Copied from SessionReplaceIT/SessionCreateIT — AbstractIntegrationTest supplies neither jdbc
  // nor this helper.
  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Session Patch Probe");
    return id;
  }

  private UUID insertPlace(UUID ownerId, String name) {
    UUID id = UuidV7.generate();
    jdbc.update("INSERT INTO places (id, owner_id, name) VALUES (?, ?, ?)", id, ownerId, name);
    return id;
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void should_clearTheMutationId_when_aDirectPutReplacesAPreviouslyStampedRow(boolean stamped)
      throws Exception {
    // Given
    String email = uniqueEmail("session-stamp-put");
    UUID owner = insertUser(email);
    UUID id = UuidV7.generate();
    workoutSessionService.create(
        owner,
        new CreateSessionRequest(
            id,
            LocalDate.parse("2026-08-15"),
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            CLIENT_UPDATED_AT,
            List.of()),
        null);
    int stampedVersion = version(id);
    UUID mutationId = UuidV7.generate();
    jdbc.update("UPDATE workout_sessions SET client_mutation_id = ? WHERE id = ?", mutationId, id);

    // When
    String replacement =
        stamped
            ? "{\"performedOn\":\"2026-08-16\",\"clientUpdatedAt\":\"%s\"}"
                .formatted(CLIENT_UPDATED_AT)
            : "{\"performedOn\":\"2026-08-16\"}";
    var token =
        new UsernamePasswordAuthenticationToken(
            new CurrentUser(owner, email, Role.USER), null, List.of());
    mockMvc
        .perform(
            put("/api/v1/workout-sessions/{id}", id)
                .with(authentication(token))
                .header("If-Match", String.valueOf(stampedVersion))
                .contentType(MediaType.APPLICATION_JSON)
                .content(replacement))
        .andExpect(status().isOk());

    // Then
    assertThat(jdbc.queryForMap("SELECT * FROM workout_sessions WHERE id = ?", id))
        .containsEntry("client_updated_at", stamped ? Timestamp.from(CLIENT_UPDATED_AT) : null)
        .containsEntry("client_stamp_version", stamped ? version(id) : null)
        .containsEntry("client_mutation_id", null);
  }

  @Test
  void should_keepTheStampVersion_when_aStampedPatchChangesNothing() throws Exception {
    // Given: a replace stamped T, then an unstamped patch that moves the row on.
    String email = uniqueEmail("session-stamp-echo");
    UUID owner = insertUser(email);
    UUID id = UuidV7.generate();
    workoutSessionService.create(owner, minimal(id), null);
    var token =
        new UsernamePasswordAuthenticationToken(
            new CurrentUser(owner, email, Role.USER), null, List.of());
    mockMvc
        .perform(
            put("/api/v1/workout-sessions/{id}", id)
                .with(authentication(token))
                .header("If-Match", String.valueOf(version(id)))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"performedOn\":\"2026-08-15\",\"clientUpdatedAt\":\"%s\"}"
                        .formatted(CLIENT_UPDATED_AT)))
        .andExpect(status().isOk());
    int stampedVersion = version(id);
    UUID mutationId = UuidV7.generate();
    jdbc.update("UPDATE workout_sessions SET client_mutation_id = ? WHERE id = ?", mutationId, id);
    workoutSessionService.patch(
        owner,
        id,
        stampedVersion,
        new PatchSessionRequest(null, null, null, null, null, "Moved on", null, null));
    int moved = version(id);

    // When: a patch that only echoes the old stamp, so it changes nothing.
    mockMvc
        .perform(
            patch("/api/v1/workout-sessions/{id}", id)
                .with(authentication(token))
                .header("If-Match", String.valueOf(moved))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"clientUpdatedAt\":\"%s\"}".formatted(CLIENT_UPDATED_AT)))
        .andExpect(status().isOk());

    // Then: the old stamp still names the version it wrote, not the one an unstamped write made.
    assertThat(jdbc.queryForMap("SELECT * FROM workout_sessions WHERE id = ?", id))
        .containsEntry("version", moved)
        .containsEntry("client_updated_at", Timestamp.from(CLIENT_UPDATED_AT))
        .containsEntry("client_stamp_version", stampedVersion)
        .containsEntry("client_mutation_id", mutationId);
  }

  @Test
  void should_keepTheStampAndItsVersion_when_completingAndReopening() {
    // Given
    UUID owner = insertUser(uniqueEmail("session-stamp-state"));
    UUID id = UuidV7.generate();
    workoutSessionService.create(
        owner,
        new CreateSessionRequest(
            id,
            LocalDate.parse("2026-08-15"),
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            CLIENT_UPDATED_AT,
            List.of()),
        null);
    int stampedVersion = version(id);

    // When / Then: both transitions advance the row while keeping the original stamp.
    workoutSessionService.complete(owner, id, stampedVersion, new CompleteSessionRequest(null));
    assertTransitionKeptStamp(id, "COMPLETED", stampedVersion, stampedVersion + 1);
    workoutSessionService.reopen(owner, id, stampedVersion + 1);
    assertTransitionKeptStamp(id, "DRAFT", stampedVersion, stampedVersion + 2);
  }

  private void assertTransitionKeptStamp(
      UUID id, String status, int stampedVersion, int currentVersion) {
    assertThat(jdbc.queryForMap("SELECT * FROM workout_sessions WHERE id = ?", id))
        .containsEntry("status", status)
        .containsEntry("version", currentVersion)
        .containsEntry("client_updated_at", Timestamp.from(CLIENT_UPDATED_AT))
        .containsEntry("client_stamp_version", stampedVersion);
  }

  @Test
  void should_writeOnlyTheColumnTheRequestNames_when_patching() {
    // given: a session with every field populated, so any column the patch blanks is visible
    UUID owner = insertUser(uniqueEmail("session-patch-narrow"));
    UUID placeId = insertPlace(owner, "Gym");
    UUID sessionId = UuidV7.generate();
    workoutSessionService.create(
        owner,
        new CreateSessionRequest(
            sessionId,
            LocalDate.parse("2026-08-15"),
            placeId,
            null,
            Instant.parse("2026-08-15T09:00:00Z"),
            null,
            3600,
            (short) 7,
            "Felt strong",
            null,
            CLIENT_UPDATED_AT,
            List.of()),
        null);

    int stampedVersion = version(sessionId);

    // when: only the note is named
    workoutSessionService.patch(
        owner,
        sessionId,
        version(sessionId),
        new PatchSessionRequest(null, null, null, null, null, "Felt tired", null, null));
    entityManager.clear();

    // then: the other columns still hold what create wrote. A patch that treated an absent field
    // as a blanking instruction would have wiped a place, a start time and a client mutation time
    // the request never mentioned, and answered 200.
    Map<String, Object> row =
        jdbc.queryForMap("SELECT * FROM workout_sessions WHERE id = ?", sessionId);
    assertThat(row.get("note")).isEqualTo("Felt tired");
    assertThat(
            jdbc.queryForObject(
                "SELECT performed_on FROM workout_sessions WHERE id = ?",
                LocalDate.class,
                sessionId))
        .isEqualTo(LocalDate.parse("2026-08-15"));
    assertThat(row.get("place_id")).isEqualTo(placeId);
    assertThat(((Number) row.get("duration_seconds")).intValue()).isEqualTo(3600);
    assertThat(((Number) row.get("perceived_effort")).shortValue()).isEqualTo((short) 7);
    assertThat(((Timestamp) row.get("client_updated_at")).toInstant()).isEqualTo(CLIENT_UPDATED_AT);
    assertThat(row)
        .containsEntry("client_stamp_version", stampedVersion)
        .containsEntry("version", stampedVersion + 1);
  }

  @Test
  void should_leaveTheExerciseListUntouched_when_patching() {
    // given: a session with two exercises, each carrying a set. PatchSessionRequest carries no
    // exercises field at all — what is asserted here is that the write path does not touch them on
    // its own initiative, and that the response still reports them in order, sets included.
    UUID owner = insertUser(uniqueEmail("session-patch-children"));
    UUID sessionId = UuidV7.generate();
    UUID first = UuidV7.generate();
    UUID second = UuidV7.generate();
    UUID firstSet = UuidV7.generate();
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
            List.of(
                exercise(first, "Chin Up", (short) 0, List.of(set(firstSet, (short) 0))),
                exercise(second, "Face Pull", (short) 1, List.of()))),
        null);
    List<Map<String, Object>> exercisesBefore = exercises(sessionId);
    List<Map<String, Object>> setsBefore = sets(firstSet);

    // when
    WorkoutSessionResponse response =
        workoutSessionService.patch(
            owner,
            sessionId,
            version(sessionId),
            new PatchSessionRequest(null, null, null, null, null, "Renamed session", null, null));
    entityManager.clear();

    // then: the child rows are byte-for-byte what they were, versions included — a tombstone, a
    // re-order or an idle rewrite would all move something here
    assertThat(exercises(sessionId)).isEqualTo(exercisesBefore);
    assertThat(sets(firstSet)).isEqualTo(setsBefore);

    // and the response carries them, in order, with their sets, because a patch answers with the
    // whole session
    assertThat(response.exercises())
        .extracting(SessionExerciseResponse::id)
        .containsExactly(first, second);
    assertThat(response.exercises().getFirst().sets())
        .extracting(ExerciseSetResponse::id)
        .containsExactly(firstSet);
  }

  /**
   * The patch's version delta, measured rather than assumed: <b>+1</b> when a field changes.
   * Hibernate's own dirty check raises it at the flush; nothing forces it, unlike {@code replace}.
   */
  @Test
  void should_moveTheVersionByOne_when_aPatchChangesAField() {
    // given
    UUID owner = insertUser(uniqueEmail("session-patch-version"));
    UUID sessionId = UuidV7.generate();
    workoutSessionService.create(owner, minimal(sessionId), null);
    int held = version(sessionId);

    // when
    WorkoutSessionResponse response =
        workoutSessionService.patch(
            owner,
            sessionId,
            held,
            new PatchSessionRequest(null, null, null, null, null, "After", null, null));

    // then: the response carries the row's own value, so the client's next If-Match is the one the
    // server will accept
    assertThat(version(sessionId)).isEqualTo(held + 1);
    assertThat(response.version()).isEqualTo(version(sessionId));
  }

  /**
   * The other half of the measurement: a patch naming a field but setting it to the value already
   * stored leaves {@code workout_sessions} clean, Hibernate writes no {@code UPDATE}, and the
   * version stands still — <b>measured: delta 0</b>. Harmless here, unlike it would be for {@code
   * replace}: a patch cannot reach a child, so a session row nothing dirtied is a session nothing
   * changed, and the caller's {@code If-Match} is still an honest description of what they hold.
   */
  @Test
  void should_leaveTheVersionStandingStill_when_aPatchChangesNothing() {
    // given: a session, and a patch naming its own note — the value it already has
    UUID owner = insertUser(uniqueEmail("session-patch-noop"));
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
            "Same note",
            null,
            null,
            List.of()),
        null);
    int held = version(sessionId);

    // when
    WorkoutSessionResponse response =
        workoutSessionService.patch(
            owner,
            sessionId,
            held,
            new PatchSessionRequest(null, null, null, null, null, "Same note", null, null));

    // then
    assertThat(version(sessionId)).isEqualTo(held);
    assertThat(response.version()).isEqualTo(held);

    // and the version the client came in with is still spendable, because nothing spent it
    assertThat(
            workoutSessionService
                .patch(
                    owner,
                    sessionId,
                    held,
                    new PatchSessionRequest(null, null, null, null, null, "Changed", null, null))
                .version())
        .isEqualTo(held + 1);
  }

  private static final EnumSet<PatchSessionRequest.ClearableField> NOTE_ONLY =
      EnumSet.of(PatchSessionRequest.ClearableField.NOTE);

  private static PatchSessionRequest clearing(
      java.util.Set<PatchSessionRequest.ClearableField> fields) {
    return new PatchSessionRequest(null, null, null, null, null, null, null, fields);
  }

  @Test
  void should_storeNull_when_aPatchClearsEveryClearableField() {
    // given: a session with note, place, start, duration and effort all set
    UUID owner = insertUser(uniqueEmail("session-patch-clear-all"));
    UUID placeId = insertPlace(owner, "Gym");
    UUID sessionId = UuidV7.generate();
    workoutSessionService.create(
        owner,
        new CreateSessionRequest(
            sessionId,
            LocalDate.parse("2026-08-15"),
            placeId,
            null,
            Instant.parse("2026-08-15T09:00:00Z"),
            null,
            3600,
            (short) 7,
            "Felt strong",
            null,
            CLIENT_UPDATED_AT,
            List.of()),
        null);

    // when
    workoutSessionService.patch(
        owner,
        sessionId,
        version(sessionId),
        clearing(EnumSet.allOf(PatchSessionRequest.ClearableField.class)));
    entityManager.clear();

    // then: every named column is NULL in the row, and the ones nobody named are untouched
    Map<String, Object> row =
        jdbc.queryForMap("SELECT * FROM workout_sessions WHERE id = ?", sessionId);
    assertThat(row.get("note")).isNull();
    assertThat(row.get("place_id")).isNull();
    assertThat(row.get("started_at")).isNull();
    assertThat(row.get("duration_seconds")).isNull();
    assertThat(row.get("perceived_effort")).isNull();
    assertThat(row.get("performed_on")).isNotNull();
    assertThat(((Timestamp) row.get("client_updated_at")).toInstant()).isEqualTo(CLIENT_UPDATED_AT);
  }

  @Test
  void should_leaveTheVersionStandingStill_when_aPatchClearsAFieldThatIsAlreadyNull() {
    // given: a session whose note is already null
    UUID owner = insertUser(uniqueEmail("session-patch-clear-noop"));
    UUID sessionId = UuidV7.generate();
    workoutSessionService.create(owner, minimal(sessionId), null);
    int held = version(sessionId);

    // when
    WorkoutSessionResponse response =
        workoutSessionService.patch(owner, sessionId, held, clearing(NOTE_ONLY));

    // then: nothing was dirtied, so nothing spent the version
    assertThat(version(sessionId)).isEqualTo(held);
    assertThat(response.version()).isEqualTo(held);
  }

  @Test
  void should_clear_when_theSessionCompletedMoreThanFortyEightHoursAgo() {
    // given: a session completed long outside BR-03's reopen window, with a note
    UUID owner = insertUser(uniqueEmail("session-patch-clear-old"));
    UUID sessionId = UuidV7.generate();
    workoutSessionService.create(
        owner,
        new CreateSessionRequest(
            sessionId,
            LocalDate.parse("2026-08-01"),
            null,
            SessionStatus.COMPLETED,
            null,
            Instant.parse("2026-08-01T10:00:00Z"),
            null,
            null,
            "Old note",
            null,
            null,
            List.of()),
        null);

    // when
    workoutSessionService.patch(owner, sessionId, version(sessionId), clearing(NOTE_ONLY));
    entityManager.clear();

    // then: the note went, the session is still completed
    Map<String, Object> row =
        jdbc.queryForMap("SELECT * FROM workout_sessions WHERE id = ?", sessionId);
    assertThat(row.get("note")).isNull();
    assertThat(row.get("status")).isEqualTo("COMPLETED");
  }

  @Test
  void should_refuseAnotherUsersSession_when_clearing() {
    // given: a session owned by someone else, with a note
    UUID owner = insertUser(uniqueEmail("session-patch-clear-owner"));
    UUID stranger = insertUser(uniqueEmail("session-patch-clear-stranger"));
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
            "Mine",
            null,
            null,
            List.of()),
        null);
    int held = version(sessionId);

    // when / then
    assertThatThrownBy(
            () -> workoutSessionService.patch(stranger, sessionId, held, clearing(NOTE_ONLY)))
        .isInstanceOf(ResourceNotFoundException.class);
    assertThat(
            jdbc.queryForObject(
                "SELECT note FROM workout_sessions WHERE id = ?", String.class, sessionId))
        .isEqualTo("Mine");
  }

  private List<Map<String, Object>> exercises(UUID sessionId) {
    return jdbc.queryForList(
        "SELECT id, order_index, custom_name, version, deleted_at FROM session_exercises"
            + " WHERE session_id = ? ORDER BY order_index",
        sessionId);
  }

  private List<Map<String, Object>> sets(UUID sessionExerciseId) {
    return jdbc.queryForList(
        "SELECT id, set_index, version, deleted_at FROM exercise_sets"
            + " WHERE session_exercise_id = ? ORDER BY set_index",
        sessionExerciseId);
  }

  private int version(UUID sessionId) {
    return jdbc.queryForObject(
        "SELECT version FROM workout_sessions WHERE id = ?", Integer.class, sessionId);
  }

  private static CreateSessionRequest minimal(UUID sessionId) {
    return new CreateSessionRequest(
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
        List.of());
  }

  private static SessionExerciseFields exercise(
      UUID id, String customName, Short orderIndex, List<ExerciseSetFields> sets) {
    return new SessionExerciseFields(
        id,
        null,
        customName,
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

  private static ExerciseSetFields set(UUID id, Short setIndex) {
    return new ExerciseSetFields(
        id,
        setIndex,
        SetType.WORKING,
        null,
        null,
        null,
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
}
