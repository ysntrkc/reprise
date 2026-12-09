package com.reprise.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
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
import tools.jackson.databind.node.ObjectNode;

/**
 * The REST behaviour the MCP routine tools rely on: {@code PUT} and {@code DELETE} on {@code
 * /routines/{id}} and the from-session draft, with a personal API token holding {@code
 * routines:write}, the {@code mcp-write-tools} switch on. The off-switch half lives in {@link
 * McpWriteDisabledIT}.
 */
@AutoConfigureMockMvc
@TestPropertySource(properties = "app.features.mcp-write-tools=true")
class McpRoutineEditIT extends AbstractIntegrationTest {

  private static final String ROUTINES = "/api/v1/routines";

  @Autowired private MockMvc mvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtService jwtService;
  @Autowired private ObjectMapper json;

  @BeforeEach
  @AfterEach
  void clearUsers() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_reportWriteToolsEnabled_when_switchOnForAPersonalToken() throws Exception {
    // Given
    String token = createToken(fixture.user().id());

    // When / Then
    mvc.perform(get("/api/v1/api-tokens/current").header("Authorization", "Bearer " + token))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.writeToolsEnabled").value(true));
  }

  @Test
  void should_keepEveryChildFieldAndId_when_putCarriesTheReadBack() throws Exception {
    // Given: a routine created over the token with two adjacent superset entries, every child
    // field seeded non-null on at least one of them
    UUID ownerId = fixture.user().id();
    String token = createToken(ownerId);
    UUID routineId = createSupersetRoutine(token, fixture.exercise("Rower"));
    int version = versionOf(routineId);
    List<Map<String, Object>> before = entryRows(routineId);
    String body =
        mvc.perform(get(ROUTINES + "/" + routineId).header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();

    // When: PUT sends back the GET body's fields with targetSets changed on the first child
    ObjectNode put = (ObjectNode) json.readTree(body);
    put.remove(List.of("id", "version", "updatedAt", "originRoutineId"));
    ((ObjectNode) put.get("exercises").get(0)).put("targetSets", 5);
    mvc.perform(
            put(ROUTINES + "/" + routineId)
                .header("Authorization", "Bearer " + token)
                .header("If-Match", version)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(put)))
        // Then: 200 with the next version
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.version").value(version + 1));
    // and every column of both entries is as it was, bar the one intended change
    List<Map<String, Object>> after = entryRows(routineId);
    assertThat(before.get(0).get("target_sets")).isEqualTo(3);
    assertThat(after.get(0).get("target_sets")).isEqualTo(5);
    before.get(0).put("target_sets", 5);
    assertThat(after).isEqualTo(before);
    assertThat(after).extracting(r -> r.get("live")).containsOnly(true);
  }

  @Test
  void should_answer404_when_puttingAnotherUsersRoutine() throws Exception {
    // Given: the owner's token and a routine that belongs to a stranger
    UUID ownerId = fixture.user().id();
    UUID strangerId = fixture.user().id();
    String token = createToken(ownerId);
    UUID theirs = fixture.routine(strangerId, "Theirs");

    // When: the owner's token puts to it
    mvc.perform(
            put(ROUTINES + "/" + theirs)
                .header("Authorization", "Bearer " + token)
                .header("If-Match", versionOf(theirs))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Hijacked\",\"exercises\":[]}"))
        // Then: 404, and the stranger's row is untouched
        .andExpect(status().isNotFound());
    assertThat(nameOf(theirs)).isEqualTo("Theirs");
  }

  @Test
  void should_answer409WithServerVersion_when_putIfMatchIsStale() throws Exception {
    // Given: an owned routine at some version
    UUID ownerId = fixture.user().id();
    String token = createToken(ownerId);
    UUID routineId = fixture.routine(ownerId, "Mine");
    int version = versionOf(routineId);

    // When: the PUT carries a version that is not current
    mvc.perform(
            put(ROUTINES + "/" + routineId)
                .header("Authorization", "Bearer " + token)
                .header("If-Match", version - 1)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Stale\",\"exercises\":[]}"))
        // Then: 409 naming the server's version, and nothing changed
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.serverVersion").value(version));
    assertThat(nameOf(routineId)).isEqualTo("Mine");
    assertThat(versionOf(routineId)).isEqualTo(version);
  }

  @Test
  void should_tombstoneOnlyTheRoutineAndItsEntries_when_deletingWithTheToken() throws Exception {
    // Given: two owned routines, each with one entry
    UUID ownerId = fixture.user().id();
    String token = createToken(ownerId);
    UUID doomed = createRoutineWithEntry(token, "Doomed");
    UUID kept = createRoutineWithEntry(token, "Kept");

    // When: the token deletes the first with its current version
    mvc.perform(
            delete(ROUTINES + "/" + doomed)
                .header("Authorization", "Bearer " + token)
                .header("If-Match", versionOf(doomed)))
        // Then: 204; the routine and its entry are tombstoned, the other routine is not
        .andExpect(status().isNoContent());
    assertThat(deletedRoutine(doomed)).isTrue();
    assertThat(liveEntries(doomed)).isZero();
    assertThat(deletedRoutine(kept)).isFalse();
    assertThat(liveEntries(kept)).isOne();
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM routine_exercises WHERE routine_id = ?",
                Integer.class,
                doomed))
        .isOne();
  }

  @Test
  void should_previewThenCreateOnce_when_fromSessionUsesOneId() throws Exception {
    // Given: a session of the owner
    UUID ownerId = fixture.user().id();
    String token = createToken(ownerId);
    UUID sessionId = fixture.session(ownerId, LocalDate.parse("2026-08-15")).id();
    UUID routineId = UuidV7.generate();
    String url = ROUTINES + "/from-session/" + sessionId;
    String body = "{\"id\":\"%s\"}".formatted(routineId);

    // When: a dry run previews, with the id
    mvc.perform(
            post(url + "?dryRun=true")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        // Then: 200 with no Location, and nothing written
        .andExpect(status().isOk())
        .andExpect(header().doesNotExist("Location"));
    assertThat(routineCount(routineId)).isZero();

    // When: the real call uses the same id
    mvc.perform(
            post(url)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isCreated());

    // And: it is repeated
    mvc.perform(
            post(url)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        // Then: 409 DUPLICATE_RESOURCE, and exactly one row carries the id
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("DUPLICATE_RESOURCE"));
    assertThat(routineCount(routineId)).isOne();
  }

  private UUID createSupersetRoutine(String token, UUID exerciseId) throws Exception {
    UUID routineId = UuidV7.generate();
    UUID group = UuidV7.generate();
    mvc.perform(
            post(ROUTINES)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    ("{\"id\":\"%s\",\"name\":\"Mixed\",\"exercises\":["
                            + "{\"id\":\"%s\",\"exerciseId\":\"%s\",\"customName\":\"Row\","
                            + "\"orderIndex\":0,\"kind\":\"CARDIO\",\"bodyweight\":false,"
                            + "\"supersetGroup\":\"%s\",\"targetSets\":3,\"targetReps\":\"10\","
                            + "\"targetRestSeconds\":60,\"targetDurationSeconds\":600,"
                            + "\"note\":\"easy\"},"
                            + "{\"id\":\"%s\",\"customName\":\"Sled Push\",\"orderIndex\":1,"
                            + "\"kind\":\"HOLD\",\"bodyweight\":true,\"supersetGroup\":\"%s\","
                            + "\"targetSets\":4,\"targetReps\":\"8\",\"targetRestSeconds\":90,"
                            + "\"targetDurationSeconds\":30,\"note\":\"heavy\"}]}")
                        .formatted(
                            routineId,
                            UuidV7.generate(),
                            exerciseId,
                            group,
                            UuidV7.generate(),
                            group)))
        .andExpect(status().isCreated());
    return routineId;
  }

  private List<Map<String, Object>> entryRows(UUID routineId) {
    return jdbc.queryForList(
        "SELECT id, deleted_at IS NULL AS live, exercise_id, custom_name, order_index, kind,"
            + " is_bodyweight, superset_group, target_sets, target_reps, target_rest_seconds,"
            + " target_duration_seconds, note FROM routine_exercises WHERE routine_id = ?"
            + " ORDER BY order_index",
        routineId);
  }

  private int versionOf(UUID routineId) {
    return jdbc.queryForObject(
        "SELECT version FROM routines WHERE id = ?", Integer.class, routineId);
  }

  private String nameOf(UUID routineId) {
    return jdbc.queryForObject("SELECT name FROM routines WHERE id = ?", String.class, routineId);
  }

  private int routineCount(UUID routineId) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM routines WHERE id = ?", Integer.class, routineId);
  }

  private boolean deletedRoutine(UUID routineId) {
    return jdbc.queryForObject(
        "SELECT deleted_at IS NOT NULL FROM routines WHERE id = ?", Boolean.class, routineId);
  }

  private int liveEntries(UUID routineId) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM routine_exercises WHERE routine_id = ? AND deleted_at IS NULL",
        Integer.class,
        routineId);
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
                        "{\"name\":\"MCP routines\",\"scopes\":[\"routines:read\",\"routines:write\"]}"))
            .andExpect(status().isCreated())
            .andReturn();
    JsonNode node = json.readTree(created.getResponse().getContentAsString());
    return node.get("token").asText();
  }

  private UUID createRoutineWithEntry(String token, String name) throws Exception {
    UUID routineId = UuidV7.generate();
    mvc.perform(
            post(ROUTINES)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    ("{\"id\":\"%s\",\"name\":\"%s\",\"exercises\":[{\"id\":\"%s\","
                            + "\"customName\":\"Sled Push\",\"orderIndex\":0,\"kind\":\"STRENGTH\"}]}")
                        .formatted(routineId, name, UuidV7.generate())))
        .andExpect(status().isCreated());
    return routineId;
  }
}
