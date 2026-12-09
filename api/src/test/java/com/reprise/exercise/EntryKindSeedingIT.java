package com.reprise.exercise;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.fixture.AccessTokens;
import com.reprise.security.JwtService;
import com.reprise.user.Role;

@AutoConfigureMockMvc
class EntryKindSeedingIT extends AbstractIntegrationTest {

  @Autowired private JdbcTemplate jdbc;
  @Autowired private MockMvc mockMvc;
  @Autowired private JwtService jwtService;

  @BeforeEach
  @AfterEach
  void clean() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_createCardioEntry_when_routineNamesATreadmillWithoutKind() throws Exception {
    // Given
    UUID userId = fixture.user().id();
    UUID treadmill = exercise(null, ExerciseKind.CARDIO);
    UUID entryId = UuidV7.generate();
    String body =
        """
        {"id":"%s","name":"Cardio","exercises":[{"id":"%s","exerciseId":"%s"}]}
        """
            .formatted(UuidV7.generate(), entryId, treadmill);

    // When
    mockMvc
        .perform(
            post("/api/v1/routines")
                .header("Authorization", bearer(userId))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isCreated());

    // Then
    assertThat(
            jdbc.queryForObject(
                "SELECT kind FROM routine_exercises WHERE id = ?", String.class, entryId))
        .isEqualTo("CARDIO");
  }

  @Test
  void should_createCardioEntry_when_sessionNamesATreadmillWithoutKind() throws Exception {
    // Given
    UUID userId = fixture.user().id();
    UUID treadmill = exercise(null, ExerciseKind.CARDIO);
    UUID entryId = UuidV7.generate();
    String body =
        """
        {"id":"%s","performedOn":"2026-09-27","exercises":[{"id":"%s","exerciseId":"%s"}]}
        """
            .formatted(UuidV7.generate(), entryId, treadmill);

    // When
    mockMvc
        .perform(
            post("/api/v1/workout-sessions")
                .header("Authorization", bearer(userId))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isCreated());

    // Then
    assertThat(
            jdbc.queryForObject(
                "SELECT kind FROM session_exercises WHERE id = ?", String.class, entryId))
        .isEqualTo("CARDIO");
  }

  @Test
  void should_notReadAnotherUsersKind_when_entryNamesTheirExercise() throws Exception {
    // Given
    UUID caller = fixture.user().id();
    UUID other = fixture.user().id();
    UUID theirs = exercise(other, ExerciseKind.HOLD);
    UUID entryId = UuidV7.generate();
    String body =
        """
        {"id":"%s","name":"Private","exercises":[{"id":"%s","exerciseId":"%s"}]}
        """
            .formatted(UuidV7.generate(), entryId, theirs);

    // When / Then
    mockMvc
        .perform(
            post("/api/v1/routines")
                .header("Authorization", bearer(caller))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("exercises[0].exerciseId"));
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM routine_exercises WHERE id = ?", Integer.class, entryId))
        .isZero();
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM session_exercises WHERE exercise_id = ?",
                Integer.class,
                theirs))
        .isZero();
  }

  private UUID exercise(UUID ownerId, ExerciseKind kind) {
    UUID id = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO exercises (id, owner_id, name, name_normalized, default_kind,
                               primary_muscles, secondary_muscles, image_paths, source,
                               created_at, updated_at)
        VALUES (?, ?, ?, ?, ?, '{}', '{}', '{}', ?, now(), now())
        """,
        id,
        ownerId,
        "Treadmill " + id,
        "treadmill " + id,
        kind.name(),
        ownerId == null ? "FREE_EXERCISE_DB" : "USER");
    return id;
  }

  private String bearer(UUID userId) {
    String email = "fixture-" + userId + "@example.com";
    return "Bearer " + AccessTokens.forStoredUser(jdbc, jwtService, userId, email, Role.USER);
  }
}
