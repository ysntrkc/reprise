package com.reprise.exercise;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;

class ExerciseMusclesIT extends AbstractIntegrationTest {

  @Autowired private ExerciseVisibility visibility;
  @Autowired private JdbcTemplate jdbc;

  @BeforeEach
  @AfterEach
  void cleanUp() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    jdbc.update("DELETE FROM exercises WHERE name LIKE 'Muscles Probe %'");
  }

  @Test
  void should_returnMusclesOfLiveVisibleExercisesOnly_when_asked() {
    // Given
    UUID userA = insertUser("muscles-a@example.com");
    UUID userB = insertUser("muscles-b@example.com");
    UUID catalogue = insertExercise(null, false);
    UUID own = insertExercise(userA, false);
    UUID tombstoned = insertExercise(userA, true);
    UUID foreign = insertExercise(userB, false);
    UUID absent = UuidV7.generate();

    // When
    Map<UUID, ExerciseMuscles> muscles =
        visibility.muscles(userA, List.of(catalogue, own, tombstoned, foreign, absent));

    // Then
    ExerciseMuscles stored =
        new ExerciseMuscles(List.of("Chest", " chest ", ""), List.of("Triceps", "Chest", " "));
    assertThat(muscles).containsExactlyInAnyOrderEntriesOf(Map.of(catalogue, stored, own, stored));
  }

  @Test
  void should_returnEmptyMap_when_noIdsGiven() {
    // Given
    UUID user = insertUser("muscles-empty@example.com");

    // When
    Map<UUID, ExerciseMuscles> muscles = visibility.muscles(user, List.of());

    // Then
    assertThat(muscles).isEmpty();
  }

  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Muscles Probe");
    return id;
  }

  private UUID insertExercise(UUID ownerId, boolean tombstoned) {
    UUID id = UuidV7.generate();
    String name = "Muscles Probe " + id;
    jdbc.update(
        """
        INSERT INTO exercises (id, name, name_normalized, source, owner_id, deleted_at, version,
                               primary_muscles, secondary_muscles)
        VALUES (?, ?, ?, ?, ?, ?, 0,
                ARRAY['Chest', ' chest ', '']::text[], ARRAY['Triceps', 'Chest', ' ']::text[])
        """,
        id,
        name,
        name.toLowerCase(java.util.Locale.ROOT),
        ownerId == null ? "FREE_EXERCISE_DB" : "USER",
        ownerId,
        tombstoned ? Timestamp.from(Instant.parse("2026-09-20T00:00:00Z")) : null);
    return id;
  }
}
