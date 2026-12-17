package com.reprise.session;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.test.context.TestSecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.reprise.common.dto.CursorPage;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.FieldViolationException;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.security.CurrentUser;
import com.reprise.session.dto.request.PatchSessionRequest;
import com.reprise.session.dto.response.ExerciseSetResponse;
import com.reprise.session.dto.response.LastValuesResponse;
import com.reprise.session.dto.response.SessionExerciseResponse;
import com.reprise.session.dto.response.WorkoutSessionResponse;
import com.reprise.session.dto.response.WorkoutSessionSummary;
import com.reprise.user.Role;

/**
 * A web slice does not load {@code SecurityConfig}, so without {@code addFilters = false} these
 * requests would meet Boot's default chain and answer 401 before the controller ran — the identical
 * reason {@code RoutineControllerTest} gives for the same annotation. The principal goes into the
 * holder directly, as that class does.
 *
 * <p>A {@code @MockitoBean} service returns a stub, so nothing here proves a service-layer rule —
 * that is what {@code WorkoutSessionServiceCreateTest} and its siblings are for. This class stays
 * to transport concerns: routing, status codes, header wiring, strict query-parameter binding and
 * the {@code @Valid} cascade two levels deep into a set.
 */
@WebMvcTest(controllers = WorkoutSessionController.class)
@AutoConfigureMockMvc(addFilters = false)
class WorkoutSessionControllerTest {

  private static final UUID USER = UUID.fromString("018f2c00-0000-7000-8000-0000000000aa");
  private static final UUID SESSION = UUID.fromString("018f2c00-0000-7000-8000-0000000000c1");
  private static final UUID ROUTINE = UUID.fromString("018f2c00-0000-7000-8000-0000000000d1");
  private static final UUID PLACE = UUID.fromString("018f2c00-0000-7000-8000-0000000000f1");
  private static final UUID OTHER_PLACE = UUID.fromString("018f2c00-0000-7000-8000-0000000000f2");
  private static final String EXERCISE_ID = "018f2c00-0000-7000-8000-0000000000e1";

  private static final String SESSIONS = "/api/v1/workout-sessions";
  private static final String ONE_SESSION = "/api/v1/workout-sessions/{id}";
  private static final String COMPLETE_SESSION = "/api/v1/workout-sessions/{id}/complete";
  private static final String REOPEN_SESSION = "/api/v1/workout-sessions/{id}/reopen";
  private static final String FROM_ROUTINE = "/api/v1/workout-sessions/from-routine/{routineId}";

  @Autowired private MockMvc mockMvc;
  @MockitoBean private WorkoutSessionService workoutSessionService;

  @BeforeEach
  void signIn() {
    TestSecurityContextHolder.setAuthentication(
        new UsernamePasswordAuthenticationToken(
            new CurrentUser(USER, "ada@example.com", Role.USER), null, List.of()));
  }

  /** The holder is thread-local and this thread runs every other test in the class. */
  @AfterEach
  void forgetTheCaller() {
    TestSecurityContextHolder.clearContext();
  }

  @ParameterizedTest
  @MethodSource("invalidPerSetPlans")
  void should_return400_when_perSetPlanFailsValidation(String plan, String field) throws Exception {
    String body =
        "{\"performedOn\":\"2026-10-17\",\"exercises\":[{\"customName\":\"Press\","
            + "\"kind\":\"STRENGTH\",\"targetSetReps\":"
            + plan
            + "}]}";
    mockMvc
        .perform(post(SESSIONS).contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value(field));
    mockMvc
        .perform(
            put(ONE_SESSION, SESSION)
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value(field));
    verify(workoutSessionService, never()).create(any(), any(), isNull());
    verify(workoutSessionService, never())
        .replace(any(), any(), any(Integer.class), any(), isNull());
  }

  private static Stream<Arguments> invalidPerSetPlans() {
    return Stream.of(
        Arguments.of("[]", "exercises[0].targetSetReps"),
        Arguments.of(
            "[" + String.join(",", Collections.nCopies(101, "\"8\"")) + "]",
            "exercises[0].targetSetReps"),
        Arguments.of("[\" \"]", "exercises[0].targetSetReps[0]"),
        Arguments.of("[\"" + "x".repeat(21) + "\"]", "exercises[0].targetSetReps[0]"));
  }

  private static WorkoutSessionResponse detail(UUID id, List<SessionExerciseResponse> exercises) {
    return new WorkoutSessionResponse(
        id,
        null,
        LocalDate.parse("2026-08-15"),
        PLACE,
        SessionStatus.DRAFT,
        null,
        null,
        null,
        null,
        null,
        0,
        Instant.parse("2026-08-15T09:00:00Z"),
        exercises,
        null);
  }

  private static SessionExerciseResponse exercise(
      UUID id, String customName, int orderIndex, List<ExerciseSetResponse> sets) {
    return new SessionExerciseResponse(
        id,
        null,
        customName,
        (short) orderIndex,
        SessionExerciseKind.STRENGTH,
        null,
        false,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        sets);
  }

  /** A set rated on one of the two effort scales; the other stays null, as the CHECK requires. */
  private static ExerciseSetResponse setRated(
      UUID id, int setIndex, BigDecimal rir, BigDecimal rpe) {
    return new ExerciseSetResponse(
        id,
        (short) setIndex,
        SetType.WORKING,
        null,
        null,
        null,
        false,
        null,
        null,
        null,
        rir,
        rpe,
        null,
        false,
        null);
  }

  /**
   * A set keeps the scale it was logged in. Nothing converts RPE 8.5 into RIR 1.5 on the way out: a
   * history that mixes the two scales is the normal case and must read back as it was written.
   */
  @Test
  void should_returnTheSetsOwnScale_when_aSetIsLoggedInRpe() throws Exception {
    // given: a stored set rated on the RPE scale, with RIR absent
    UUID setId = UuidV7.generate();
    given(workoutSessionService.get(USER, SESSION))
        .willReturn(
            detail(
                SESSION,
                List.of(
                    exercise(
                        UuidV7.generate(),
                        "Bench Press",
                        0,
                        List.of(setRated(setId, 0, null, new BigDecimal("8.5")))))));

    // when / then: the response reports rpe and leaves rir null — no conversion either way
    mockMvc
        .perform(get(ONE_SESSION, SESSION))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.exercises[0].sets[0].rpe").value(8.5))
        .andExpect(jsonPath("$.exercises[0].sets[0].rir").doesNotExist());
  }

  /**
   * A routine is editable after the fact, so what a session asked for is recorded on the session
   * itself rather than read back from the routine as it stands today.
   */
  @Test
  void should_roundTripTheTargets_when_aSessionRecordsWhatWasAsked() throws Exception {
    // given: an entry prescribing 3 x 8 at 80 kg with 90 s rest
    SessionExerciseResponse exerciseWithTargets =
        new SessionExerciseResponse(
            UuidV7.generate(),
            null,
            "Bench Press",
            (short) 0,
            SessionExerciseKind.STRENGTH,
            null,
            false,
            (short) 3,
            (short) 8,
            null,
            new BigDecimal("80.00"),
            null,
            (short) 90,
            null,
            List.of());
    given(workoutSessionService.get(USER, SESSION))
        .willReturn(detail(SESSION, List.of(exerciseWithTargets)));

    // when / then
    mockMvc
        .perform(get(ONE_SESSION, SESSION))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.exercises[0].targetSets").value(3))
        .andExpect(jsonPath("$.exercises[0].targetReps").value(8))
        .andExpect(jsonPath("$.exercises[0].targetWeightKg").value(80.00))
        .andExpect(jsonPath("$.exercises[0].targetRestSeconds").value(90));
  }

  /**
   * Null here means unjudgeable, not missed — a session logged freehand carried no prescription,
   * and F-21 must be able to tell that apart from a prescription that was missed.
   */
  @Test
  void should_leaveTheTargetsNull_when_aSessionIsLoggedWithoutARoutine() throws Exception {
    // given: a freehand session — nothing prescribed it
    given(workoutSessionService.get(USER, SESSION))
        .willReturn(
            detail(SESSION, List.of(exercise(UuidV7.generate(), "Bench Press", 0, List.of()))));

    // when / then: absent, not zero
    mockMvc
        .perform(get(ONE_SESSION, SESSION))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.exercises[0].targetSets").doesNotExist())
        .andExpect(jsonPath("$.exercises[0].targetReps").doesNotExist());
  }

  private static ExerciseSetResponse set(UUID id, int setIndex) {
    return new ExerciseSetResponse(
        id,
        (short) setIndex,
        SetType.WORKING,
        null,
        null,
        null,
        false,
        null,
        null,
        null,
        null,
        null,
        null,
        false,
        null);
  }

  @Test
  void should_return201WithLocationAndBody_when_creatingASession() throws Exception {
    // given
    UUID id = UuidV7.generate();
    given(workoutSessionService.create(eq(USER), any(), isNull()))
        .willReturn(detail(id, List.of()));

    // when / then
    mockMvc
        .perform(
            post(SESSIONS)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"id\":\"%s\",\"performedOn\":\"2026-08-15\",\"placeId\":\"%s\"}"
                        .formatted(id, PLACE)))
        .andExpect(status().isCreated())
        .andExpect(header().string("Location", SESSIONS + "/" + id))
        .andExpect(jsonPath("$.placeId").value(PLACE.toString()));
  }

  /**
   * The cascade reaches the second level: an over-long {@code repsLabel} nested inside a set inside
   * an exercise. Both {@code CreateSessionRequest.exercises} and {@code SessionExerciseFields.sets}
   * have to carry {@code @Valid} for this to fire — proving the record's own bound alone (as {@code
   * ExerciseSetFields} carries no test of its own) says nothing about whether the cascade actually
   * reaches it through this controller, the same reasoning {@code
   * RoutineControllerTest#should_return400AndCreateNothing_when_aNestedCustomNameIsOverLong} gives
   * for its own, one level shallower.
   *
   * <p><b>Verified by mutation</b> (Task 13, Step 5): with {@code @Valid} removed from {@code
   * SessionExerciseFields.sets}, two tests turn red, not this one alone — this test as a 500
   * ({@code create} dereferences {@code created.id()} on the unstubbed mock's null return), and
   * {@code should_return400AndReplaceNothing_when_aNestedRepsLabelIsOverLong} as a 200 with an
   * empty body ({@code replace} returns the mock's null result directly instead). Restored, then
   * with {@code @Valid} removed from {@code CreateSessionRequest.exercises} alone, only this test
   * reds — again as a 500, for the same reason, because with the outer cascade gone the inner one
   * is never reached to remove independently. Both mutation results are recorded in full in the
   * task report, not in this file.
   */
  @Test
  void should_return400AndCreateNothing_when_aNestedRepsLabelIsOverLong() throws Exception {
    // given: repsLabel maps to varchar(20)
    String tooLong = "x".repeat(21);
    String body =
        ("{\"performedOn\":\"2026-08-15\",\"exercises\":[{\"id\":\"%s\",\"customName\":\"Bench\","
                + "\"orderIndex\":0,\"kind\":\"STRENGTH\",\"sets\":[{\"id\":\"%s\","
                + "\"setIndex\":0,\"setType\":\"WORKING\",\"repsLabel\":\"%s\"}]}]}")
            .formatted(UuidV7.generate(), UuidV7.generate(), tooLong);

    // when / then
    mockMvc
        .perform(post(SESSIONS).contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("exercises[0].sets[0].repsLabel"));
    verify(workoutSessionService, never()).create(any(), any(), isNull());
  }

  /**
   * {@code ExerciseSetFields.MAX_SETS_PER_EXERCISE} is 100 and, unlike {@code
   * SessionExerciseFields.MAX_EXERCISES_PER_SESSION}, was not wired to a {@code @Size} on {@code
   * SessionExerciseFields.sets} — a payload could name an unbounded number of sets on one exercise,
   * which at {@code DenseOrder}'s {@code short} counter wraps into a 500 rather than reaching this
   * 400. This proves the bound now in place, at the field the {@code @Size} sits on: {@code
   * exercises[0].sets}, not an indexed set within it, because the violation is on the list itself.
   */
  @Test
  void should_return400AndCreateNothing_when_theSetListExceedsTheMax() throws Exception {
    // given: MAX_SETS_PER_EXERCISE is 100, so 101 sets is one over
    String sets = String.join(",", Collections.nCopies(101, "{}"));
    String body =
        ("{\"performedOn\":\"2026-08-15\",\"exercises\":[{\"id\":\"%s\",\"customName\":\"Bench\","
                + "\"orderIndex\":0,\"kind\":\"STRENGTH\",\"sets\":[%s]}]}")
            .formatted(UuidV7.generate(), sets);

    // when / then
    mockMvc
        .perform(post(SESSIONS).contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("exercises[0].sets"));
    verify(workoutSessionService, never()).create(any(), any(), isNull());
  }

  /**
   * R12: {@code chk_sessions_effort} bounds {@code perceived_effort} to 1–10; without {@code @Min}
   * / {@code @Max} on {@code CreateSessionRequest.perceivedEffort} an out-of-range value would
   * reach that CHECK constraint and surface as a 409 {@code DUPLICATE_RESOURCE} rather than this
   * 400, now that this controller binds the body with {@code @Valid} — the same
   * wrong-status-for-the-wrong-reason {@code ExerciseSetFields} already documents for its own
   * bound.
   */
  @Test
  void should_return400AndCreateNothing_when_perceivedEffortIsOutOfRange() throws Exception {
    // given: chk_sessions_effort admits only 1..10
    String body = "{\"performedOn\":\"2026-08-15\",\"perceivedEffort\":11}";

    // when / then
    mockMvc
        .perform(post(SESSIONS).contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("perceivedEffort"));
    verify(workoutSessionService, never()).create(any(), any(), isNull());
  }

  /**
   * {@code chk_sets_effort_scale} refuses a row carrying both {@code rir} and {@code rpe} — the
   * same judgement read from opposite ends, not two independent ratings. Without
   * {@code @SingleEffortScale} on {@code ExerciseSetFields} that reaches the database as a 409
   * {@code DUPLICATE_RESOURCE} instead of this 400, the same wrong-status-for-the-wrong-reason
   * {@code ExerciseSetFields}'s own javadoc documents for its length bounds.
   */
  @Test
  void should_return400AndCreateNothing_when_aSetCarriesBothRirAndRpe() throws Exception {
    // given: RIR 2 and RPE 8 on the one set — the same judgement written twice
    String body =
        ("{\"performedOn\":\"2026-08-15\",\"exercises\":[{\"id\":\"%s\",\"customName\":\"Bench\","
                + "\"orderIndex\":0,\"kind\":\"STRENGTH\",\"sets\":[{\"id\":\"%s\","
                + "\"setIndex\":0,\"setType\":\"WORKING\",\"rir\":2,\"rpe\":8}]}]}")
            .formatted(UuidV7.generate(), UuidV7.generate());

    // when / then
    mockMvc
        .perform(post(SESSIONS).contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("exercises[0].sets[0]"));
    verify(workoutSessionService, never()).create(any(), any(), isNull());
  }

  /**
   * {@code chk_sets_rpe} bounds {@code rpe} to 6–10 — the floor is a convention about which sets
   * are worth rating at all, not a real zero the way RIR's is. Without
   * {@code @DecimalMin}/{@code @DecimalMax} on {@code ExerciseSetFields.rpe} an out-of-range value
   * would reach that CHECK constraint and surface as a 409 rather than this 400.
   */
  @Test
  void should_return400AndCreateNothing_when_rpeIsBelowItsFloor() throws Exception {
    // given: RPE 3 — below the scale's floor of 6
    String body =
        ("{\"performedOn\":\"2026-08-15\",\"exercises\":[{\"id\":\"%s\",\"customName\":\"Bench\","
                + "\"orderIndex\":0,\"kind\":\"STRENGTH\",\"sets\":[{\"id\":\"%s\","
                + "\"setIndex\":0,\"setType\":\"WORKING\",\"rpe\":3}]}]}")
            .formatted(UuidV7.generate(), UuidV7.generate());

    // when / then
    mockMvc
        .perform(post(SESSIONS).contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("exercises[0].sets[0].rpe"));
    verify(workoutSessionService, never()).create(any(), any(), isNull());
  }

  /**
   * {@code chk_sets_rir} bounds {@code rir} to 0–10, and predates the RPE scale entirely. It is
   * reachable from a client for exactly the reason {@code chk_sets_rpe} was until
   * {@code @DecimalMin}/{@code @DecimalMax} landed on {@code ExerciseSetFields.rpe}: an
   * out-of-range value passed validation, reached the CHECK, and surfaced as a 409 {@code
   * DUPLICATE_RESOURCE} naming no field at all. The same annotations on {@code rir} give this 400
   * instead, so the two scales answer a client mistake identically.
   */
  @Test
  void should_return400AndCreateNothing_when_rirIsAboveItsCeiling() throws Exception {
    // given: RIR 12 — above the scale's ceiling of 10
    String body =
        ("{\"performedOn\":\"2026-08-15\",\"exercises\":[{\"id\":\"%s\",\"customName\":\"Bench\","
                + "\"orderIndex\":0,\"kind\":\"STRENGTH\",\"sets\":[{\"id\":\"%s\","
                + "\"setIndex\":0,\"setType\":\"WORKING\",\"rir\":12}]}]}")
            .formatted(UuidV7.generate(), UuidV7.generate());

    // when / then
    mockMvc
        .perform(post(SESSIONS).contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("exercises[0].sets[0].rir"));
    verify(workoutSessionService, never()).create(any(), any(), isNull());
  }

  /**
   * Both effort columns are {@code numeric(3,1)}, so a value carrying a second decimal is rounded
   * by Postgres on the way in. Nothing in the write path re-reads the row, so the {@code 201} body
   * — built from the managed entity — would echo {@code 7.55} while the next {@code GET} answered
   * {@code 7.6}. {@code @Digits(integer = 2, fraction = 1)} refuses the value at the boundary
   * instead, so a client is told rather than silently corrected.
   */
  @Test
  void should_return400AndCreateNothing_when_rpeCarriesMorePrecisionThanTheColumn()
      throws Exception {
    // given: RPE 7.55 — in range, but finer than numeric(3,1) can store
    String body =
        ("{\"performedOn\":\"2026-08-15\",\"exercises\":[{\"id\":\"%s\",\"customName\":\"Bench\","
                + "\"orderIndex\":0,\"kind\":\"STRENGTH\",\"sets\":[{\"id\":\"%s\","
                + "\"setIndex\":0,\"setType\":\"WORKING\",\"rpe\":7.55}]}]}")
            .formatted(UuidV7.generate(), UuidV7.generate());

    // when / then
    mockMvc
        .perform(post(SESSIONS).contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("exercises[0].sets[0].rpe"));
    verify(workoutSessionService, never()).create(any(), any(), isNull());
  }

  @Test
  void should_return200AndTheBoundCriteria_when_theHistoryIsSearched() throws Exception {
    // given
    CursorPage<WorkoutSessionSummary> page =
        new CursorPage<>(
            List.of(
                new WorkoutSessionSummary(
                    SESSION,
                    LocalDate.parse("2026-08-15"),
                    PLACE,
                    SessionStatus.DRAFT,
                    2,
                    0,
                    Instant.parse("2026-08-15T09:00:00Z"))),
            "Zm9vYmFy",
            true);
    given(workoutSessionService.list(any(), any())).willReturn(page);
    UUID placeId = UuidV7.generate();

    // when / then
    mockMvc
        .perform(get(SESSIONS).param("placeId", placeId.toString()).param("limit", "25"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].id").value(SESSION.toString()))
        // the summary carries the place too, and nothing else asserted it after the cutover
        .andExpect(jsonPath("$.items[0].placeId").value(PLACE.toString()))
        .andExpect(jsonPath("$.nextCursor").value("Zm9vYmFy"))
        .andExpect(jsonPath("$.hasMore").value(true));

    // and: the caller's own id, taken from the principal and never from a parameter, together with
    // every filter the query string carried
    verify(workoutSessionService)
        .list(USER, new SessionSearchCriteria(null, null, placeId, null, null, null, null, 25));
  }

  @Test
  void should_return400AndSearchNothing_when_anUnknownParameterIsSent() throws Exception {
    // given: Spring drops an unknown @RequestParam silently, and a client that misspelt a filter
    // would otherwise be shown unfiltered history as though it had been filtered

    // when / then
    mockMvc
        .perform(get(SESSIONS).param("statuss", "DRAFT"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    verify(workoutSessionService, never()).list(any(), any());
  }

  @Test
  void should_return400AndSearchNothing_when_aKnownParameterIsSentTwice() throws Exception {
    // given: taking the first value would be the server guessing which of the two the client meant

    // when / then
    mockMvc
        .perform(
            get(SESSIONS)
                .param("placeId", PLACE.toString())
                .param("placeId", OTHER_PLACE.toString()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    verify(workoutSessionService, never()).list(any(), any());
  }

  @Test
  void should_return400AndSearchNothing_when_statusIsNotAValidValue() throws Exception {
    // given / when / then: SessionStatus.valueOf refuses rather than silently ignoring the filter

    // when / then
    mockMvc
        .perform(get(SESSIONS).param("status", "yes"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    verify(workoutSessionService, never()).list(any(), any());
  }

  @Test
  void should_return200AndTheExercisesAndSetsInOrder_when_aSessionIsRead() throws Exception {
    // given: two exercises, the second carrying two sets, all stubbed in a specific order — this
    // fails if the controller or its serialisation silently re-sorted either level
    UUID firstExercise = UuidV7.generate();
    UUID secondExercise = UuidV7.generate();
    UUID firstSet = UuidV7.generate();
    UUID secondSet = UuidV7.generate();
    given(workoutSessionService.get(USER, SESSION))
        .willReturn(
            detail(
                SESSION,
                List.of(
                    exercise(firstExercise, "Sled Push", 0, List.of()),
                    exercise(
                        secondExercise,
                        "Farmer Carry",
                        1,
                        List.of(set(firstSet, 0), set(secondSet, 1))))));

    // when / then
    mockMvc
        .perform(get(ONE_SESSION, SESSION))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.exercises[0].customName").value("Sled Push"))
        .andExpect(jsonPath("$.exercises[1].customName").value("Farmer Carry"))
        .andExpect(jsonPath("$.exercises[1].sets[0].id").value(firstSet.toString()))
        .andExpect(jsonPath("$.exercises[1].sets[1].id").value(secondSet.toString()));
  }

  @Test
  void should_return404_when_theSessionIsNotVisible() throws Exception {
    // given: absent, tombstoned and another user's session are one answer
    given(workoutSessionService.get(USER, SESSION))
        .willThrow(new ResourceNotFoundException("Session not found"));

    // when / then
    mockMvc
        .perform(get(ONE_SESSION, SESSION))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
  }

  @Test
  void should_return400AndCreateNothing_when_weightHasThreeDecimals() throws Exception {
    // Given
    String body =
        """
        {"performedOn":"2026-09-30","exercises":[{"customName":"Bench",
        "sets":[{"weightKg":-20.251}]}]}
        """;

    // When / Then
    mockMvc
        .perform(post(SESSIONS).contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("exercises[0].sets[0].weightKg"));
    verify(workoutSessionService, never()).create(any(), any(), isNull());
  }

  @Test
  void should_return400AndReplaceNothing_when_weightHasThreeDecimals() throws Exception {
    // Given
    String body =
        """
        {"performedOn":"2026-09-30","exercises":[{"customName":"Bench",
        "sets":[{"weightKg":20.251}]}]}
        """;

    // When / Then
    mockMvc
        .perform(
            put(ONE_SESSION, SESSION)
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("exercises[0].sets[0].weightKg"));
    verify(workoutSessionService, never())
        .replace(any(), any(), any(Integer.class), any(), isNull());
  }

  @Test
  void should_return200_when_replacingASession() throws Exception {
    // given
    given(workoutSessionService.replace(eq(USER), eq(SESSION), eq(0), any(), isNull()))
        .willReturn(detail(SESSION, List.of()));

    // when / then
    mockMvc
        .perform(
            put(ONE_SESSION, SESSION)
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"performedOn\":\"2026-08-15\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.placeId").value(PLACE.toString()));
  }

  @Test
  void should_return422_when_theReopenWindowHasElapsedOnReplace() throws Exception {
    // given
    given(workoutSessionService.replace(eq(USER), eq(SESSION), eq(0), any(), isNull()))
        .willThrow(new ReopenWindowClosedException());

    // when / then
    mockMvc
        .perform(
            put(ONE_SESSION, SESSION)
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"performedOn\":\"2026-08-15\"}"))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.code").value("BUSINESS_RULE_VIOLATION"))
        .andExpect(jsonPath("$.detail").value(ReopenWindowClosedException.MESSAGE));
  }

  @Test
  void should_return400_when_ifMatchIsMissingOnReplace() throws Exception {
    // given / when / then: BR-07 makes If-Match mandatory on every conditional write
    mockMvc
        .perform(
            put(ONE_SESSION, SESSION)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"performedOn\":\"2026-08-15\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.detail").value("If-Match header is required"));
    verify(workoutSessionService, never())
        .replace(any(), any(), any(Integer.class), any(), isNull());
  }

  /**
   * Proves {@code @Valid} on the controller's own {@code replace} method (Task 13, Step 6), not on
   * {@code ReplaceSessionRequest} or {@code SessionExerciseFields} directly — a body a
   * mocked-service test would happily forward is what makes this a controller test. <b>Verified by
   * mutation</b>: with {@code @Valid} removed from {@code WorkoutSessionController.replace}, two
   * tests turn red, not this one alone — this one as a 200 with an empty body, not a 500, because
   * {@code replace} returns the mock's (unstubbed, null) result directly and nothing in the
   * controller dereferences it before serialisation, and {@code
   * should_return400AndReplaceNothing_when_perceivedEffortIsOutOfRange} the same way, for the same
   * reason. Both results are recorded in full in the task report.
   */
  @Test
  void should_return400AndReplaceNothing_when_aNestedRepsLabelIsOverLong() throws Exception {
    // given: same cascade Step 5 already proved on create, now sent through PUT
    String tooLong = "x".repeat(21);
    String body =
        ("{\"performedOn\":\"2026-08-15\",\"exercises\":[{\"id\":\"%s\",\"customName\":\"Bench\","
                + "\"orderIndex\":0,\"kind\":\"STRENGTH\",\"sets\":[{\"id\":\"%s\","
                + "\"setIndex\":0,\"setType\":\"WORKING\",\"repsLabel\":\"%s\"}]}]}")
            .formatted(UuidV7.generate(), UuidV7.generate(), tooLong);

    // when / then
    mockMvc
        .perform(
            put(ONE_SESSION, SESSION)
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("exercises[0].sets[0].repsLabel"));
    verify(workoutSessionService, never())
        .replace(any(), any(), any(Integer.class), any(), isNull());
  }

  @Test
  void should_return400AndReplaceNothing_when_perceivedEffortIsOutOfRange() throws Exception {
    // given: R12 — the same out-of-range bound create now refuses, on the other route that also
    // writes perceivedEffort unconditionally
    String body = "{\"performedOn\":\"2026-08-15\",\"perceivedEffort\":0}";

    // when / then
    mockMvc
        .perform(
            put(ONE_SESSION, SESSION)
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("perceivedEffort"));
    verify(workoutSessionService, never())
        .replace(any(), any(), any(Integer.class), any(), isNull());
  }

  @Test
  void should_return200_when_patchingASession() throws Exception {
    // given
    given(workoutSessionService.patch(eq(USER), eq(SESSION), eq(0), any()))
        .willReturn(detail(SESSION, List.of()));

    // when / then
    mockMvc
        .perform(
            patch(ONE_SESSION, SESSION)
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"note\":\"felt strong\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.placeId").value(PLACE.toString()));
  }

  @Test
  void should_return400_when_ifMatchIsMissingOnPatch() throws Exception {
    // given / when / then
    mockMvc
        .perform(
            patch(ONE_SESSION, SESSION)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"note\":\"felt strong\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("If-Match header is required"));
    verify(workoutSessionService, never()).patch(any(), any(), any(Integer.class), any());
  }

  @Test
  void should_return200_when_aPatchOnlyClearsFields() throws Exception {
    // given
    given(workoutSessionService.patch(eq(USER), eq(SESSION), eq(0), any()))
        .willReturn(detail(SESSION, List.of()));

    // when / then: a repeated name collapses into the set
    mockMvc
        .perform(
            patch(ONE_SESSION, SESSION)
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"clearFields\":[\"note\",\"placeId\",\"note\"]}"))
        .andExpect(status().isOk());
    verify(workoutSessionService)
        .patch(
            eq(USER),
            eq(SESSION),
            eq(0),
            argThat(
                r ->
                    r.clearFields()
                        .equals(
                            Set.of(
                                PatchSessionRequest.ClearableField.NOTE,
                                PatchSessionRequest.ClearableField.PLACE_ID))));
  }

  @Test
  void should_return200_when_aPatchSendsANullValueAndClearsTheSameField() throws Exception {
    // given: an explicit null carries no value, so it does not clash with the clear
    given(workoutSessionService.patch(eq(USER), eq(SESSION), eq(0), any()))
        .willReturn(detail(SESSION, List.of()));

    // when / then
    mockMvc
        .perform(
            patch(ONE_SESSION, SESSION)
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"note\":null,\"clearFields\":[\"note\"]}"))
        .andExpect(status().isOk());
  }

  @Test
  void should_return400NamingTheField_when_aPatchSetsAndClearsIt() throws Exception {
    // given / when / then
    mockMvc
        .perform(
            patch(ONE_SESSION, SESSION)
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"note\":\"x\",\"clearFields\":[\"note\"]}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("note"));
    verify(workoutSessionService, never()).patch(any(), any(), any(Integer.class), any());
  }

  @Test
  void should_return400_when_aPatchClearsAnUnknownField() throws Exception {
    // given / when / then: performedOn is NOT NULL and is not clearable
    mockMvc
        .perform(
            patch(ONE_SESSION, SESSION)
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"clearFields\":[\"performedOn\"]}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    verify(workoutSessionService, never()).patch(any(), any(), any(Integer.class), any());
  }

  /**
   * Proves {@code @Valid} on the controller's own {@code patch} method (Task 13, Step 6). {@code
   * PatchSessionRequest} carries no bounded field of its own until this task closes the same R12
   * gap on it — see the record's javadoc — so this is the field that makes the mutation observable
   * here. <b>Verified by mutation</b>: with {@code @Valid} removed from {@code
   * WorkoutSessionController.patch}, this test alone turns red — measured as a 200 with an empty
   * body, for the identical reason {@code replace}'s equivalent mutation gives one. Every other
   * test in the class stays green.
   */
  @Test
  void should_return400AndPatchNothing_when_perceivedEffortIsOutOfRange() throws Exception {
    // given: chk_sessions_effort admits only 1..10, and PatchSessionRequest writes this field
    // exactly as create and replace do
    String body = "{\"perceivedEffort\":11}";

    // when / then
    mockMvc
        .perform(
            patch(ONE_SESSION, SESSION)
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("perceivedEffort"));
    verify(workoutSessionService, never()).patch(any(), any(), any(Integer.class), any());
  }

  @Test
  void should_return204_when_deletingASession() throws Exception {
    // when / then
    mockMvc
        .perform(delete(ONE_SESSION, SESSION).header("If-Match", "0"))
        .andExpect(status().isNoContent());
    verify(workoutSessionService).delete(USER, SESSION, 0);
  }

  @Test
  void should_return400_when_ifMatchIsMissingOnDelete() throws Exception {
    // given / when / then
    mockMvc
        .perform(delete(ONE_SESSION, SESSION))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("If-Match header is required"));
    verify(workoutSessionService, never()).delete(any(), any(), any(Integer.class));
  }

  @Test
  void should_return200_when_completingASession() throws Exception {
    // given
    given(workoutSessionService.complete(eq(USER), eq(SESSION), eq(0), any()))
        .willReturn(detail(SESSION, List.of()));

    // when / then
    mockMvc
        .perform(
            post(COMPLETE_SESSION, SESSION)
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.placeId").value(PLACE.toString()));
  }

  @Test
  void should_return400_when_ifMatchIsMissingOnComplete() throws Exception {
    // given / when / then
    mockMvc
        .perform(
            post(COMPLETE_SESSION, SESSION).contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("If-Match header is required"));
    verify(workoutSessionService, never()).complete(any(), any(), any(Integer.class), any());
  }

  @Test
  void should_return200_when_reopeningASession() throws Exception {
    // given
    given(workoutSessionService.reopen(USER, SESSION, 0)).willReturn(detail(SESSION, List.of()));

    // when / then
    mockMvc
        .perform(post(REOPEN_SESSION, SESSION).header("If-Match", "0"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.placeId").value(PLACE.toString()));
  }

  @Test
  void should_return400_when_ifMatchIsMissingOnReopen() throws Exception {
    // given / when / then
    mockMvc
        .perform(post(REOPEN_SESSION, SESSION))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("If-Match header is required"));
    verify(workoutSessionService, never()).reopen(any(), any(), any(Integer.class));
  }

  @Test
  void should_return403AndDoNothing_when_theCallerIsAnotherPrincipalType() throws Exception {
    // given: @AuthenticationPrincipal resolves a principal it cannot assign to CurrentUser as null
    // rather than failing, so dereferencing it unguarded is a 500 for a caller the chain admitted
    TestSecurityContextHolder.setAuthentication(
        new UsernamePasswordAuthenticationToken("an-api-token-principal", null, List.of()));

    // when / then
    mockMvc.perform(get(SESSIONS)).andExpect(status().isForbidden());
    mockMvc.perform(get(ONE_SESSION, SESSION)).andExpect(status().isForbidden());
    verify(workoutSessionService, never()).list(any(), any());
    verify(workoutSessionService, never()).get(any(), any());
  }

  @Test
  void should_answerTheLastValuesRoute_when_thePathIsLastValuesRatherThanAnId() throws Exception {
    // given — /last-values must not be swallowed by @GetMapping("/{id}"), whose UUID conversion
    // would answer 400 for this path
    given(workoutSessionService.lastValues(eq(USER), any()))
        .willReturn(new LastValuesResponse(List.of()));

    // when, then
    mockMvc
        .perform(get("/api/v1/workout-sessions/last-values").param("exerciseIds", EXERCISE_ID))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items").isArray());
  }

  @Test
  void should_answer400_when_theLastValuesParameterIsUnknown() throws Exception {
    // given, when, then
    mockMvc
        .perform(
            get("/api/v1/workout-sessions/last-values")
                .param("exerciseIds", EXERCISE_ID)
                .param("exercisIds", EXERCISE_ID))
        .andExpect(status().isBadRequest());
  }

  @Test
  void should_answer400_when_theLastValuesParameterIsMissing() throws Exception {
    // given, when, then
    mockMvc.perform(get("/api/v1/workout-sessions/last-values")).andExpect(status().isBadRequest());
  }

  @Test
  void should_answer400WithTheContextualDetail_when_theComposedSessionIsRefused() throws Exception {
    // given
    FieldViolationException refusal =
        FieldViolationException.of(
            Set.of(violation("exercises[0].targetRestSeconds")),
            "Composed session contains invalid values from the routine or session history");
    given(workoutSessionService.draftFromRoutine(eq(USER), eq(ROUTINE), any(), eq(true)))
        .willThrow(refusal);

    // when / then
    mockMvc
        .perform(post(FROM_ROUTINE, ROUTINE).param("dryRun", "true"))
        .andExpect(status().isBadRequest())
        .andExpect(
            jsonPath("$.detail")
                .value(
                    "Composed session contains invalid values from the routine or session history"))
        .andExpect(jsonPath("$.errors[0].field").value("exercises[0].targetRestSeconds"));
  }

  private static ConstraintViolation<?> violation(String path) {
    ConstraintViolation<?> violation = mock(ConstraintViolation.class);
    Path propertyPath = mock(Path.class);
    given(propertyPath.toString()).willReturn(path);
    given(violation.getPropertyPath()).willReturn(propertyPath);
    given(violation.getMessage()).willReturn("must be greater than or equal to 0");
    return violation;
  }

  @Test
  void should_answer201WithLocation_when_dryRunIsAbsent() throws Exception {
    // given
    UUID id = UuidV7.generate();
    given(workoutSessionService.draftFromRoutine(eq(USER), eq(ROUTINE), any(), eq(false)))
        .willReturn(detail(id, List.of()));

    // when / then
    mockMvc
        .perform(post(FROM_ROUTINE, ROUTINE))
        .andExpect(status().isCreated())
        .andExpect(header().string("Location", SESSIONS + "/" + id));
  }

  /**
   * {@code DraftSessionRequest.id} exists so a client can key its local mirror before the response
   * arrives, the same reason {@code CreateSessionRequest.id} exists on {@code POST
   * /workout-sessions} — but the {@code Location} header names the row the service actually
   * created, not a client assertion (spec &sect;3.5). Client-supplied id (A) and service-returned
   * id (B) are deliberately different values here: if the controller ever echoed the request's id
   * instead of {@code drafted.id()}, this is the only test that would catch it.
   */
  @Test
  void should_return201WithLocationOfTheCreatedId_when_theRequestSuppliesADifferentId()
      throws Exception {
    // given: the client's id (A) and the id the service actually creates (B) differ
    UUID clientSuppliedId = UuidV7.generate();
    UUID createdId = UuidV7.generate();
    given(workoutSessionService.draftFromRoutine(eq(USER), eq(ROUTINE), any(), eq(false)))
        .willReturn(detail(createdId, List.of()));

    // when / then
    mockMvc
        .perform(
            post(FROM_ROUTINE, ROUTINE)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"id\":\"%s\"}".formatted(clientSuppliedId)))
        .andExpect(status().isCreated())
        .andExpect(header().string("Location", SESSIONS + "/" + createdId));
  }

  @Test
  void should_answer201_when_dryRunIsExplicitlyFalse() throws Exception {
    // given
    given(workoutSessionService.draftFromRoutine(eq(USER), eq(ROUTINE), any(), eq(false)))
        .willReturn(detail(SESSION, List.of()));

    // when / then
    mockMvc
        .perform(post(FROM_ROUTINE, ROUTINE).param("dryRun", "false"))
        .andExpect(status().isCreated());
  }

  @Test
  void should_answer200WithoutLocation_when_dryRunIsTrue() throws Exception {
    // given
    given(workoutSessionService.draftFromRoutine(eq(USER), eq(ROUTINE), any(), eq(true)))
        .willReturn(detail(SESSION, List.of()));

    // when / then
    mockMvc
        .perform(post(FROM_ROUTINE, ROUTINE).param("dryRun", "true"))
        .andExpect(status().isOk())
        .andExpect(header().doesNotExist("Location"));
  }

  @Test
  void should_answer400_when_dryRunIsNotTrueOrFalse() throws Exception {
    // given / when / then: Boolean.parseBoolean would silently answer false to "yes" and write the
    // row the caller was asking to preview, so this parameter is parsed strictly
    mockMvc
        .perform(post(FROM_ROUTINE, ROUTINE).param("dryRun", "yes"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    verify(workoutSessionService, never()).draftFromRoutine(any(), any(), any(), anyBoolean());
  }

  /**
   * {@code @RequestParam(required = false) String dryRun} would bind {@code null} to a misspelt
   * name and silently write the row the caller believed it was previewing — parameter names are
   * case-sensitive, so this miscasing is the realistic instance. This is the name-level twin of
   * {@link #should_answer400_when_dryRunIsNotTrueOrFalse}'s value-level refusal.
   */
  @Test
  void should_answer400_when_theDryRunParameterNameIsMiscased() throws Exception {
    // given / when / then
    mockMvc
        .perform(post(FROM_ROUTINE, ROUTINE).param("dryrun", "true"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    verify(workoutSessionService, never()).draftFromRoutine(any(), any(), any(), anyBoolean());
  }

  /**
   * A repeated parameter is refused on its own terms, not because the two values happen to disagree
   * — hence the second case, where they agree. {@code LastValuesCriteria} refuses a repeat for the
   * same reason: leaving it to whichever value the container happened to put first would make the
   * answer depend on the container.
   */
  @Test
  void should_answer400_when_theDryRunParameterIsRepeated() throws Exception {
    // given / when / then
    mockMvc
        .perform(post(FROM_ROUTINE, ROUTINE).param("dryRun", "true").param("dryRun", "false"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    mockMvc
        .perform(post(FROM_ROUTINE, ROUTINE).param("dryRun", "true").param("dryRun", "true"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    verify(workoutSessionService, never()).draftFromRoutine(any(), any(), any(), anyBoolean());
  }

  /**
   * An empty value is refused rather than read as absence. Binding this parameter through the raw
   * map made that a live question — the map holds {@code ""} where {@code @RequestParam} would have
   * held it too, and folding it into null would write the row the caller was asking to preview.
   */
  @Test
  void should_answer400_when_theDryRunParameterIsPresentButEmpty() throws Exception {
    // given / when / then
    mockMvc
        .perform(post(FROM_ROUTINE, ROUTINE).param("dryRun", ""))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    verify(workoutSessionService, never()).draftFromRoutine(any(), any(), any(), anyBoolean());
  }

  @Test
  void should_answer400_when_anUnrecognisedQueryParameterIsPresent() throws Exception {
    // given / when / then
    mockMvc
        .perform(post(FROM_ROUTINE, ROUTINE).param("preview", "true"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    verify(workoutSessionService, never()).draftFromRoutine(any(), any(), any(), anyBoolean());
  }

  @Test
  void should_answer400_when_thePathIsNotAUuid() throws Exception {
    // given / when / then: a path that cannot name a row is the client's mistake, not a 500
    mockMvc.perform(post(FROM_ROUTINE, "not-a-uuid")).andExpect(status().isBadRequest());
    verify(workoutSessionService, never()).draftFromRoutine(any(), any(), any(), anyBoolean());
  }

  @Test
  void should_acceptAnAbsentBody_when_draftingFromARoutine() throws Exception {
    // given: DraftSessionRequest is optional, and every field on it is optional too
    given(workoutSessionService.draftFromRoutine(eq(USER), eq(ROUTINE), any(), eq(false)))
        .willReturn(detail(SESSION, List.of()));

    // when / then
    mockMvc.perform(post(FROM_ROUTINE, ROUTINE)).andExpect(status().isCreated());
  }

  @Test
  void should_answer403_when_thePrincipalIsOfAnotherType() throws Exception {
    // given: @AuthenticationPrincipal resolves a principal it cannot assign to CurrentUser as null
    // rather than failing, so dereferencing it unguarded is a 500 for a caller the chain admitted
    TestSecurityContextHolder.setAuthentication(
        new UsernamePasswordAuthenticationToken("an-api-token-principal", null, List.of()));

    // when / then
    mockMvc.perform(post(FROM_ROUTINE, ROUTINE)).andExpect(status().isForbidden());
    verify(workoutSessionService, never()).draftFromRoutine(any(), any(), any(), anyBoolean());
  }

  /**
   * Not one of the table's seven rows — {@code SessionFromRoutineIT} covers
   * absent-or-another-user's routine at the integration level. Added because the class already
   * carries this exact idiom for {@code get} ({@code
   * should_return404_when_theSessionIsNotVisible}), so the same shape belongs here too rather than
   * being left implicit.
   */
  @Test
  void should_answer404_when_theRoutineIsNotVisible() throws Exception {
    // given: absent, tombstoned and another user's routine are one answer
    given(workoutSessionService.draftFromRoutine(eq(USER), eq(ROUTINE), any(), eq(false)))
        .willThrow(new ResourceNotFoundException("Routine not found"));

    // when / then
    mockMvc
        .perform(post(FROM_ROUTINE, ROUTINE))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
  }

  @Test
  void should_return400AndCreateNothing_when_nestedRepsIsNegative() throws Exception {
    // Given
    String body =
        """
        {"performedOn":"2026-09-30","exercises":[{"customName":"Bench","sets":[{"reps":-1}]}]}
        """;

    // When / Then
    mockMvc
        .perform(post(SESSIONS).contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("exercises[0].sets[0].reps"));
    verify(workoutSessionService, never()).create(any(), any(), isNull());
  }

  @Test
  void should_return400AndReplaceNothing_when_nestedRepsIsNegative() throws Exception {
    // Given
    String body =
        """
        {"performedOn":"2026-09-30","exercises":[{"customName":"Bench","sets":[{"reps":-1}]}]}
        """;

    // When / Then
    mockMvc
        .perform(
            put(ONE_SESSION, SESSION)
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("exercises[0].sets[0].reps"));
    verify(workoutSessionService, never())
        .replace(any(), any(), any(Integer.class), any(), isNull());
  }

  @Test
  void should_return400AndCreateNothing_when_aSessionExerciseTargetRestIsNegative()
      throws Exception {
    // Given
    String body =
        """
        {"performedOn":"2026-09-30","exercises":[{"customName":"Bench","targetRestSeconds":-1}]}
        """;

    // When / Then
    mockMvc
        .perform(post(SESSIONS).contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("exercises[0].targetRestSeconds"));
    verify(workoutSessionService, never()).create(any(), any(), isNull());
  }

  @Test
  void should_return400AndReplaceNothing_when_aSessionExerciseTargetRestIsNegative()
      throws Exception {
    // Given
    String body =
        """
        {"performedOn":"2026-09-30","exercises":[{"customName":"Bench","targetRestSeconds":-1}]}
        """;

    // When / Then
    mockMvc
        .perform(
            put(ONE_SESSION, SESSION)
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("exercises[0].targetRestSeconds"));
    verify(workoutSessionService, never())
        .replace(any(), any(), any(Integer.class), any(), isNull());
  }

  @Test
  void should_return400AndCreateNothing_when_durationIsNegative() throws Exception {
    // Given
    String body =
        """
        {"performedOn":"2026-09-30","durationSeconds":-1}
        """;

    // When / Then
    mockMvc
        .perform(post(SESSIONS).contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("durationSeconds"));
    verify(workoutSessionService, never()).create(any(), any(), isNull());
  }

  @Test
  void should_return400AndReplaceNothing_when_durationIsNegative() throws Exception {
    // Given
    String body =
        """
        {"performedOn":"2026-09-30","durationSeconds":-1}
        """;

    // When / Then
    mockMvc
        .perform(
            put(ONE_SESSION, SESSION)
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("durationSeconds"));
    verify(workoutSessionService, never())
        .replace(any(), any(), any(Integer.class), any(), isNull());
  }

  @Test
  void should_return400AndPatchNothing_when_durationIsNegative() throws Exception {
    // Given
    String body =
        """
        {"durationSeconds":-1}
        """;

    // When / Then
    mockMvc
        .perform(
            patch(ONE_SESSION, SESSION)
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("durationSeconds"));
    verify(workoutSessionService, never()).patch(any(), any(), any(Integer.class), any());
  }
}
