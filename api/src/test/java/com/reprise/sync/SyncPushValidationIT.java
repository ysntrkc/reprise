package com.reprise.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.fixture.AccessTokens;
import com.reprise.routine.dto.request.RoutineExerciseFields;
import com.reprise.security.JwtService;
import com.reprise.session.dto.request.SessionExerciseFields;
import com.reprise.user.Role;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * {@code POST /sync/push} is the one route that accepts an aggregate the client wrote offline, and
 * every field constraint on the records it binds to was bypassed on it: {@code
 * MutationRequest.payload} is a {@code JsonNode}, {@code @Valid} on the batch stops at the
 * envelope, and each handler's {@code bind} was a bare {@code convertValue}. This class is the
 * proof that it no longer is, exercised over the real filter chain rather than against a handler in
 * isolation — the defect was only visible end to end, in a row the REST path would have refused and
 * in the 500 that row then caused on an unrelated read.
 *
 * <p>Every case below asserts {@code MALFORMED} rather than "not applied". The distinction is the
 * contract: {@link ConflictReason}'s own javadoc and {@code docs/reprise-api-endpoints.md} both
 * name {@code APPLY_FAILED} as the one reason a client may retry unattended, and every payload here
 * fails identically on every retry, forever.
 *
 * <p><b>Deliberately not {@code @Transactional}</b>, for the reason {@code SyncRoundTripIT} gives:
 * {@code MutationApplier} runs each mutation in {@code REQUIRES_NEW}, which commits on its own, so
 * a test-owned rollback would hide the writes rather than undo them. Cleanup is an explicit
 * truncate.
 */
@AutoConfigureMockMvc
class SyncPushValidationIT extends AbstractIntegrationTest {

  private static final String PUSH = "/api/v1/sync/push";
  private static final String ROUTINES = "/api/v1/routines";
  private static final String CLIENT_TIME = "2026-08-21T06:00:00Z";
  private static final String PERFORMED_ON = "2026-08-21";

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtService jwtService;
  @Autowired private ObjectMapper objectMapper;

  private UUID userId;
  private String email;

  @BeforeEach
  void emptyTheSystemAndAdmitAUser() throws Exception {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    email = uniqueEmail("sync-push-validation");
    userId = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        userId,
        email,
        "$2a$12$notarealhash",
        "Sync Validation Probe");
  }

  @AfterEach
  void emptyTheSystem() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @ParameterizedTest
  @MethodSource("invalidSessionPlans")
  void should_refuseInvalidSessionPlan_onRestAndSync(String kind, List<String> plan)
      throws Exception {
    UUID id = UuidV7.generate();
    ObjectNode payload = sessionWithPlan(kind, plan);
    mockMvc
        .perform(
            post("/api/v1/workout-sessions")
                .header("Authorization", bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(payload)))
        .andExpect(status().isBadRequest())
        .andExpect(
            jsonPath("$.errors[0].field")
                .value(org.hamcrest.Matchers.containsString("targetSetReps")));

    pushOne(sessionMutation(id, payload))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.applied").isEmpty())
        .andExpect(jsonPath("$.conflicts[0].reason").value("MALFORMED"));
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM workout_sessions WHERE user_id=?", Integer.class, userId))
        .isZero();
  }

  private static Stream<Arguments> invalidSessionPlans() {
    return Stream.of(
        Arguments.of("HOLD", List.of("12")),
        Arguments.of("CARDIO", List.of("12")),
        Arguments.of("STRENGTH", List.of()),
        Arguments.of("STRENGTH", Collections.nCopies(101, "8")),
        Arguments.of("STRENGTH", List.of("12", " ")),
        Arguments.of("STRENGTH", List.of("x".repeat(21))));
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = "STRENGTH")
  void should_acceptFrozenPlan_when_sessionHasMoreSetsThanPlan(String kind) throws Exception {
    UUID id = UuidV7.generate();
    ObjectNode payload = sessionWithPlan(kind, List.of("12", "10", "AMRAP"));
    pushOne(sessionMutation(id, payload))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.conflicts").isEmpty())
        .andExpect(jsonPath("$.applied.length()").value(1));
    mockMvc
        .perform(get("/api/v1/workout-sessions/" + id).header("Authorization", bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.exercises[0].targetSetReps[2]").value("AMRAP"))
        .andExpect(jsonPath("$.exercises[0].sets.length()").value(4));
  }

  private ObjectNode sessionWithPlan(String kind, List<String> plan) {
    ObjectNode payload = objectMapper.createObjectNode();
    payload.put("performedOn", PERFORMED_ON);
    ObjectNode entry = payload.putArray("exercises").addObject();
    entry.put("customName", "Press");
    entry.put("kind", kind);
    entry.put("targetSets", 4);
    entry.set("targetSetReps", objectMapper.valueToTree(plan));
    ArrayNode sets = entry.putArray("sets");
    for (int i = 0; i < 4; i++) sets.addObject().put("setIndex", i);
    return payload;
  }

  @Test
  void should_refusePerSetArrayLengthOnSyncCreate() throws Exception {
    UUID id = UuidV7.generate();
    ObjectNode payload =
        (ObjectNode)
            objectMapper.readTree(
                """
        {"name":"Pyramid","exercises":[{"customName":"Press","targetSets":3,
         "targetSetReps":["12","10"]}]}
        """);
    pushOne(routineMutation(id, payload))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.applied").isEmpty())
        .andExpect(jsonPath("$.conflicts[0].reason").value("MALFORMED"));
    assertThat(countRoutines(id)).isZero();
  }

  @Test
  void should_refuseInvalidPerSetWeightsWithoutSpendingVersionOnSyncReplace() throws Exception {
    UUID id = insertRoutine("Original", 7);
    ObjectNode payload =
        (ObjectNode)
            objectMapper.readTree(
                """
        {"name":"Must not change","perSetTargets":true,"exercises":[{"customName":"Press",
         "targetSets":1,"targetSetWeightsKg":[-1]}]}
        """);
    pushOne(routineMutation(id, 7, payload))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.applied").isEmpty())
        .andExpect(jsonPath("$.conflicts[0].reason").value("MALFORMED"));
    assertThat(jdbc.queryForObject("SELECT version FROM routines WHERE id=?", Integer.class, id))
        .isEqualTo(7);
    assertThat(jdbc.queryForObject("SELECT name FROM routines WHERE id=?", String.class, id))
        .isEqualTo("Original");
  }

  @Test
  void should_preserveBothArraysOnAnAwareSyncReplace() throws Exception {
    UUID id = insertRoutine("Pyramid", 7);
    ObjectNode payload =
        (ObjectNode)
            objectMapper.readTree(
                """
        {"name":"Pyramid","perSetTargets":true,"exercises":[{"customName":"Press",
         "targetSets":3,"targetSetReps":["12","10","8"],"targetSetWeightsKg":[60,null,80]}]}
        """);
    pushOne(routineMutation(id, 7, payload))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.conflicts").isEmpty())
        .andExpect(jsonPath("$.applied.length()").value(1));
    mockMvc
        .perform(get(ROUTINES + "/" + id).header("Authorization", bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.exercises[0].targetSetReps[1]").value("10"))
        .andExpect(jsonPath("$.exercises[0].targetSetWeightsKg[2]").value(80));
    int current = jdbc.queryForObject("SELECT version FROM routines WHERE id=?", Integer.class, id);
    payload.remove("perSetTargets");
    pushOne(routineMutation(id, current, payload))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.applied").isEmpty())
        .andExpect(jsonPath("$.conflicts[0].reason").value("MALFORMED"));
    assertThat(jdbc.queryForObject("SELECT version FROM routines WHERE id=?", Integer.class, id))
        .isEqualTo(current);
  }

  // ===================================================================================
  // The blank name: refused by POST /routines, and until now accepted by the push.
  // ===================================================================================

  @Test
  void should_reportMalformedAndWriteNothing_when_aPushedRoutineNameIsBlank() throws Exception {
    // given: the exact body POST /api/v1/routines answers 400 to
    UUID routineId = UuidV7.generate();
    ObjectNode payload = objectMapper.createObjectNode();
    payload.put("name", "   ");

    // when
    pushOne(routineMutation(routineId, payload))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.applied").isEmpty())
        .andExpect(jsonPath("$.conflicts[0].reason").value("MALFORMED"));

    // then: read from the table, not from the response — the response saying "not applied" and the
    // row being there anyway is exactly the failure this asserts against
    assertThat(countRoutines(routineId)).isZero();
  }

  /**
   * The regression that started this. A blank name reaches {@code routines.name} — {@code
   * varchar(120) NOT NULL} with no non-empty {@code CHECK} — and {@code RoutinePageReader.cursorOf}
   * then builds a {@code CursorCodec.NamePosition} from it, whose compact constructor refuses a
   * blank sort key. The user's own list route answers 500 from then on, for every page that needs a
   * cursor, with no way back short of a hand-written {@code UPDATE}.
   */
  @Test
  void should_stayReadable_when_aBlankNamedRoutineIsPushedBesideValidOnes() throws Exception {
    // given: one blank-named routine and two valid ones in a single batch — two, so that the page
    // below genuinely has a next cursor to encode rather than stopping at hasMore=false
    ObjectNode blank = objectMapper.createObjectNode();
    blank.put("name", "   ");
    ObjectNode first = objectMapper.createObjectNode();
    first.put("name", "Alpha");
    ObjectNode second = objectMapper.createObjectNode();
    second.put("name", "Beta");

    // when
    push(
            routineMutation(UuidV7.generate(), blank),
            routineMutation(UuidV7.generate(), first),
            routineMutation(UuidV7.generate(), second))
        .andExpect(status().isOk());

    // then: the list route still works — a blank name sorts below every stored one, so it is the
    // last row of page one and the row the cursor would be built from
    mockMvc
        .perform(get(ROUTINES).header("Authorization", bearer()).param("limit", "1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].name").value("Alpha"))
        .andExpect(jsonPath("$.hasMore").value(true))
        .andExpect(jsonPath("$.nextCursor").isNotEmpty());
  }

  // ===================================================================================
  // One bypassed constraint per record type, each MALFORMED rather than APPLY_FAILED.
  // ===================================================================================

  @Test
  void should_reportMalformed_when_aCreatedRoutineHasNoName() throws Exception {
    // given: CreateRoutineRequest.name is @NotBlank — null is not a server fault
    ObjectNode payload = objectMapper.createObjectNode();
    payload.putNull("name");

    // when / then
    pushOne(routineMutation(UuidV7.generate(), payload))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.conflicts[0].reason").value("MALFORMED"));
  }

  @Test
  void should_reportMalformed_when_aReplacedRoutineNameExceedsTheColumn() throws Exception {
    // given: a live owned routine, and a replacement whose name is 300 characters — the column is
    // varchar(120), and ReplaceRoutineRequest.name carries the matching @Size(max = 120)
    UUID routineId = insertRoutine("Push Day", 0);
    ObjectNode payload = objectMapper.createObjectNode();
    payload.put("name", "x".repeat(300));

    // when / then
    pushOne(routineMutation(routineId, 0, payload))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.conflicts[0].reason").value("MALFORMED"));
  }

  @Test
  void should_reportMalformed_when_aRoutineCarriesMoreExercisesThanTheBound() throws Exception {
    // given: one entry past RoutineExerciseFields.MAX_PER_ROUTINE, each otherwise valid so that
    // nothing but the bound itself can refuse the payload
    ObjectNode payload = objectMapper.createObjectNode();
    payload.put("name", "Too Long");
    ArrayNode exercises = payload.putArray("exercises");
    for (int index = 0; index <= RoutineExerciseFields.MAX_PER_ROUTINE; index++) {
      ObjectNode entry = objectMapper.createObjectNode();
      entry.put("id", UuidV7.generate().toString());
      entry.put("customName", "Squat " + index);
      entry.put("orderIndex", index);
      exercises.add(entry);
    }

    // when / then
    pushOne(routineMutation(UuidV7.generate(), payload))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.conflicts[0].reason").value("MALFORMED"));
  }

  @Test
  void should_reportMalformed_when_aCreatedSessionHasNoPerformedOn() throws Exception {
    // given: CreateSessionRequest.performedOn is @NotNull
    ObjectNode payload = objectMapper.createObjectNode();
    payload.putNull("performedOn");

    // when / then
    pushOne(sessionMutation(UuidV7.generate(), payload))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.conflicts[0].reason").value("MALFORMED"));
  }

  @Test
  void should_reportMalformed_when_aSessionEffortIsOutsideTheCheckConstraint() throws Exception {
    // given: chk_sessions_effort is 1–10, and both session requests carry @Min(1) @Max(10)
    ObjectNode payload = objectMapper.createObjectNode();
    payload.put("performedOn", PERFORMED_ON);
    payload.put("perceivedEffort", 99);

    // when / then
    pushOne(sessionMutation(UuidV7.generate(), payload))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.conflicts[0].reason").value("MALFORMED"));
  }

  @Test
  void should_reportMalformed_when_aNestedSetRepsLabelExceedsTheColumn() throws Exception {
    // given: two levels down — exercises[0].sets[0].repsLabel, @Size(max = 20) against
    // varchar(20). Reaching it needs the cascade both request records declare
    ObjectNode set = objectMapper.createObjectNode();
    set.put("setIndex", 0);
    set.put("repsLabel", "x".repeat(50));
    ObjectNode exercise = objectMapper.createObjectNode();
    exercise.put("customName", "Back Squat");
    exercise.put("orderIndex", 0);
    exercise.putArray("sets").add(set);
    ObjectNode payload = objectMapper.createObjectNode();
    payload.put("performedOn", PERFORMED_ON);
    payload.putArray("exercises").add(exercise);

    // when / then
    pushOne(sessionMutation(UuidV7.generate(), payload))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.conflicts[0].reason").value("MALFORMED"));
  }

  @Test
  void should_reportMalformed_when_aSessionCarriesMoreExercisesThanTheBound() throws Exception {
    // given: one entry past SessionExerciseFields.MAX_EXERCISES_PER_SESSION
    ObjectNode payload = objectMapper.createObjectNode();
    payload.put("performedOn", PERFORMED_ON);
    ArrayNode exercises = payload.putArray("exercises");
    for (int index = 0; index <= SessionExerciseFields.MAX_EXERCISES_PER_SESSION; index++) {
      ObjectNode entry = objectMapper.createObjectNode();
      entry.put("id", UuidV7.generate().toString());
      entry.put("customName", "Squat " + index);
      entry.put("orderIndex", index);
      exercises.add(entry);
    }

    // when / then
    pushOne(sessionMutation(UuidV7.generate(), payload))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.conflicts[0].reason").value("MALFORMED"));
  }

  // ===================================================================================
  // The other half of the fix: it refuses invalid payloads, and only those.
  // ===================================================================================

  @Test
  void should_applyBothAggregates_when_thePushedPayloadsAreValid() throws Exception {
    // given: an ordinary offline batch — one routine and one session, each with a child
    UUID routineId = UuidV7.generate();
    ObjectNode routineEntry = objectMapper.createObjectNode();
    routineEntry.put("id", UuidV7.generate().toString());
    routineEntry.put("customName", "Back Squat");
    routineEntry.put("orderIndex", 0);
    routineEntry.put("targetSets", 3);
    ObjectNode routinePayload = objectMapper.createObjectNode();
    routinePayload.put("name", "Push Day");
    routinePayload.putArray("exercises").add(routineEntry);

    UUID sessionId = UuidV7.generate();
    ObjectNode set = objectMapper.createObjectNode();
    set.put("setIndex", 0);
    set.put("reps", 5);
    ObjectNode sessionEntry = objectMapper.createObjectNode();
    sessionEntry.put("customName", "Back Squat");
    sessionEntry.put("orderIndex", 0);
    sessionEntry.putArray("sets").add(set);
    ObjectNode sessionPayload = objectMapper.createObjectNode();
    sessionPayload.put("performedOn", PERFORMED_ON);
    sessionPayload.put("perceivedEffort", 7);
    sessionPayload.putArray("exercises").add(sessionEntry);

    // when
    push(routineMutation(routineId, routinePayload), sessionMutation(sessionId, sessionPayload))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.conflicts").isEmpty())
        .andExpect(jsonPath("$.applied.length()").value(2));

    // then: both rows are really there, children included
    assertThat(countRoutines(routineId)).isOne();
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM workout_sessions WHERE id = ?", Integer.class, sessionId))
        .isOne();
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM exercise_sets s"
                    + " JOIN session_exercises e ON e.id = s.session_exercise_id"
                    + " WHERE e.session_id = ?",
                Integer.class,
                sessionId))
        .isOne();
  }

  // ------------------------------------------------------------------------------- fixtures

  /** One mutation on its own — the shape every refusal case below sends. */
  private ResultActions pushOne(ObjectNode mutation) throws Exception {
    return push(mutation);
  }

  private ResultActions push(ObjectNode... mutations) throws Exception {
    ObjectNode body = objectMapper.createObjectNode();
    body.put("clientId", UuidV7.generate().toString());
    ArrayNode array = body.putArray("mutations");
    for (ObjectNode mutation : mutations) {
      array.add(mutation);
    }
    return mockMvc.perform(
        post(PUSH)
            .header("Authorization", bearer())
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(body)));
  }

  private ObjectNode routineMutation(UUID entityId, ObjectNode payload) {
    return mutation("ROUTINE", entityId, null, payload);
  }

  private ObjectNode routineMutation(UUID entityId, Integer baseVersion, ObjectNode payload) {
    return mutation("ROUTINE", entityId, baseVersion, payload);
  }

  private ObjectNode sessionMutation(UUID entityId, ObjectNode payload) {
    return mutation("WORKOUT_SESSION", entityId, null, payload);
  }

  private ObjectNode mutation(
      String entityType, UUID entityId, Integer baseVersion, ObjectNode payload) {
    ObjectNode mutation = objectMapper.createObjectNode();
    mutation.put("entityType", entityType);
    mutation.put("operation", "UPSERT");
    mutation.put("entityId", entityId.toString());
    if (baseVersion == null) {
      mutation.putNull("baseVersion");
    } else {
      mutation.put("baseVersion", baseVersion);
    }
    mutation.put("clientUpdatedAt", CLIENT_TIME);
    mutation.set("payload", payload);
    return mutation;
  }

  private UUID insertRoutine(String name, int version) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO routines (id, owner_id, name, version) VALUES (?, ?, ?, ?)",
        id,
        userId,
        name,
        version);
    return id;
  }

  private Integer countRoutines(UUID routineId) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM routines WHERE id = ?", Integer.class, routineId);
  }

  private String bearer() {
    return "Bearer " + AccessTokens.forStoredUser(jdbc, jwtService, userId, email, Role.USER);
  }
}
