package com.reprise.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.fixture.AccessTokens;
import com.reprise.user.Role;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The REST behaviour the MCP set-editing tool relies on: {@code PUT /workout-sessions/{id}} with
 * the body read back from {@code GET}, a personal API token holding {@code sessions:read} and
 * {@code sessions:write}, the {@code mcp-write-tools} switch on. The off-switch half lives in
 * {@link McpWriteDisabledIT}.
 */
@AutoConfigureMockMvc
@TestPropertySource(properties = "app.features.mcp-write-tools=true")
class McpSessionSetEditIT extends AbstractIntegrationTest {

  private static final String SESSIONS = "/api/v1/workout-sessions";

  @Autowired private MockMvc mvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtService jwtService;
  @Autowired private ObjectMapper json;
  @Autowired private Clock clock;

  @BeforeEach
  @AfterEach
  void clearUsers() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_keepEveryOtherColumnAndStayCompleted_when_putChangesAddsAndRemovesSets()
      throws Exception {
    // Given: a completed session older than 48 hours, read back over the token
    UUID ownerId = fixture.user().id();
    String token = createToken(ownerId);
    UUID sessionId = createCompletedSession(token, fixture.exercise("Bench press"));
    int version = versionOf(sessionId);
    Map<String, Object> sessionBefore = sessionRow(sessionId);
    List<Map<String, Object>> exercisesBefore = exerciseRows(sessionId);
    List<Map<String, Object>> setsBefore = setRows(sessionId);
    ObjectNode put = (ObjectNode) json.readTree(read(token, sessionId));

    // When: the body the MCP composes: read fields back, set 2 of exercise 1 changed to 85 kg,
    // set 3 removed, one set added with only reps and weight
    put.remove(List.of("id", "version", "updatedAt", "routineId"));
    put.put("clientUpdatedAt", clock.instant().toString());
    ArrayNode sets = (ArrayNode) put.get("exercises").get(0).get("sets");
    UUID changed = UUID.fromString(sets.get(1).get("id").asText());
    UUID removed = UUID.fromString(sets.get(2).get("id").asText());
    ((ObjectNode) sets.get(1)).put("weightKg", 85);
    sets.remove(2);
    UUID added = UuidV7.generate();
    sets.addObject()
        .put("id", added.toString())
        .put("setIndex", 2)
        .put("reps", 6)
        .put("weightKg", 85);
    mvc.perform(
            put(SESSIONS + "/" + sessionId)
                .header("Authorization", "Bearer " + token)
                .header("If-Match", version)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(put)))
        // Then: 200, version + 2, still COMPLETED. SessionReplaceWriter.replace forces one
        // increment (PESSIMISTIC_FORCE_INCREMENT, line 117) and saveAndFlush of the dirty row adds
        // one
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.version").value(version + 2))
        .andExpect(jsonPath("$.status").value("COMPLETED"));
    assertThat(versionOf(sessionId)).isEqualTo(version + 2);
    // and the session row and both exercises are untouched
    assertThat(sessionRow(sessionId)).isEqualTo(sessionBefore);
    assertThat(exerciseRows(sessionId)).isEqualTo(exercisesBefore);
    // and the sets are: set 1 untouched, set 2 at 85 kg, set 3 tombstoned, one new set
    Map<UUID, Map<String, Object>> after = byId(setRows(sessionId));
    Map<UUID, Map<String, Object>> before = byId(setsBefore);
    assertThat(after).hasSize(before.size() + 1);
    for (Map.Entry<UUID, Map<String, Object>> e : before.entrySet()) {
      Map<String, Object> expected = new HashMap<>(e.getValue());
      if (e.getKey().equals(changed)) {
        expected.put("weight_kg", new BigDecimal("85.00"));
      }
      if (e.getKey().equals(removed)) {
        expected.put("live", false);
      }
      assertSameRow(after.get(e.getKey()), expected);
    }
    Map<String, Object> expectedAdded = new HashMap<>();
    for (String column : after.get(added).keySet()) {
      expectedAdded.put(column, null);
    }
    expectedAdded.put("id", added);
    expectedAdded.put("live", true);
    expectedAdded.put("session_exercise_id", before.get(changed).get("session_exercise_id"));
    expectedAdded.put("set_index", 2);
    expectedAdded.put("set_type", "WORKING");
    expectedAdded.put("per_side", false);
    expectedAdded.put("is_completed", true);
    expectedAdded.put("reps", 6);
    expectedAdded.put("weight_kg", new BigDecimal("85.00"));
    assertSameRow(after.get(added), expectedAdded);
  }

  @Test
  void should_answer404_when_puttingAnotherUsersSession() throws Exception {
    // Given: the owner's token and a session that belongs to a stranger
    UUID ownerId = fixture.user().id();
    UUID strangerId = fixture.user().id();
    String token = createToken(ownerId);
    UUID theirs = fixture.session(strangerId, LocalDate.parse("2026-08-15")).id();

    // When: the owner's token puts to it
    mvc.perform(
            put(SESSIONS + "/" + theirs)
                .header("Authorization", "Bearer " + token)
                .header("If-Match", versionOf(theirs))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"performedOn\":\"2026-09-01\",\"exercises\":[]}"))
        // Then: 404, and the stranger's row is untouched
        .andExpect(status().isNotFound());
    assertThat(sessionRow(theirs).get("performed_on"))
        .isEqualTo(java.sql.Date.valueOf("2026-08-15"));
  }

  @Test
  void should_answer409WithServerVersion_when_putIfMatchIsStale() throws Exception {
    // Given: an owned session at some version
    UUID ownerId = fixture.user().id();
    String token = createToken(ownerId);
    UUID sessionId = fixture.session(ownerId, LocalDate.parse("2026-08-15")).id();
    int version = versionOf(sessionId);
    Map<String, Object> before = sessionRow(sessionId);

    // When: the PUT carries a version that is not current
    mvc.perform(
            put(SESSIONS + "/" + sessionId)
                .header("Authorization", "Bearer " + token)
                .header("If-Match", version - 1)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"performedOn\":\"2026-09-01\",\"exercises\":[]}"))
        // Then: 409 naming the server's version, and nothing changed
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"))
        .andExpect(jsonPath("$.serverVersion").value(version));
    assertThat(sessionRow(sessionId)).isEqualTo(before);
    assertThat(versionOf(sessionId)).isEqualTo(version);
  }

  /** A COMPLETED session finished three days ago: older than BR-03's 48-hour reopen window. */
  private UUID createCompletedSession(String token, UUID benchId) throws Exception {
    UUID sessionId = UuidV7.generate();
    UUID group = UuidV7.generate();
    Instant completedAt = clock.instant().minus(Duration.ofDays(3)).truncatedTo(ChronoUnit.MICROS);
    String body =
        """
        {"id":"%s","performedOn":"%s","status":"COMPLETED","startedAt":"%s","completedAt":"%s",
         "durationSeconds":3600,"perceivedEffort":7,"note":"heavy day",
         "exercises":[
          {"id":"%s","exerciseId":"%s","orderIndex":0,"kind":"STRENGTH","supersetGroup":"%s",
           "bodyweight":false,"targetSets":3,"targetReps":8,"targetWeightKg":80,
           "targetRestSeconds":90,"note":"pause reps",
           "sets":[
            {"id":"%s","setIndex":0,"setType":"WARMUP","reps":10,"weightKg":40,"perSide":true,
             "restSeconds":60,"completed":true,"note":"easy","rir":4},
            {"id":"%s","setIndex":1,"setType":"WORKING","reps":8,"repsLabel":"8","weightKg":80,
             "perSide":false,"restSeconds":120,"completed":true,"rpe":8.5},
            {"id":"%s","setIndex":2,"setType":"WORKING","reps":8,"weightKg":80,"completed":false}]},
          {"id":"%s","customName":"Sled push","orderIndex":1,"kind":"CARDIO","supersetGroup":"%s",
           "bodyweight":true,"targetDurationSeconds":300,"note":"outdoor",
           "sets":[{"id":"%s","setIndex":0,"setType":"WORKING","durationSeconds":240,
            "distanceKm":0.25,"rpm":30,"completed":true}]}]}
        """
            .formatted(
                sessionId,
                LocalDate.ofInstant(completedAt, ZoneOffset.UTC),
                completedAt.minus(Duration.ofHours(1)),
                completedAt,
                UuidV7.generate(),
                benchId,
                group,
                UuidV7.generate(),
                UuidV7.generate(),
                UuidV7.generate(),
                UuidV7.generate(),
                group,
                UuidV7.generate());
    mvc.perform(
            post(SESSIONS)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isCreated());
    return sessionId;
  }

  private String read(String token, UUID sessionId) throws Exception {
    return mvc.perform(get(SESSIONS + "/" + sessionId).header("Authorization", "Bearer " + token))
        .andExpect(status().isOk())
        .andReturn()
        .getResponse()
        .getContentAsString();
  }

  private Map<String, Object> sessionRow(UUID id) {
    return jdbc.queryForMap(
        "SELECT routine_id, performed_on, place_id, status, started_at, completed_at,"
            + " duration_seconds, perceived_effort, note, deleted_at IS NULL AS live"
            + " FROM workout_sessions WHERE id = ?",
        id);
  }

  private List<Map<String, Object>> exerciseRows(UUID sessionId) {
    return jdbc.queryForList(
        "SELECT id, deleted_at IS NULL AS live, exercise_id, custom_name, order_index, kind,"
            + " superset_group, is_bodyweight, target_sets, target_reps, target_weight_kg,"
            + " target_duration_seconds, target_rest_seconds, note"
            + " FROM session_exercises WHERE session_id = ? ORDER BY order_index",
        sessionId);
  }

  private List<Map<String, Object>> setRows(UUID sessionId) {
    return jdbc.queryForList(
        "SELECT s.id, s.deleted_at IS NULL AS live, s.session_exercise_id, s.set_index,"
            + " s.set_type, s.reps, s.reps_label, s.weight_kg, s.per_side, s.duration_seconds,"
            + " s.distance_km, s.rpm, s.rir, s.rpe, s.rest_seconds, s.is_completed, s.note"
            + " FROM exercise_sets s JOIN session_exercises e ON e.id = s.session_exercise_id"
            + " WHERE e.session_id = ?"
            + " ORDER BY e.order_index, s.deleted_at NULLS FIRST, s.set_index",
        sessionId);
  }

  private static Map<UUID, Map<String, Object>> byId(List<Map<String, Object>> rows) {
    Map<UUID, Map<String, Object>> byId = new HashMap<>();
    rows.forEach(r -> byId.put((UUID) r.get("id"), r));
    return byId;
  }

  /** Whole-row comparison; numeric columns compare by value so 85 equals 85.00. */
  private static void assertSameRow(Map<String, Object> actual, Map<String, Object> expected) {
    assertThat(actual).containsOnlyKeys(expected.keySet());
    expected.forEach(
        (column, value) -> {
          if (value instanceof BigDecimal decimal) {
            assertThat((BigDecimal) actual.get(column)).as(column).isEqualByComparingTo(decimal);
          } else {
            assertThat(actual.get(column)).as(column).isEqualTo(value);
          }
        });
  }

  private int versionOf(UUID sessionId) {
    return jdbc.queryForObject(
        "SELECT version FROM workout_sessions WHERE id = ?", Integer.class, sessionId);
  }

  private String jwt(UUID userId) {
    String email =
        jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, userId);
    return AccessTokens.forStoredUser(jdbc, jwtService, userId, email, Role.USER);
  }

  private String createToken(UUID userId) throws Exception {
    var created =
        mvc.perform(
                post("/api/v1/api-tokens")
                    .header("Authorization", "Bearer " + jwt(userId))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"name\":\"MCP sessions\",\"scopes\":[\"sessions:read\",\"sessions:write\"]}"))
            .andExpect(status().isCreated())
            .andReturn();
    JsonNode node = json.readTree(created.getResponse().getContentAsString());
    return node.get("token").asText();
  }
}
