package com.reprise.exercise;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;

class ExerciseNullMusclesMigrationIT extends AbstractIntegrationTest {

  private static final Instant OLD = Instant.parse("2020-01-01T00:00:00Z");
  private static final String MIGRATION = "/db/migration/V27__drop_null_exercise_muscles.sql";

  @Autowired private JdbcTemplate jdbc;

  @BeforeEach
  @AfterEach
  void clean() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    jdbc.update("DELETE FROM exercises WHERE external_id LIKE 'v27-%'");
  }

  @Test
  @Transactional
  void should_cleanEveryDirtyRowAndMoveOnlyLiveSyncFields_when_theMigrationRuns()
      throws IOException {
    // given: the constraints dropped inside this rolled-back transaction, so legacy rows can be
    // seeded the way production may hold them; the migration file re-adds them below.
    jdbc.execute("ALTER TABLE exercises DROP CONSTRAINT IF EXISTS chk_exercises_primary_muscles");
    jdbc.execute("ALTER TABLE exercises DROP CONSTRAINT IF EXISTS chk_exercises_secondary_muscles");
    UUID both = seed("ARRAY['Chest', NULL, 'biceps', 'Chest']", "ARRAY[NULL, 'triceps', NULL]");
    UUID primary = seed("ARRAY[NULL]::text[]", "ARRAY[]::text[]");
    UUID secondary = seed("ARRAY['Chest']", "ARRAY[NULL]::text[]");
    UUID clean = seed("ARRAY['Chest', 'biceps']", "ARRAY[]::text[]");
    UUID tombstone = seed("ARRAY['Chest', NULL]", "ARRAY[]::text[]");
    jdbc.update("UPDATE exercises SET deleted_at = ? WHERE id = ?", Timestamp.from(OLD), tombstone);

    // when: the whole file, as Flyway applies it — the cleanup, then the constraints over the
    // cleaned rows
    jdbc.execute(migration());

    // then: only NULL members go, order and duplicates stay
    assertMuscles(both, "primary_muscles", "Chest", "biceps", "Chest");
    assertMuscles(both, "secondary_muscles", "triceps");
    assertMuscles(primary, "primary_muscles");
    assertMuscles(primary, "secondary_muscles");
    assertMuscles(secondary, "primary_muscles", "Chest");
    assertMuscles(secondary, "secondary_muscles");
    for (UUID changed : List.of(both, primary, secondary)) {
      assertThat(version(changed)).isEqualTo(8);
      assertThat(updatedAt(changed)).isAfter(OLD);
    }
    // a clean row is untouched
    assertMuscles(clean, "primary_muscles", "Chest", "biceps");
    assertThat(version(clean)).isEqualTo(7);
    assertThat(updatedAt(clean)).isEqualTo(OLD);
    // a tombstone is cleaned so the constraint holds, but not re-sent through the change feed
    assertMuscles(tombstone, "primary_muscles", "Chest");
    assertThat(version(tombstone)).isEqualTo(7);
    assertThat(updatedAt(tombstone)).isEqualTo(OLD);
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM pg_constraint WHERE conname IN"
                    + " ('chk_exercises_primary_muscles', 'chk_exercises_secondary_muscles')",
                Integer.class))
        .isEqualTo(2);
  }

  @ParameterizedTest
  @ValueSource(strings = {"primary_muscles", "secondary_muscles"})
  void should_rejectNullMembers_when_jdbcInsertsBypassValidation(String column) {
    assertThatThrownBy(
            () ->
                seed(
                    column.equals("primary_muscles") ? "ARRAY['Chest', NULL]" : "ARRAY[]::text[]",
                    column.equals("secondary_muscles")
                        ? "ARRAY['Chest', NULL]"
                        : "ARRAY[]::text[]"))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasMessageContaining("chk_exercises_" + column);
  }

  private UUID seed(String primary, String secondary) {
    UUID id = UuidV7.generate();
    String name = "v27-" + id;
    jdbc.update(
        """
        INSERT INTO exercises (id, external_id, name, name_normalized, primary_muscles,
            secondary_muscles, version, updated_at)
        VALUES (?, ?, ?, ?, %s, %s, 7, ?)
        """
            .formatted(primary, secondary),
        id,
        name,
        name,
        name,
        Timestamp.from(OLD));
    return id;
  }

  private void assertMuscles(UUID id, String column, String... expected) {
    List<String> muscles =
        jdbc.queryForList(
            "SELECT unnest(" + column + ") FROM exercises WHERE id = ?", String.class, id);
    assertThat(muscles).containsExactly(expected);
  }

  private Instant updatedAt(UUID id) {
    return Objects.requireNonNull(
            jdbc.queryForObject(
                "SELECT updated_at FROM exercises WHERE id = ?", Timestamp.class, id))
        .toInstant();
  }

  private int version(UUID id) {
    return Objects.requireNonNull(
        jdbc.queryForObject("SELECT version FROM exercises WHERE id = ?", Integer.class, id));
  }

  private String migration() throws IOException {
    try (InputStream stream = Objects.requireNonNull(getClass().getResourceAsStream(MIGRATION))) {
      return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
    }
  }
}
