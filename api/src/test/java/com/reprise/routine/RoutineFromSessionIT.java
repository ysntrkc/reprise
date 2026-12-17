package com.reprise.routine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.DuplicateResourceException;
import com.reprise.exception.FieldViolationException;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.fixture.AccessTokens;
import com.reprise.routine.dto.request.CreateRoutineRequest;
import com.reprise.routine.dto.request.DraftRoutineRequest;
import com.reprise.routine.dto.request.RoutineExerciseFields;
import com.reprise.routine.dto.response.RoutineDetailResponse;
import com.reprise.security.JwtService;
import com.reprise.session.SetType;
import com.reprise.session.dto.response.WorkoutSessionResponse;
import com.reprise.user.Role;

import tools.jackson.databind.ObjectMapper;

/**
 * {@link RoutineService#draftFromSession} end to end: the session read through {@link
 * com.reprise.session.SessionReader}, composition through {@link RoutineDraftFactory}, and the
 * write through {@link RoutineService#create}'s own path.
 *
 * <p>The forward leg — session to routine — calls {@link RoutineService} directly, exactly as
 * {@code RoutineApiIT} calls it for the aggregate's other write paths: it is package-private, and
 * this class shares its package. The round-trip test's return leg cannot do the same: {@code
 * SessionWriter} and {@code WorkoutSessionService} are both package-private to {@code
 * com.reprise.session}, deliberately — {@code SessionReader}'s own javadoc records that {@code
 * SessionWriter} has no consumer outside its package and should stay that way. So the return leg
 * goes over real HTTP instead, through {@code MockMvc}, the same tool {@code RoutineApiIT} uses to
 * prove a layer this class cannot reach by direct injection — {@code AutoConfigureMockMvc} and
 * {@code AccessTokens} are both copied from there.
 *
 * <p>Not {@code @Transactional}, matching {@code RoutineApiIT} rather than {@code
 * SessionFromRoutineIT}: a class that drives one of its two legs through the real HTTP filter chain
 * cannot also wrap the whole test in one connection-bound transaction the way a same-package,
 * same-thread service call can, so cleanup is a {@code TRUNCATE} in
 * {@code @BeforeEach}/{@code @AfterEach} instead, exactly as {@code RoutineApiIT} does it.
 */
@AutoConfigureMockMvc
class RoutineFromSessionIT extends AbstractIntegrationTest {

  private static final String WORKOUT_SESSIONS = "/api/v1/workout-sessions";
  private static final String EMAIL = "routine-from-session@example.com";
  private static final String STRANGER_EMAIL = "routine-from-session-stranger@example.com";

  private static final Instant COMPLETED_AT = Instant.parse("2026-08-10T12:00:00Z");
  private static final LocalDate PERFORMED_ON = LocalDate.parse("2026-08-10");

  @Autowired private RoutineService routineService;
  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtService jwtService;
  @Autowired private ObjectMapper objectMapper;

  private UUID userId;

  @BeforeEach
  void emptyTheSystemAndAdmitAUser() {
    // CASCADE reaches workout_sessions, session_exercises, exercise_sets and exercises through
    // their owner/user foreign keys.
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    userId = insertUser(EMAIL);
  }

  @AfterEach
  void emptyTheSystem() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_deriveTargetsFromTheSessionsSets_when_draftingARoutine() {
    // given: a completed session of three 12-rep sets at 40 kg
    UUID exerciseId = insertExercise("Derive Targets Press");
    UUID sessionId = createCompletedSession(userId, exerciseId, 3, (short) 12, "40.00");

    // when
    RoutineDetailResponse routine = routineService.draftFromSession(userId, sessionId, null, false);

    // then
    assertThat(routine.exercises())
        .singleElement()
        .satisfies(
            entry -> {
              assertThat(entry.targetSets()).isEqualTo((short) 3);
              assertThat(entry.targetReps()).isEqualTo("12");
            });
    // spec §4.4: 201 with the full RoutineDetailResponse, "version: 0" — asserted here rather than
    // in RoutineControllerTest, where the service is stubbed and any version the fixture set would
    // pass regardless of what the real write path assigns.
    assertThat(routine.version()).isEqualTo(0);
  }

  @Test
  void should_writeNothing_when_draftingAsADryRun() {
    // Given: a completed session
    UUID exerciseId = insertExercise("Dry Run Press");
    UUID sessionId = createCompletedSession(userId, exerciseId, 3, (short) 10, "30.00");
    int routinesBefore = jdbc.queryForObject("SELECT count(*) FROM routines", Integer.class);

    // When
    RoutineDetailResponse preview = routineService.draftFromSession(userId, sessionId, null, true);

    // Then: a composed body, version 0, and no row in either table
    assertThat(preview.exercises())
        .singleElement()
        .satisfies(e -> assertThat(e.targetSets()).isEqualTo((short) 3));
    assertThat(preview.version()).isZero();
    assertThat(jdbc.queryForObject("SELECT count(*) FROM routines", Integer.class))
        .isEqualTo(routinesBefore)
        .isZero();
    assertThat(jdbc.queryForObject("SELECT count(*) FROM routine_exercises", Integer.class))
        .isZero();
  }

  @Test
  void should_matchTheCreatedRoutine_when_previewAndConfirmShareAnId() {
    // Given
    UUID exerciseId = insertExercise("Same Shape Row");
    UUID sessionId = createCompletedSession(userId, exerciseId, 4, (short) 8, "50.00");
    UUID id = UuidV7.generate();
    DraftRoutineRequest request = new DraftRoutineRequest(id, "Row day", null);

    // When
    RoutineDetailResponse preview =
        routineService.draftFromSession(userId, sessionId, request, true);
    RoutineDetailResponse created =
        routineService.draftFromSession(userId, sessionId, request, false);

    // Then: same id, name and entry targets; only child ids, version and timestamps may differ
    assertThat(created.id()).isEqualTo(id).isEqualTo(preview.id());
    assertThat(created.name()).isEqualTo(preview.name());
    assertThat(
            created.exercises().stream()
                .map(e -> List.of(e.exerciseId(), e.targetSets(), e.targetReps(), e.orderIndex()))
                .toList())
        .isEqualTo(
            preview.exercises().stream()
                .map(e -> List.of(e.exerciseId(), e.targetSets(), e.targetReps(), e.orderIndex()))
                .toList());
  }

  @Test
  void should_refuseAsDuplicate_when_theSameIdIsConfirmedTwice() {
    // Given: one routine already created under the id
    UUID exerciseId = insertExercise("Twice Squat");
    UUID sessionId = createCompletedSession(userId, exerciseId, 3, (short) 5, "100.00");
    DraftRoutineRequest request = new DraftRoutineRequest(UuidV7.generate(), null, null);
    routineService.draftFromSession(userId, sessionId, request, false);

    // When / Then
    assertThatThrownBy(() -> routineService.draftFromSession(userId, sessionId, request, false))
        .isInstanceOf(DuplicateResourceException.class);
    assertThat(jdbc.queryForObject("SELECT count(*) FROM routines", Integer.class)).isEqualTo(1);
  }

  @Test
  void should_refuse_when_theSessionBelongsToAnotherUser() {
    // given
    UUID exerciseId = insertExercise("Stranger Session Press");
    UUID sessionId = createCompletedSession(userId, exerciseId, 1, (short) 10, "20.00");
    UUID stranger = insertUser(STRANGER_EMAIL);

    // when, then
    assertThatThrownBy(() -> routineService.draftFromSession(stranger, sessionId, null, false))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void should_refuse_when_theSessionIsTombstoned() {
    // given
    UUID exerciseId = insertExercise("Tombstoned Session Press");
    UUID sessionId = createCompletedSession(userId, exerciseId, 1, (short) 10, "20.00");
    jdbc.update(
        "UPDATE workout_sessions SET deleted_at = ? WHERE id = ?",
        Timestamp.from(COMPLETED_AT),
        sessionId);

    // when, then
    assertThatThrownBy(() -> routineService.draftFromSession(userId, sessionId, null, false))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  /**
   * {@code draftFromSession} delegates to {@link RoutineService#create}, which runs {@code
   * routineExerciseResolver.requireVisible} unconditionally (spec §4.4 does not list this case, but
   * {@code RoutineService}'s own javadoc asserts it — {@code docs/reprise-api-endpoints.md} now
   * documents it as a real status code). A session logged against an exercise that is later
   * soft-deleted from the catalogue still names that exercise, so the draft is refused rather than
   * silently written with a dangling reference.
   */
  @Test
  void should_refuse_when_theSessionNamesASoftDeletedExercise() {
    // given: a completed session naming an exercise later soft-deleted from the catalogue
    UUID exerciseId = insertExercise("Soft Deleted Press");
    UUID sessionId = createCompletedSession(userId, exerciseId, 1, (short) 10, "20.00");
    jdbc.update("UPDATE exercises SET deleted_at = now() WHERE id = ?", exerciseId);

    // when, then
    assertThatThrownBy(() -> routineService.draftFromSession(userId, sessionId, null, false))
        .isInstanceOf(FieldViolationException.class);
  }

  @Test
  void should_nameItFromTheDate_when_theSessionHasNoNote() {
    // given: no name in the body, and no note on the session
    UUID exerciseId = insertExercise("Nameless Session Press");
    UUID sessionId = createCompletedSession(userId, exerciseId, 1, (short) 10, "20.00");

    // when
    RoutineDetailResponse routine = routineService.draftFromSession(userId, sessionId, null, false);

    // then
    assertThat(routine.name()).isEqualTo("Session of " + PERFORMED_ON);
  }

  /**
   * The whole sub-project's closing argument: session to routine to session reproduces the set
   * shape. The {@code weightKg} assertion below only means something because the weight travels
   * through the last-values history read on the return leg rather than appearing by coincidence —
   * proven manually by temporarily changing the source session's status to {@code DRAFT} (only
   * completed sessions count as history) and confirming this assertion fails; see the task report
   * for that run's genuine output.
   */
  @Test
  void should_reproduceTheSetShape_when_aSessionBecomesARoutineAndThenASessionAgain()
      throws Exception {
    // given — three working sets of 12 at 40 kg, completed so last-values can see them
    UUID exercise = insertExercise("Round Trip Press");
    UUID sessionId = createCompletedSession(userId, exercise, 3, (short) 12, "40.00");

    // when — session -> routine -> session
    RoutineDetailResponse routine = routineService.draftFromSession(userId, sessionId, null, false);
    WorkoutSessionResponse drafted = draftFromRoutine(routine.id());

    // then
    assertThat(routine.exercises())
        .singleElement()
        .satisfies(
            entry -> {
              assertThat(entry.targetSets()).isEqualTo((short) 3);
              assertThat(entry.targetReps()).isEqualTo("12");
            });
    assertThat(drafted.exercises())
        .singleElement()
        .satisfies(
            entry ->
                assertThat(entry.sets())
                    .hasSize(3)
                    .allSatisfy(
                        set -> {
                          assertThat(set.reps()).isEqualTo((short) 12);
                          assertThat(set.weightKg()).isEqualByComparingTo("40.00");
                          assertThat(set.setType()).isEqualTo(SetType.WORKING);
                          assertThat(set.completed()).isFalse();
                        }));
  }

  /**
   * <b>The two routes must agree.</b> Design document §5.3 has the catalogue's {@code
   * is_bodyweight} seed apply when composing "a routine entry <b>or a session exercise</b>", and
   * for one branch only the routine half was wired. The consequence was visible precisely here: a
   * freehand session naming the catalogue's {@code Pullups} stored {@code false}, {@code
   * RoutineDraftFactory.composeExercise} carried that {@code false} through — {@code
   * SessionExerciseResponse.bodyweight} is a primitive, so it autoboxes non-null and {@code
   * RoutineExerciseResolver.withSeededBodyweight} correctly declined to override it — and the
   * drafted routine stored {@code false} where the identical entry sent to {@code POST /routines}
   * stored {@code true}. Same user, same exercise, two supported routes, two stored flags.
   *
   * <p>The session leg goes over real HTTP for this class's own stated reason: {@code
   * WorkoutSessionService} is package-private to {@code com.reprise.session}. That is what makes
   * this the right home for the assertion — it is the only test that can see both routes at once.
   */
  @Test
  void should_agreeOnTheBodyweightFlag_when_aSessionIsWrittenAndThenDraftedIntoARoutine()
      throws Exception {
    // given: a catalogue exercise the feed calls "body only"
    UUID pullUp = insertBodyweightExercise("Seed Parity Pullups");
    UUID sessionId = UuidV7.generate();
    UUID entryId = UuidV7.generate();

    // when: a freehand session names it and says nothing about the flag
    WorkoutSessionResponse session = createSessionOverHttp(sessionId, entryId, pullUp);

    // then: the session write path seeded it from the catalogue
    assertThat(session.exercises())
        .singleElement()
        .satisfies(e -> assertThat(e.bodyweight()).isTrue());

    // and: a routine drafted from that session agrees, rather than inheriting an unseeded false
    RoutineDetailResponse drafted = routineService.draftFromSession(userId, sessionId, null, false);
    assertThat(drafted.exercises())
        .singleElement()
        .satisfies(e -> assertThat(e.bodyweight()).isTrue());

    // and: so does the identical entry created directly through POST /routines — the comparison
    // the defect this test pins was measured against
    UUID directEntryId = UuidV7.generate();
    RoutineDetailResponse direct =
        routineService.create(
            userId,
            new CreateRoutineRequest(
                UuidV7.generate(),
                "Seed Parity Routine",
                null,
                null,
                null,
                List.of(
                    new RoutineExerciseFields(
                        directEntryId,
                        pullUp,
                        null,
                        (short) 0,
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
                        null))),
            null);
    assertThat(direct.exercises())
        .singleElement()
        .satisfies(e -> assertThat(e.bodyweight()).isTrue());
  }

  /**
   * {@code POST /workout-sessions} over real HTTP, with one entry that omits {@code bodyweight}.
   */
  private WorkoutSessionResponse createSessionOverHttp(
      UUID sessionId, UUID entryId, UUID exerciseId) throws Exception {
    String body =
        ("{\"id\":\"%s\",\"performedOn\":\"%s\",\"exercises\":[{\"id\":\"%s\","
                + "\"exerciseId\":\"%s\",\"orderIndex\":0,\"kind\":\"STRENGTH\"}]}")
            .formatted(sessionId, PERFORMED_ON, entryId, exerciseId);
    MvcResult result =
        mockMvc
            .perform(
                post(WORKOUT_SESSIONS)
                    .header("Authorization", bearer())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(body))
            .andExpect(status().isCreated())
            .andReturn();
    return objectMapper.readValue(
        result.getResponse().getContentAsString(), WorkoutSessionResponse.class);
  }

  /** A global catalogue row carrying the feed's own {@code "body only"} equipment value. */
  private UUID insertBodyweightExercise(String name) {
    UUID id = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO exercises (id, owner_id, name, name_normalized, equipment, primary_muscles,
                               secondary_muscles, image_paths, source, created_at, updated_at)
        VALUES (?, NULL, ?, ?, 'body only', '{}', '{}', '{}', 'FREE_EXERCISE_DB', now(), now())
        """,
        id,
        name,
        name.toLowerCase(Locale.ROOT));
    return id;
  }

  /** The return leg: {@code POST /workout-sessions/from-routine/{routineId}} over real HTTP. */
  private WorkoutSessionResponse draftFromRoutine(UUID routineId) throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                post(WORKOUT_SESSIONS + "/from-routine/{routineId}", routineId)
                    .header("Authorization", bearer()))
            .andExpect(status().isCreated())
            .andReturn();
    return objectMapper.readValue(
        result.getResponse().getContentAsString(), WorkoutSessionResponse.class);
  }

  private String bearer() {
    return "Bearer " + AccessTokens.forStoredUser(jdbc, jwtService, userId, EMAIL, Role.USER);
  }

  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Routine From Session Probe");
    return id;
  }

  /** Global (no {@code owner_id}), so it is visible to any caller {@code create}'s check runs. */
  private UUID insertExercise(String name) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO exercises (id, name, name_normalized, source) VALUES (?, ?, ?, 'USER')",
        id,
        name,
        name.toLowerCase());
    return id;
  }

  /**
   * Ruling B: {@code RoutineDraftFactory.composeExercise} hardcoded both {@code supersetGroup} and
   * {@code bodyweight} to {@code null} when drafting a routine FROM a session — the direction this
   * class exercises. A routine drafted from a session that silently loses its pairings and its
   * bodyweight flags is data loss on a route the product already advertises.
   *
   * <p>The session carries <b>two</b> adjacent entries sharing one key, not one — {@code create}'s
   * write path now runs {@code SupersetGroups.clearDangling} exactly as {@code replace}'s always
   * has (an earlier version of this test used a single, unpaired entry, which relied on the create
   * path's failure to clear a key nothing adjacent shared; that hole is closed, so a single entry
   * would now correctly come back with a cleared key and prove nothing about carriage). A genuine
   * pair is what proves the value survives the draft rather than being cleared as dangling.
   */
  @Test
  void should_carryBodyweightAndSupersetGroup_when_draftingARoutineFromASession() {
    // given: a completed session whose two adjacent entries share a superset key, the first also
    // marked bodyweight
    UUID first = insertExercise("Ring Dip");
    UUID second = insertExercise("Bar Muscle-Up");
    UUID group = UuidV7.generate();
    UUID sessionId = createBodyweightSupersetSession(userId, first, second, group);

    // when
    RoutineDetailResponse routine = routineService.draftFromSession(userId, sessionId, null, false);

    // then: the pairing and the bodyweight flag both survive the draft
    assertThat(routine.exercises())
        .hasSize(2)
        .allSatisfy(entry -> assertThat(entry.supersetGroup()).isEqualTo(group));
    // and: the flag is carried per entry, not hardcoded true for the whole draft — the second
    // entry's own false must survive alongside the first entry's own true
    assertThat(routine.exercises().get(0).bodyweight()).isTrue();
    assertThat(routine.exercises().get(1).bodyweight()).isFalse();
  }

  /**
   * A completed session whose two adjacent entries share a superset key, the first also marked
   * bodyweight — a genuine pair, so the key is one an adjacent entry shares rather than dangling.
   */
  private UUID createBodyweightSupersetSession(
      UUID user, UUID firstExerciseId, UUID secondExerciseId, UUID group) {
    UUID sessionId = UuidV7.generate();
    jdbc.update(
        "INSERT INTO workout_sessions (id, user_id, performed_on, status, completed_at) "
            + "VALUES (?, ?, ?, 'COMPLETED', ?)",
        sessionId,
        user,
        PERFORMED_ON,
        Timestamp.from(COMPLETED_AT));
    jdbc.update(
        "INSERT INTO session_exercises (id, session_id, exercise_id, order_index, kind, "
            + "is_bodyweight, superset_group) VALUES (?, ?, ?, 0, 'STRENGTH', true, ?)",
        UuidV7.generate(),
        sessionId,
        firstExerciseId,
        group);
    jdbc.update(
        "INSERT INTO session_exercises (id, session_id, exercise_id, order_index, kind, "
            + "is_bodyweight, superset_group) VALUES (?, ?, ?, 1, 'STRENGTH', false, ?)",
        UuidV7.generate(),
        sessionId,
        secondExerciseId,
        group);
    return sessionId;
  }

  private UUID createCompletedSession(
      UUID user, UUID exerciseId, int setCount, short reps, String weightKg) {
    UUID sessionId = UuidV7.generate();
    jdbc.update(
        "INSERT INTO workout_sessions (id, user_id, performed_on, status, completed_at) "
            + "VALUES (?, ?, ?, 'COMPLETED', ?)",
        sessionId,
        user,
        PERFORMED_ON,
        Timestamp.from(COMPLETED_AT));
    UUID sessionExerciseId = UuidV7.generate();
    jdbc.update(
        "INSERT INTO session_exercises (id, session_id, exercise_id, order_index, kind) "
            + "VALUES (?, ?, ?, 0, 'STRENGTH')",
        sessionExerciseId,
        sessionId,
        exerciseId);
    for (short i = 0; i < setCount; i++) {
      jdbc.update(
          "INSERT INTO exercise_sets (id, session_exercise_id, set_index, set_type, reps, "
              + "weight_kg) VALUES (?, ?, ?, 'WORKING', ?, ?)",
          UuidV7.generate(),
          sessionExerciseId,
          i,
          reps,
          new BigDecimal(weightKg));
    }
    return sessionId;
  }
}
