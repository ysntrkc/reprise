package com.reprise.analytics;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.fixture.AccessTokens;
import com.reprise.security.JwtService;
import com.reprise.user.Role;

import tools.jackson.databind.ObjectMapper;

/** Exercises owner scoping and token authorization through the real filter chain. */
@AutoConfigureMockMvc
class TrainingSummaryIT extends AbstractIntegrationTest {
  @Autowired private MockMvc mvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtService jwtService;
  @Autowired private ObjectMapper json;

  private UUID user;
  private UUID exercise;

  @BeforeEach
  @AfterEach
  void clearUsers() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_returnOnlyCallersNumbers_when_tokenHasAnalyticsRead() throws Exception {
    // Given: B trains a different muscle and has two sessions against A's one.
    seedHistory();
    String token = createToken("analytics:read");
    // When / Then
    mvc.perform(summary().header("Authorization", "Bearer " + token))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.from").value("2026-09-01"))
        .andExpect(jsonPath("$.to").value("2026-09-07"))
        .andExpect(jsonPath("$.days").value(7))
        .andExpect(jsonPath("$.sessions.completed").value(1))
        .andExpect(jsonPath("$.sessions.perWeek").value(1.0))
        .andExpect(jsonPath("$.sessions.weeks[0].sessions").value(1))
        .andExpect(jsonPath("$.volume.muscles.length()").value(1))
        .andExpect(jsonPath("$.volume.muscles[0].muscle").value("chest"))
        .andExpect(jsonPath("$.volume.muscles[0].hardSets").value(1.0))
        .andExpect(jsonPath("$.volume.unattributedSets").value(0))
        .andExpect(jsonPath("$.topExercises.length()").value(1))
        .andExpect(jsonPath("$.topExercises[0].exerciseId").value(exercise.toString()))
        .andExpect(jsonPath("$.topExercises[0].exerciseName").value("A press"))
        .andExpect(jsonPath("$.topExercises[0].workingSets").value(1));
  }

  @Test
  void should_refuseSummary_when_tokenLacksAnalyticsRead() throws Exception {
    // Given
    seedHistory();
    String token = createToken("sessions:read");
    // When / Then
    mvc.perform(summary().header("Authorization", "Bearer " + token))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("INSUFFICIENT_SCOPE"));
  }

  @Test
  void should_keepNameButNotMuscleCredit_when_exerciseWasDeletedAfterTraining() throws Exception {
    // Given
    seedHistory();
    jdbc.update("UPDATE exercises SET deleted_at = now() WHERE id = ?", exercise);
    String token = createToken("analytics:read");
    // When / Then
    mvc.perform(summary().header("Authorization", "Bearer " + token))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.sessions.completed").value(1))
        .andExpect(jsonPath("$.volume.muscles").isEmpty())
        .andExpect(jsonPath("$.volume.notTrained.length()").value(17))
        .andExpect(jsonPath("$.volume.unattributedSets").value(1))
        .andExpect(jsonPath("$.topExercises.length()").value(1))
        .andExpect(jsonPath("$.topExercises[0].exerciseId").value(exercise.toString()))
        .andExpect(jsonPath("$.topExercises[0].exerciseName").value("A press"))
        .andExpect(jsonPath("$.topExercises[0].workingSets").value(1));
  }

  @Test
  void should_return401_when_callerIsAnonymous() throws Exception {
    // Given / When / Then
    mvc.perform(summary()).andExpect(status().isUnauthorized());
  }

  @Test
  void should_acceptJwtCaller_when_rangeIsValid() throws Exception {
    // Given
    seedHistory();
    // When / Then
    mvc.perform(summary().header("Authorization", "Bearer " + jwt()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.sessions.completed").value(1));
  }

  private static MockHttpServletRequestBuilder summary() {
    return get("/api/v1/analytics/summary").param("from", "2026-09-01").param("to", "2026-09-07");
  }

  private void seedHistory() {
    user = insertUser("summary-a");
    UUID other = insertUser("summary-b");
    exercise = insertExercise(user, "A press", "chest");
    UUID otherExercise = insertExercise(other, "B squat", "quadriceps");
    insertSession(user, exercise);
    insertSession(other, otherExercise);
    insertSession(other, otherExercise);
  }

  private UUID insertUser(String local) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        uniqueEmail(local),
        "$2a$12$notarealhash",
        "Summary Probe");
    return id;
  }

  private UUID insertExercise(UUID owner, String name, String muscle) {
    UUID id = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO exercises (id, owner_id, name, name_normalized, source, primary_muscles, version)
        VALUES (?, ?, ?, lower(?), 'USER', ARRAY[?]::text[], 0)
        """,
        id,
        owner,
        name,
        name,
        muscle);
    return id;
  }

  private void insertSession(UUID owner, UUID exerciseId) {
    UUID session = UuidV7.generate();
    UUID entry = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO workout_sessions (id, user_id, performed_on, status, completed_at, version)
        VALUES (?, ?, '2026-09-01', 'COMPLETED', '2026-09-01T12:00:00Z', 0)
        """,
        session,
        owner);
    jdbc.update(
        """
        INSERT INTO session_exercises (id, session_id, exercise_id, order_index, kind, version)
        VALUES (?, ?, ?, 0, 'STRENGTH', 0)
        """,
        entry,
        session,
        exerciseId);
    jdbc.update(
        """
        INSERT INTO exercise_sets (id, session_exercise_id, set_index, set_type, is_completed, version)
        VALUES (?, ?, 0, 'WORKING', true, 0)
        """,
        UuidV7.generate(),
        entry);
  }

  private String jwt() {
    String email = jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, user);
    return AccessTokens.forStoredUser(jdbc, jwtService, user, email, Role.USER);
  }

  private String createToken(String scope) throws Exception {
    var result =
        mvc.perform(
                post("/api/v1/api-tokens")
                    .header("Authorization", "Bearer " + jwt())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        json.writeValueAsString(
                            Map.of("name", "Summary test", "scopes", List.of(scope)))))
            .andExpect(status().isCreated())
            .andReturn();
    return json.readTree(result.getResponse().getContentAsString()).get("token").asText();
  }
}
