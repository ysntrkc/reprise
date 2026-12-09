package com.reprise.routine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import com.reprise.fixture.AccessTokens;
import com.reprise.security.JwtService;
import com.reprise.user.Role;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Seven of the controller's eight routes end to end against a real PostgreSQL. One test drives a
 * single routine through create, read, replace, patch, duplicate and delete over HTTP in sequence;
 * a second pages through the list route with a real cursor round-trip. The eighth, {@code POST
 * /routines/from-session/{sessionId}}, is not exercised through this filter chain by any test:
 * {@code RoutineFromSessionIT} calls {@code RoutineService#draftFromSession} directly rather than
 * over HTTP, and the route's own HTTP layer — strict query binding, header wiring, status codes —
 * is covered only by {@code RoutineControllerTest}'s {@code @WebMvcTest} slice, against a mocked
 * service.
 *
 * <p>Together they are the proof that the controller agrees with the service, the mapper and the
 * schema below it — not that each of those layers works on its own, which the twelve other classes
 * in this package already prove against real rows with no mock anywhere. Counted: seven reach an
 * {@code @Autowired RoutineService} with no HTTP at all — {@code RoutineCreateIT}, {@code
 * RoutineDeleteIT}, {@code RoutineDuplicateIT}, {@code RoutineListIT}, {@code RoutineLockOrderIT},
 * {@code RoutinePatchIT} and {@code RoutineReplaceIT}; three reach no service at all — {@code
 * RoutineMappingIT} autowires the repositories and {@code EntityManager} directly, {@code
 * RoutineExerciseVisibilityIT} autowires {@code ExerciseVisibility}, {@code RoutineRepositoryIT}
 * autowires {@code RoutineRepository}; and sub-project 2c added two — {@code RoutineTemplateIT},
 * which reaches the published {@code RoutineTemplate} port, and {@code RoutineFromSessionIT}, whose
 * return leg reaches HTTP too, but {@code WorkoutSessionController}'s from-routine route, not this
 * package's own controller.
 *
 * <p>What this class adds is the HTTP layer for the seven routes it covers: the strict query
 * binding, the header wiring, the status codes, reached through the real filter chain — where
 * {@code RoutineControllerTest} reaches the same controller through a {@code @MockitoBean} instead.
 * This remains the package's only class that reaches {@code RoutineController} itself over the real
 * filter chain — {@code RoutineFromSessionIT} reaches HTTP too, but a different controller, as
 * noted above.
 *
 * <p>No login happens here: the token is minted for a stored account by {@link AccessTokens}, as
 * {@code CustomExerciseIT} does, so none of the credential limiter's budgets is spent.
 */
@AutoConfigureMockMvc
class RoutineApiIT extends AbstractIntegrationTest {

  private static final String ROUTINES = "/api/v1/routines";
  private static final String ONE_ROUTINE = "/api/v1/routines/{id}";
  private static final String DUPLICATE_ROUTINE = "/api/v1/routines/{id}/duplicate";

  private static final String EMAIL = "routine-api@example.com";
  private static final String STRANGER_EMAIL = "routine-api-stranger@example.com";

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtService jwtService;
  @Autowired private ObjectMapper objectMapper;

  private UUID userId;

  @BeforeEach
  void emptyTheSystemAndAdmitAUser() {
    // CASCADE reaches routines and exercises through their owner foreign keys.
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    userId = insertUser(EMAIL);
  }

  @AfterEach
  void emptyTheSystem() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_agreeAcrossEveryLayer_when_aRoutineIsCreatedReadReplacedPatchedDuplicatedAndDeleted()
      throws Exception {
    // given: a create payload with one free-text entry
    UUID routineId = UuidV7.generate();
    UUID entryId = UuidV7.generate();
    UUID placeId = insertPlace(userId, "Gym");
    String createBody =
        ("{\"id\":\"%s\",\"name\":\"Push Day\",\"placeId\":\"%s\",\"exercises\":"
                + "[{\"id\":\"%s\",\"customName\":\"Sled Push\",\"orderIndex\":0}]}")
            .formatted(routineId, placeId, entryId);

    // when: created
    mockMvc
        .perform(
            post(ROUTINES)
                .header("Authorization", bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(createBody))
        .andExpect(status().isCreated())
        .andExpect(header().string("Location", ROUTINES + "/" + routineId))
        .andExpect(jsonPath("$.name").value("Push Day"))
        .andExpect(jsonPath("$.version").value(0))
        .andExpect(jsonPath("$.exercises[0].customName").value("Sled Push"));

    // then: read back names the same row
    mockMvc
        .perform(get(ONE_ROUTINE, routineId).header("Authorization", bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("Push Day"))
        .andExpect(jsonPath("$.exercises[0].customName").value("Sled Push"));

    // when: replaced outright — a new name and a second entry the create payload never carried
    UUID secondEntryId = UuidV7.generate();
    String replaceBody =
        ("{\"name\":\"Push Day II\",\"placeId\":\"%s\",\"exercises\":"
                + "[{\"id\":\"%s\",\"customName\":\"Sled Push\",\"orderIndex\":0},"
                + "{\"id\":\"%s\",\"customName\":\"Farmer Carry\",\"orderIndex\":1}]}")
            .formatted(placeId, entryId, secondEntryId);
    MvcResult replaced =
        mockMvc
            .perform(
                put(ONE_ROUTINE, routineId)
                    .header("Authorization", bearer())
                    .header("If-Match", "0")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(replaceBody))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.name").value("Push Day II"))
            .andExpect(jsonPath("$.exercises[1].customName").value("Farmer Carry"))
            .andReturn();
    int afterReplace = bodyOf(replaced).path("version").asInt();

    // when: patched — only the archive flag, and the exercise list must survive untouched
    MvcResult patched =
        mockMvc
            .perform(
                patch(ONE_ROUTINE, routineId)
                    .header("Authorization", bearer())
                    .header("If-Match", String.valueOf(afterReplace))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"archived\":true}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.archived").value(true))
            .andExpect(jsonPath("$.name").value("Push Day II"))
            .andExpect(jsonPath("$.exercises[1].customName").value("Farmer Carry"))
            .andReturn();
    int afterPatch = bodyOf(patched).path("version").asInt();

    // when: duplicated — a new row, a suffixed name, its own version, structure copied
    MvcResult duplicated =
        mockMvc
            .perform(post(DUPLICATE_ROUTINE, routineId).header("Authorization", bearer()))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.name").value("Push Day II (copy)"))
            .andExpect(jsonPath("$.version").value(0))
            .andExpect(jsonPath("$.exercises[1].customName").value("Farmer Carry"))
            .andReturn();
    UUID copyId =
        UUID.fromString(
            duplicated.getResponse().getHeader("Location").substring((ROUTINES + "/").length()));
    assertThat(copyId).isNotEqualTo(routineId);

    // and: the source's own version never moved for the duplicate
    assertThat(version(routineId)).isEqualTo(afterPatch);

    // when: deleted
    mockMvc
        .perform(
            delete(ONE_ROUTINE, routineId)
                .header("Authorization", bearer())
                .header("If-Match", String.valueOf(afterPatch)))
        .andExpect(status().isNoContent());

    // then: tombstoned, and 404 like a routine that never existed
    assertThat(
            jdbc.queryForObject(
                "SELECT deleted_at IS NOT NULL FROM routines WHERE id = ?",
                Boolean.class,
                routineId))
        .isTrue();
    mockMvc
        .perform(get(ONE_ROUTINE, routineId).header("Authorization", bearer()))
        .andExpect(status().isNotFound());

    // and: the copy is untouched by the source's deletion
    mockMvc
        .perform(get(ONE_ROUTINE, copyId).header("Authorization", bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("Push Day II (copy)"));
  }

  /**
   * The route this task's own strict query binding and cursor pagination belong to, missing from
   * this class until the review found it — proven only against a {@code @MockitoBean} until now, so
   * a cursor {@code RoutineController} or {@code RoutineSearchCriteria.from} mis-binds would have
   * passed everything else in this suite. The round-trip is the point: paging with the cursor the
   * first response actually returned, and checking the second page continues rather than repeating
   * or restarting — {@code RoutineListIT} proves the same continuation at the service layer; this
   * proves the controller hands the client's cursor back to the service unmangled.
   */
  @Test
  void should_continueRatherThanRestart_when_theSecondPageIsFetchedWithTheFirstsCursor()
      throws Exception {
    // given: three routines, named so the server's own name-ascending order is predictable
    createMinimalRoutine("Alpha Day");
    createMinimalRoutine("Bravo Day");
    createMinimalRoutine("Charlie Day");

    // when: the first page, asked for two of the three
    MvcResult firstPage =
        mockMvc
            .perform(get(ROUTINES).header("Authorization", bearer()).param("limit", "2"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].name").value("Alpha Day"))
            .andExpect(jsonPath("$.items[1].name").value("Bravo Day"))
            .andExpect(jsonPath("$.hasMore").value(true))
            .andReturn();
    String cursor = bodyOf(firstPage).path("nextCursor").asText();
    assertThat(cursor).isNotBlank();

    // then: the second page, fetched with that cursor, holds the third routine exactly once —
    // proof the controller forwarded the client's own cursor rather than restarting the query
    mockMvc
        .perform(
            get(ROUTINES)
                .header("Authorization", bearer())
                .param("cursor", cursor)
                .param("limit", "2"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(1))
        .andExpect(jsonPath("$.items[0].name").value("Charlie Day"))
        .andExpect(jsonPath("$.hasMore").value(false))
        .andExpect(jsonPath("$.nextCursor").doesNotExist());
  }

  @Test
  void should_answer409WithTheServerVersion_when_ifMatchIsStaleOnReplace() throws Exception {
    // given: a routine already replaced once, so its version has moved past what a stale caller
    // holds
    UUID routineId = createMinimalRoutine("Mobility");
    mockMvc
        .perform(
            put(ONE_ROUTINE, routineId)
                .header("Authorization", bearer())
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Mobility II\"}"))
        .andExpect(status().isOk());
    int current = version(routineId);

    // when / then: VERSION_CONFLICT, and serverVersion is the row's real value — read from the
    // database rather than assumed, so a service reporting the wrong number would still be caught
    mockMvc
        .perform(
            put(ONE_ROUTINE, routineId)
                .header("Authorization", bearer())
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Mobility III\"}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"))
        .andExpect(jsonPath("$.serverVersion").value(current));

    // and: the row still carries the name the winning write left it with
    assertThat(
            jdbc.queryForObject("SELECT name FROM routines WHERE id = ?", String.class, routineId))
        .isEqualTo("Mobility II");
  }

  @Test
  void should_answer400AndCreateNothing_when_anEntryNamesASecondUsersCustomExercise()
      throws Exception {
    // given: fk_routine_exercises_exercise accepts any row in `exercises`, so without
    // RoutineExerciseResolver.requireVisible a stranger's private exercise id would land in the
    // caller's own routine. Not the exercise's name — no routine response carries one.
    UUID strangerId = insertUser(STRANGER_EMAIL);
    UUID theirs = insertExercise(strangerId, "Their Secret Lift");
    UUID routineId = UuidV7.generate();
    String body =
        ("{\"id\":\"%s\",\"name\":\"Leg Day\",\"exercises\":"
                + "[{\"id\":\"%s\",\"exerciseId\":\"%s\",\"orderIndex\":0}]}")
            .formatted(routineId, UuidV7.generate(), theirs);

    // when / then
    mockMvc
        .perform(
            post(ROUTINES)
                .header("Authorization", bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("exercises[0].exerciseId"));

    // and: nothing was written — not the routine, and not a reference to the stranger's exercise
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM routines WHERE id = ?", Integer.class, routineId))
        .isZero();
  }

  private UUID createMinimalRoutine(String name) throws Exception {
    UUID routineId = UuidV7.generate();
    mockMvc
        .perform(
            post(ROUTINES)
                .header("Authorization", bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"id\":\"%s\",\"name\":\"%s\"}".formatted(routineId, name)))
        .andExpect(status().isCreated());
    return routineId;
  }

  private int version(UUID routineId) {
    return jdbc.queryForObject(
        "SELECT version FROM routines WHERE id = ?", Integer.class, routineId);
  }

  private JsonNode bodyOf(MvcResult result) throws Exception {
    return objectMapper.readTree(result.getResponse().getContentAsString());
  }

  private String bearer() {
    return "Bearer " + AccessTokens.forStoredUser(jdbc, jwtService, userId, EMAIL, Role.USER);
  }

  private UUID insertPlace(UUID ownerId, String name) {
    UUID id = UuidV7.generate();
    jdbc.update("INSERT INTO places (id, owner_id, name) VALUES (?, ?, ?)", id, ownerId, name);
    return id;
  }

  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Routine Api Probe");
    return id;
  }

  /**
   * {@code source} follows the owner: {@code chk_exercises_source} admits only these two values.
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
        name.toLowerCase(Locale.ROOT));
    return id;
  }
}
