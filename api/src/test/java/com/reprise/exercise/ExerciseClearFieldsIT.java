package com.reprise.exercise;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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

/** Clear-only patches read back by column name, including version and ownership guards. */
@AutoConfigureMockMvc
class ExerciseClearFieldsIT extends AbstractIntegrationTest {

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtService jwtService;

  private UUID owner;
  private UUID stranger;
  private UUID exercise;
  private UUID catalogue;

  @BeforeEach
  void seedTwoUsersAndExercises() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    owner = insertUser("exercise-clear-owner@example.com");
    stranger = insertUser("exercise-clear-stranger@example.com");
    exercise = insertExercise(owner, "Custom Lift", "USER");
    catalogue = insertExercise(null, "Catalogue Lift", "FREE_EXERCISE_DB");
  }

  @AfterEach
  void cleanUp() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    if (catalogue != null) {
      jdbc.update("DELETE FROM exercises WHERE id = ?", catalogue);
    }
  }

  @Test
  void should_clearOnlyNamedColumnsAndAdvanceVersion_when_clearOnlyPatchChangesValues()
      throws Exception {
    // Given
    int held = version();

    // When
    mockMvc
        .perform(clearing(owner, exercise, held, "[\"force\",\"level\",\"mechanic\"]"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.version").value(held + 1));

    // Then
    Map<String, Object> row = columns(exercise);
    assertThat(row.get("force")).isNull();
    assertThat(row.get("level")).isNull();
    assertThat(row.get("mechanic")).isNull();
    assertThat(row.get("equipment")).isEqualTo("cable");
    assertThat(row.get("category")).isEqualTo("strength");
    assertThat(version()).isEqualTo(held + 1);

    // When
    mockMvc
        .perform(clearing(owner, exercise, held + 1, "[\"equipment\",\"category\"]"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.version").value(held + 2));

    // Then
    row = columns(exercise);
    assertThat(row.get("force")).isNull();
    assertThat(row.get("level")).isNull();
    assertThat(row.get("mechanic")).isNull();
    assertThat(row.get("equipment")).isNull();
    assertThat(row.get("category")).isNull();
    assertThat(version()).isEqualTo(held + 2);
  }

  @Test
  void should_keepVersion_when_clearingAlreadyNullEquipment() throws Exception {
    // Given
    jdbc.update("UPDATE exercises SET equipment = NULL WHERE id = ?", exercise);
    int held = version();

    // When
    mockMvc
        .perform(clearing(owner, exercise, held, "[\"equipment\"]"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.version").value(held));

    // Then
    assertThat(columns(exercise).get("equipment")).isNull();
    assertThat(columns(exercise).get("category")).isEqualTo("strength");
    assertThat(version()).isEqualTo(held);
  }

  @Test
  void should_return404AndPreserveRow_when_strangerClearsOwnersExercise() throws Exception {
    // Given
    Map<String, Object> before = columns(exercise);

    // When / Then
    mockMvc
        .perform(clearing(stranger, exercise, version(), "[\"equipment\"]"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    assertThat(columns(exercise)).isEqualTo(before);
  }

  @Test
  void should_return403AndPreserveRow_when_ownerClearsCatalogueExercise() throws Exception {
    // Given
    Map<String, Object> before = columns(catalogue);

    // When / Then
    mockMvc
        .perform(clearing(owner, catalogue, 0, "[\"equipment\"]"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.detail").value("Catalogue exercises cannot be modified"));
    assertThat(columns(catalogue)).isEqualTo(before);
  }

  @Test
  void should_return409AndPreserveRow_when_clearUsesStaleVersion() throws Exception {
    // Given
    Map<String, Object> before = columns(exercise);
    int held = version();

    // When / Then
    mockMvc
        .perform(clearing(owner, exercise, held + 1, "[\"equipment\"]"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"))
        .andExpect(jsonPath("$.serverVersion").value(held));
    assertThat(columns(exercise)).isEqualTo(before);
  }

  @Test
  void should_return404AndPreserveRow_when_clearingTombstonedExercise() throws Exception {
    // Given
    jdbc.update("UPDATE exercises SET deleted_at = CURRENT_TIMESTAMP WHERE id = ?", exercise);
    Map<String, Object> before = columns(exercise);

    // When / Then
    mockMvc
        .perform(clearing(owner, exercise, version(), "[\"equipment\"]"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    assertThat(columns(exercise)).isEqualTo(before);
  }

  private MockHttpServletRequestBuilder clearing(UUID caller, UUID id, int held, String fields) {
    String email =
        caller.equals(owner)
            ? "exercise-clear-owner@example.com"
            : "exercise-clear-stranger@example.com";
    return patch("/api/v1/exercises/{id}", id)
        .header(
            "Authorization",
            "Bearer " + AccessTokens.forStoredUser(jdbc, jwtService, caller, email, Role.USER))
        .header("If-Match", held)
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"clearFields\":" + fields + "}");
  }

  private Map<String, Object> columns(UUID id) {
    return jdbc.queryForMap(
        "SELECT force, level, mechanic, equipment, category, version FROM exercises WHERE id = ?",
        id);
  }

  private int version() {
    return jdbc.queryForObject(
        "SELECT version FROM exercises WHERE id = ?", Integer.class, exercise);
  }

  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Exercise Clear Probe");
    return id;
  }

  private UUID insertExercise(UUID ownerId, String name, String source) {
    UUID id = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO exercises
          (id, owner_id, name, name_normalized, source, force, level, mechanic, equipment, category, version)
        VALUES (?, CAST(? AS uuid), ?, ?, ?, 'pull', 'beginner', 'compound', 'cable', 'strength', 0)
        """,
        id,
        ownerId,
        name,
        NameNormalizer.normalize(name),
        source);
    return id;
  }
}
