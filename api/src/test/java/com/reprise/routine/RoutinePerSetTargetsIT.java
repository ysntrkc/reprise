package com.reprise.routine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.fixture.AccessTokens;
import com.reprise.security.JwtService;
import com.reprise.user.Role;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@AutoConfigureMockMvc
class RoutinePerSetTargetsIT extends AbstractIntegrationTest {
  private static final String ROUTINES = "/api/v1/routines";
  private static final String PYRAMID =
      """
      {"customName":"Press","kind":"STRENGTH","targetSets":3,
       "targetSetReps":["12","10","8"],"targetSetWeightsKg":[60,null,80]}
      """;
  @Autowired private MockMvc mvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtService jwt;
  @Autowired private ObjectMapper mapper;
  private String bearer;

  @BeforeEach
  void admitUser() {
    jdbc.execute("TRUNCATE users CASCADE");
    UUID owner = UuidV7.generate();
    String email = uniqueEmail("per-set");
    jdbc.update(
        "INSERT INTO users (id,email,password_hash,display_name) VALUES (?,?::citext,'hash','Probe')",
        owner,
        email);
    bearer = "Bearer " + AccessTokens.forStoredUser(jdbc, jwt, owner, email, Role.USER);
  }

  @AfterEach
  void cleanUp() {
    jdbc.execute("TRUNCATE users CASCADE");
  }

  static Stream<String> invalidEntries() {
    return Stream.of(
        "{\"targetSets\":2,\"targetSetReps\":[\"8\"]}",
        "{\"targetSetReps\":[\"8\"]}",
        "{\"targetSets\":0,\"targetSetReps\":[]}",
        "{\"targetSets\":101,\"targetSetReps\":[\"8\"]}",
        "{\"targetSets\":1,\"targetReps\":\"8\",\"targetSetReps\":[\"8\"]}",
        "{\"targetSets\":1,\"targetSetReps\":[null]}",
        "{\"targetSets\":1,\"targetSetReps\":[\"  \"]}",
        "{\"targetSets\":1,\"targetSetReps\":[\"123456789012345678901\"]}",
        "{\"kind\":\"CARDIO\",\"targetSets\":1,\"targetSetReps\":[\"8\"]}",
        "{\"kind\":\"HOLD\",\"targetSets\":1,\"targetSetReps\":[\"8\"]}",
        "{\"targetSets\":2,\"targetSetWeightsKg\":[60]}",
        "{\"targetSetWeightsKg\":[60]}",
        "{\"targetSets\":0,\"targetSetWeightsKg\":[]}",
        "{\"targetSets\":1,\"targetWeightKg\":60,\"targetSetWeightsKg\":[60]}",
        "{\"targetSets\":1,\"targetSetWeightsKg\":[-0.01]}",
        "{\"targetSets\":1,\"targetSetWeightsKg\":[10000]}",
        "{\"targetSets\":1,\"targetSetWeightsKg\":[0.001]}",
        "{\"kind\":\"CARDIO\",\"targetSets\":1,\"targetSetWeightsKg\":[60]}",
        "{\"kind\":\"HOLD\",\"targetSets\":1,\"targetSetWeightsKg\":[60]}");
  }

  @ParameterizedTest
  @MethodSource("invalidEntries")
  void should_refuseInvalidArraysBeforeAnyMutation_onCreateReplaceAndSync(String json)
      throws Exception {
    ObjectNode invalid = (ObjectNode) mapper.readTree(json);
    invalid.put("customName", "Invalid");
    ObjectNode body = body(invalid);
    mvc.perform(
            post(ROUTINES)
                .header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body.toString()))
        .andExpect(status().isBadRequest());
    JsonNode saved = create(body(mapper.createObjectNode().put("customName", "Original")));
    UUID id = UUID.fromString(saved.get("id").asText());
    int version = saved.get("version").asInt();
    ObjectNode first = (ObjectNode) saved.get("exercises").get(0).deepCopy();
    first.put("customName", "Must not change");
    body.putArray("exercises").add(first).add(invalid);
    body.put("name", "Must not change");
    mvc.perform(
            put(ROUTINES + "/" + id)
                .header("Authorization", bearer)
                .header("If-Match", version)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body.toString()))
        .andExpect(status().isBadRequest());
    assertUnchanged(id, version);
    push(id, version, body);
    assertUnchanged(id, version);
    UUID newId = UuidV7.generate();
    push(newId, null, body(invalid));
    assertThat(
            jdbc.queryForObject("SELECT count(*) FROM routines WHERE id=?", Integer.class, newId))
        .isZero();
  }

  @Test
  void should_guardOldReplacesAndAllowAwareClearing() throws Exception {
    JsonNode saved = create(body(mapper.readTree(PYRAMID)));
    UUID id = UUID.fromString(saved.get("id").asText());
    int version = saved.get("version").asInt();
    ObjectNode replacement = body(mapper.createObjectNode().put("customName", "Uniform"));
    replacement.remove("perSetTargets");
    mvc.perform(
            put(ROUTINES + "/" + id)
                .header("Authorization", bearer)
                .header("If-Match", version)
                .contentType(MediaType.APPLICATION_JSON)
                .content(replacement.toString()))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.code").value("PER_SET_TARGETS_UNSUPPORTED"));
    push(id, version, replacement);
    assertThat(jdbc.queryForObject("SELECT version FROM routines WHERE id=?", Integer.class, id))
        .isEqualTo(version);
    replacement.put("perSetTargets", true);
    ObjectNode uniform = (ObjectNode) replacement.get("exercises").get(0);
    uniform.put("id", saved.get("exercises").get(0).get("id").asText());
    mvc.perform(
            put(ROUTINES + "/" + id)
                .header("Authorization", bearer)
                .header("If-Match", version)
                .contentType(MediaType.APPLICATION_JSON)
                .content(replacement.toString()))
        .andExpect(status().isOk());
    assertThat(
            jdbc.queryForMap(
                    "SELECT target_set_reps,target_set_weights_kg FROM routine_exercises WHERE id=?",
                    UUID.fromString(uniform.get("id").asText()))
                .values())
        .containsOnlyNulls();
  }

  @Test
  void should_composePerSetTargetsThroughTheFromRoutineRoute() throws Exception {
    JsonNode saved = create(body(mapper.readTree(PYRAMID)));
    mvc.perform(
            post("/api/v1/workout-sessions/from-routine/" + saved.get("id").asText())
                .header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"performedOn\":\"2026-10-17\"}"))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.exercises[0].sets[0].reps").value(12))
        .andExpect(jsonPath("$.exercises[0].sets[1].reps").value(10))
        .andExpect(jsonPath("$.exercises[0].sets[2].weightKg").value(80));
  }

  private void assertUnchanged(UUID id, int version) throws Exception {
    mvc.perform(get(ROUTINES + "/" + id).header("Authorization", bearer))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.version").value(version))
        .andExpect(jsonPath("$.name").value("Plan"))
        .andExpect(jsonPath("$.exercises.length()").value(1))
        .andExpect(jsonPath("$.exercises[0].customName").value("Original"));
  }

  private ObjectNode body(JsonNode entry) {
    ObjectNode body =
        mapper
            .createObjectNode()
            .put("id", UuidV7.generate().toString())
            .put("name", "Plan")
            .put("perSetTargets", true);
    body.putArray("exercises").add(entry);
    return body;
  }

  private JsonNode create(ObjectNode body) throws Exception {
    return mapper.readTree(
        mvc.perform(
                post(ROUTINES)
                    .header("Authorization", bearer)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(body.toString()))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString());
  }

  private void push(UUID id, Integer version, ObjectNode payload) throws Exception {
    ObjectNode mutation =
        mapper
            .createObjectNode()
            .put("entityType", "ROUTINE")
            .put("operation", "UPSERT")
            .put("entityId", id.toString())
            .put("clientUpdatedAt", "2026-10-17T12:00:00Z");
    if (version != null) mutation.put("baseVersion", version);
    if (version == null) payload.put("id", id.toString());
    mutation.set("payload", payload);
    ObjectNode batch = mapper.createObjectNode().put("clientId", UuidV7.generate().toString());
    batch.putArray("mutations").add(mutation);
    mvc.perform(
            post("/api/v1/sync/push")
                .header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON)
                .content(batch.toString()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.applied").isEmpty())
        .andExpect(jsonPath("$.conflicts[0].reason").value("MALFORMED"));
  }
}
