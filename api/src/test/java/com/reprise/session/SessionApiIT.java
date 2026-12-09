package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import com.reprise.fixture.AccessTokens;
import com.reprise.security.JwtService;
import com.reprise.user.Role;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Nine of the ten session routes end to end against a real PostgreSQL, counted directly against
 * {@link WorkoutSessionController}'s {@code @*Mapping} annotations rather than assumed:
 * {@code @GetMapping} (list), {@code @GetMapping("/last-values")} (last values),
 * {@code @GetMapping("/{id}")} (get), {@code @PostMapping} (create), {@code @PutMapping("/{id}")}
 * (replace), {@code @PatchMapping("/{id}")} (patch), {@code @DeleteMapping("/{id}")} (delete),
 * {@code @PostMapping("/{id}/complete")} (complete) and {@code @PostMapping("/{id}/reopen")}
 * (reopen).
 *
 * <p><b>The tenth is deliberately elsewhere.</b> {@code @PostMapping("/from-routine/{routineId}")}
 * needs a stored routine to draft from, which is the routine aggregate's to create; it is driven
 * over the real filter chain by {@code RoutineFromSessionIT}'s round trip, and below HTTP by {@code
 * SessionFromRoutineIT}. Counting the annotations on the controller is what keeps this paragraph
 * honest: it was nine annotations and nine routes until sub-project 2c added the tenth.
 *
 * <p>The first test drives a single session through create, read, replace, patch, complete, reopen
 * and delete in sequence — seven of the nine routes. The second pages through the list route with a
 * real cursor round trip. A third proves the 409 {@code VERSION_CONFLICT} a stale {@code If-Match}
 * answers on replace carries the row's real {@code serverVersion}, read from the database rather
 * than assumed. A fourth proves a create naming a second user's custom exercise is refused with a
 * 400 and writes nothing — {@code SessionExerciseResolver.requireVisible}'s own existence-oracle
 * rule, reached here through the full filter chain rather than an {@code @Autowired
 * WorkoutSessionService} the way {@code
 * SessionReplaceIT#should_refuseTheReplacement_when_anEntryNamesASecondUsersCustomExercise} reaches
 * it. A fifth, the last-values route itself, is the last of the nine.
 *
 * <p>What this class adds on top of the package's other integration tests is the HTTP layer itself:
 * the strict query binding, the header wiring, the status codes and the {@code @Valid} cascade,
 * reached through the real filter chain — where {@code WorkoutSessionControllerTest} reaches the
 * same controller through a {@code @MockitoBean} instead, and every other {@code *IT} in this
 * package reaches {@link WorkoutSessionService} directly or below it, with no HTTP layer at all.
 *
 * <p>No login happens here: the token is minted for a stored account by {@link AccessTokens}, as
 * {@code RoutineApiIT} does, so none of the credential limiter's budgets is spent.
 */
@AutoConfigureMockMvc
class SessionApiIT extends AbstractIntegrationTest {

  private static final String SESSIONS = "/api/v1/workout-sessions";
  private static final String ONE_SESSION = "/api/v1/workout-sessions/{id}";
  private static final String COMPLETE_SESSION = "/api/v1/workout-sessions/{id}/complete";
  private static final String REOPEN_SESSION = "/api/v1/workout-sessions/{id}/reopen";

  private static final String EMAIL = "session-api@example.com";
  private static final String STRANGER_EMAIL = "session-api-stranger@example.com";

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtService jwtService;
  @Autowired private ObjectMapper objectMapper;

  private UUID userId;

  @BeforeEach
  void emptyTheSystemAndAdmitAUser() {
    // CASCADE reaches workout_sessions, session_exercises, exercise_sets and exercises through
    // their owner foreign keys.
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    userId = insertUser(EMAIL);
  }

  @AfterEach
  void emptyTheSystem() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_storePerSideTrue_when_aRestCreateOmitsTheFlagOnADumbbellSet() throws Exception {
    // Given
    UUID exercise = insertExercise(userId, "Dumbbell Press");
    jdbc.update("UPDATE exercises SET equipment = 'dumbbell' WHERE id = ?", exercise);
    UUID set = UuidV7.generate();
    String body =
        """
        {"id":"%s","performedOn":"2026-08-15","exercises":[
          {"id":"%s","exerciseId":"%s","orderIndex":0,"kind":"STRENGTH","sets":[
            {"id":"%s","setIndex":0,"reps":8,"weightKg":20}]}]}
        """
            .formatted(UuidV7.generate(), UuidV7.generate(), exercise, set);

    // When
    mockMvc
        .perform(
            post(SESSIONS)
                .header("Authorization", bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isCreated());

    // Then
    assertThat(
            jdbc.queryForObject(
                "SELECT per_side FROM exercise_sets WHERE id = ?", Boolean.class, set))
        .isTrue();
  }

  @Test
  void
      should_agreeAcrossEveryLayer_when_aSessionIsCreatedReadReplacedPatchedCompletedReopenedAndDeleted()
          throws Exception {
    // given: a create payload with one free-text entry carrying one set
    UUID sessionId = UuidV7.generate();
    UUID entryId = UuidV7.generate();
    UUID setId = UuidV7.generate();
    UUID placeId = insertPlace(userId, "Gym");
    String createBody =
        ("{\"id\":\"%s\",\"performedOn\":\"2026-08-15\",\"placeId\":\"%s\",\"exercises\":"
                + "[{\"id\":\"%s\",\"customName\":\"Sled Push\",\"orderIndex\":0,\"kind\":\"STRENGTH\","
                + "\"sets\":[{\"id\":\"%s\",\"setIndex\":0,\"setType\":\"WORKING\",\"reps\":10}]}]}")
            .formatted(sessionId, placeId, entryId, setId);

    // when: created
    mockMvc
        .perform(
            post(SESSIONS)
                .header("Authorization", bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(createBody))
        .andExpect(status().isCreated())
        .andExpect(header().string("Location", SESSIONS + "/" + sessionId))
        .andExpect(jsonPath("$.placeId").value(placeId.toString()))
        .andExpect(jsonPath("$.status").value("DRAFT"))
        .andExpect(jsonPath("$.version").value(0))
        .andExpect(jsonPath("$.exercises[0].customName").value("Sled Push"))
        .andExpect(jsonPath("$.exercises[0].sets[0].id").value(setId.toString()));

    // then: read back names the same row
    mockMvc
        .perform(get(ONE_SESSION, sessionId).header("Authorization", bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.exercises[0].customName").value("Sled Push"))
        .andExpect(jsonPath("$.exercises[0].sets[0].reps").value(10));

    // when: replaced outright — a new date and a second entry the create payload never carried
    UUID secondEntryId = UuidV7.generate();
    String replaceBody =
        ("{\"performedOn\":\"2026-08-16\",\"placeId\":\"%s\",\"exercises\":"
                + "[{\"id\":\"%s\",\"customName\":\"Sled Push\",\"orderIndex\":0,\"kind\":\"STRENGTH\","
                + "\"sets\":[{\"id\":\"%s\",\"setIndex\":0,\"setType\":\"WORKING\",\"reps\":10}]},"
                + "{\"id\":\"%s\",\"customName\":\"Farmer Carry\",\"orderIndex\":1,\"kind\":\"STRENGTH\"}]}")
            .formatted(placeId, entryId, setId, secondEntryId);
    MvcResult replaced =
        mockMvc
            .perform(
                put(ONE_SESSION, sessionId)
                    .header("Authorization", bearer())
                    .header("If-Match", "0")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(replaceBody))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.performedOn").value("2026-08-16"))
            .andExpect(jsonPath("$.exercises[1].customName").value("Farmer Carry"))
            .andReturn();
    int afterReplace = bodyOf(replaced).path("version").asInt();

    // when: patched — only the note, and the exercise list must survive untouched
    MvcResult patched =
        mockMvc
            .perform(
                patch(ONE_SESSION, sessionId)
                    .header("Authorization", bearer())
                    .header("If-Match", String.valueOf(afterReplace))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"note\":\"felt strong\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.note").value("felt strong"))
            .andExpect(jsonPath("$.exercises[1].customName").value("Farmer Carry"))
            .andReturn();
    int afterPatch = bodyOf(patched).path("version").asInt();

    // when: completed — DRAFT to COMPLETED, with a caller-reported effort
    MvcResult completed =
        mockMvc
            .perform(
                post(COMPLETE_SESSION, sessionId)
                    .header("Authorization", bearer())
                    .header("If-Match", String.valueOf(afterPatch))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"perceivedEffort\":7}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("COMPLETED"))
            .andExpect(jsonPath("$.perceivedEffort").value(7))
            .andReturn();
    JsonNode completedBody = bodyOf(completed);
    assertThat(completedBody.path("completedAt").isNull()).isFalse();
    int afterComplete = completedBody.path("version").asInt();

    // when: reopened — COMPLETED back to DRAFT, well within BR-03's 48-hour window
    MvcResult reopened =
        mockMvc
            .perform(
                post(REOPEN_SESSION, sessionId)
                    .header("Authorization", bearer())
                    .header("If-Match", String.valueOf(afterComplete)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("DRAFT"))
            .andExpect(jsonPath("$.completedAt").doesNotExist())
            .andReturn();
    int afterReopen = bodyOf(reopened).path("version").asInt();

    // when: deleted
    mockMvc
        .perform(
            delete(ONE_SESSION, sessionId)
                .header("Authorization", bearer())
                .header("If-Match", String.valueOf(afterReopen)))
        .andExpect(status().isNoContent());

    // then: tombstoned, and 404 like a session that never existed
    assertThat(
            jdbc.queryForObject(
                "SELECT deleted_at IS NOT NULL FROM workout_sessions WHERE id = ?",
                Boolean.class,
                sessionId))
        .isTrue();
    mockMvc
        .perform(get(ONE_SESSION, sessionId).header("Authorization", bearer()))
        .andExpect(status().isNotFound());
  }

  /**
   * The route this task's own strict query binding and cursor pagination belong to, missing until
   * this class existed — proven only against a {@code @MockitoBean} until now, so a mis-bound
   * {@code WorkoutSessionController.list} or {@code SessionSearchCriteria.from} would have passed
   * everything else in this suite. The round trip is the point: paging with the cursor the first
   * response actually returned, and checking the second page continues rather than repeating or
   * restarting — {@code SessionHistoryIT} proves the same continuation at the service layer; this
   * proves the controller hands the client's cursor back to the service unmangled.
   */
  @Test
  void should_continueRatherThanRestart_when_theSecondPageIsFetchedWithTheFirstsCursor()
      throws Exception {
    // given: three sessions, performed on dates that sort newest-first predictably
    createMinimalSession("2026-08-10");
    createMinimalSession("2026-08-12");
    createMinimalSession("2026-08-15");

    // when: the first page, asked for two of the three
    MvcResult firstPage =
        mockMvc
            .perform(get(SESSIONS).header("Authorization", bearer()).param("limit", "2"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].performedOn").value("2026-08-15"))
            .andExpect(jsonPath("$.items[1].performedOn").value("2026-08-12"))
            .andExpect(jsonPath("$.hasMore").value(true))
            .andReturn();
    String cursor = bodyOf(firstPage).path("nextCursor").asText();
    assertThat(cursor).isNotBlank();

    // then: the second page, fetched with that cursor, holds the oldest session exactly once —
    // proof the controller forwarded the client's own cursor rather than restarting the query
    mockMvc
        .perform(
            get(SESSIONS)
                .header("Authorization", bearer())
                .param("cursor", cursor)
                .param("limit", "2"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(1))
        .andExpect(jsonPath("$.items[0].performedOn").value("2026-08-10"))
        .andExpect(jsonPath("$.hasMore").value(false))
        .andExpect(jsonPath("$.nextCursor").doesNotExist());
  }

  @Test
  void should_answer409WithTheServerVersion_when_ifMatchIsStaleOnReplace() throws Exception {
    // given: a session already replaced once, so its version has moved past what a stale caller
    // holds
    UUID sessionId = createMinimalSession("2026-08-10");
    mockMvc
        .perform(
            put(ONE_SESSION, sessionId)
                .header("Authorization", bearer())
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"performedOn\":\"2026-08-11\"}"))
        .andExpect(status().isOk());
    int current = version(sessionId);

    // when / then: VERSION_CONFLICT, and serverVersion is the row's real value — read from the
    // database rather than assumed, so a service reporting the wrong number would still be caught
    mockMvc
        .perform(
            put(ONE_SESSION, sessionId)
                .header("Authorization", bearer())
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"performedOn\":\"2026-08-12\"}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"))
        .andExpect(jsonPath("$.serverVersion").value(current));

    // and: the row still carries the date the winning write left it with
    assertThat(
            jdbc.queryForObject(
                "SELECT performed_on FROM workout_sessions WHERE id = ?",
                java.time.LocalDate.class,
                sessionId))
        .isEqualTo(java.time.LocalDate.parse("2026-08-11"));
  }

  @Test
  void should_answer400AndCreateNothing_when_anEntryNamesASecondUsersCustomExercise()
      throws Exception {
    // given: fk_session_exercises_exercise accepts any row in `exercises`, so without
    // SessionExerciseResolver.requireVisible a stranger's private exercise id would land in the
    // caller's own session
    UUID strangerId = insertUser(STRANGER_EMAIL);
    UUID theirs = insertExercise(strangerId, "Their Secret Lift");
    UUID sessionId = UuidV7.generate();
    String body =
        ("{\"id\":\"%s\",\"performedOn\":\"2026-08-15\",\"exercises\":"
                + "[{\"id\":\"%s\",\"exerciseId\":\"%s\",\"orderIndex\":0,\"kind\":\"STRENGTH\"}]}")
            .formatted(sessionId, UuidV7.generate(), theirs);

    // when / then
    mockMvc
        .perform(
            post(SESSIONS)
                .header("Authorization", bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("exercises[0].exerciseId"));

    // and: no session row was written — and with none, fk_session_exercises_session rules out any
    // session_exercises row referencing the stranger's exercise, too
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM workout_sessions WHERE id = ?", Integer.class, sessionId))
        .isZero();
  }

  /**
   * The one test in the sub-project that reaches {@code GET /workout-sessions/last-values} through
   * the real security filter chain — every other case in {@code LastValuesIT} and {@code
   * WorkoutSessionControllerTest} reaches {@link WorkoutSessionService} or the controller directly,
   * with either no HTTP layer or a {@code @MockitoBean} service standing in for it.
   */
  @Test
  void should_reportTheTopSetWeight_when_lastValuesIsAskedAfterACompletedSession()
      throws Exception {
    // given: a weighted exercise, trained once and completed
    UUID exerciseId = insertExercise(userId, "Last Values Bench Press");
    UUID sessionId = UuidV7.generate();
    UUID entryId = UuidV7.generate();
    UUID setId = UuidV7.generate();
    UUID placeId = insertPlace(userId, "Gym");
    String createBody =
        ("{\"id\":\"%s\",\"performedOn\":\"2026-08-15\",\"placeId\":\"%s\",\"exercises\":"
                + "[{\"id\":\"%s\",\"exerciseId\":\"%s\",\"orderIndex\":0,\"kind\":\"STRENGTH\","
                + "\"sets\":[{\"id\":\"%s\",\"setIndex\":0,\"setType\":\"WORKING\","
                + "\"weightKg\":62.50}]}]}")
            .formatted(sessionId, placeId, entryId, exerciseId, setId);
    mockMvc
        .perform(
            post(SESSIONS)
                .header("Authorization", bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(createBody))
        .andExpect(status().isCreated());

    // when: completed — findLastCompletedPerExercise only sees status = 'COMPLETED'
    mockMvc
        .perform(
            post(COMPLETE_SESSION, sessionId)
                .header("Authorization", bearer())
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("COMPLETED"));

    // then
    mockMvc
        .perform(
            get(SESSIONS + "/last-values")
                .header("Authorization", bearer())
                .param("exerciseIds", exerciseId.toString()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].exerciseId").value(exerciseId.toString()))
        .andExpect(jsonPath("$.items[0].sessionId").value(sessionId.toString()))
        .andExpect(jsonPath("$.items[0].topSet.id").value(setId.toString()))
        .andExpect(jsonPath("$.items[0].topSet.weightKg").value(62.50));
  }

  private UUID createMinimalSession(String performedOn) throws Exception {
    UUID sessionId = UuidV7.generate();
    mockMvc
        .perform(
            post(SESSIONS)
                .header("Authorization", bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"id\":\"%s\",\"performedOn\":\"%s\"}".formatted(sessionId, performedOn)))
        .andExpect(status().isCreated());
    return sessionId;
  }

  private int version(UUID sessionId) {
    return jdbc.queryForObject(
        "SELECT version FROM workout_sessions WHERE id = ?", Integer.class, sessionId);
  }

  private JsonNode bodyOf(MvcResult result) throws Exception {
    return objectMapper.readTree(result.getResponse().getContentAsString());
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
        "Session Api Probe");
    return id;
  }

  private UUID insertPlace(UUID ownerId, String name) {
    UUID id = UuidV7.generate();
    jdbc.update("INSERT INTO places (id, owner_id, name) VALUES (?, ?, ?)", id, ownerId, name);
    return id;
  }

  /**
   * Hardcodes {@code source = 'USER'} regardless of {@code ownerId} — the same convention {@code
   * RoutineApiIT.insertExercise} uses. Unlike {@code SessionReplaceIT.insertExercise}, this helper
   * does not branch on the owner to pick {@code FREE_EXERCISE_DB} for a null one.
   */
  private UUID insertExercise(UUID ownerId, String name) {
    UUID id = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO exercises (id, owner_id, name, name_normalized, primary_muscles,
                               secondary_muscles, image_paths, source, created_at, updated_at)
        VALUES (?, ?, ?, ?, '{}', '{}', '{}', 'USER', now(), now())
        """,
        id,
        ownerId,
        name,
        name.toLowerCase(java.util.Locale.ROOT));
    return id;
  }
}
