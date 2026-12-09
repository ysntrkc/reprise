package com.reprise.exercise;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;

class ExerciseDefaultKindMigrationIT extends AbstractIntegrationTest {

  private static final Instant OLD = Instant.parse("2020-01-01T00:00:00Z");
  private static final String MIGRATION =
      "/db/migration/V21__add_exercise_default_kind_and_routine_target_duration.sql";

  @Autowired private JdbcTemplate jdbc;

  @BeforeEach
  @AfterEach
  void clean() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    jdbc.update("DELETE FROM exercises WHERE external_id LIKE 'v21-%'");
  }

  @Test
  void should_mapCategoriesAndMoveUpdatedAt_when_backfillRuns() throws IOException {
    // given: catalogue categories may contain surrounding whitespace
    UUID stretch = seedCatalogue("v21-a", "stretching");
    UUID paddedStretch = seedCatalogue("v21-d", " stretching ");
    UUID cardio = seedCatalogue("v21-b", "Cardio");
    UUID strength = seedCatalogue("v21-c", "strength");

    // when: the statement that V21 contains is applied to pre-migration-shaped rows
    jdbc.update(backfillStatement());

    // then
    assertThat(kind(stretch)).isEqualTo("HOLD");
    assertThat(kind(paddedStretch)).isEqualTo("HOLD");
    assertThat(kind(cardio)).isEqualTo("CARDIO");
    assertThat(kind(strength)).isEqualTo("STRENGTH");
    assertThat(updatedAt(stretch)).isAfter(OLD);
    assertThat(updatedAt(paddedStretch)).isAfter(OLD);
    assertThat(updatedAt(strength)).isEqualTo(OLD);
    assertThat(version(stretch)).isEqualTo(1);
    assertThat(version(paddedStretch)).isEqualTo(1);
    assertThat(version(cardio)).isEqualTo(1);
    assertThat(version(strength)).isEqualTo(0);
  }

  @Test
  void should_leaveCustomExercisesAtStrength_when_categoryIsStretching() throws IOException {
    // given: a user-owned category is free text, so the migration must not reinterpret it
    UUID custom = seedCustom(fixture.user().id(), "v21-custom", "stretching");

    // when
    jdbc.update(backfillStatement());

    // then
    assertThat(kind(custom)).isEqualTo("STRENGTH");
    assertThat(updatedAt(custom)).isEqualTo(OLD);
  }

  private UUID seedCatalogue(String externalId, String category) {
    return seed(null, externalId, category, ExerciseSource.FREE_EXERCISE_DB);
  }

  private UUID seedCustom(UUID ownerId, String externalId, String category) {
    return seed(ownerId, externalId, category, ExerciseSource.USER);
  }

  private UUID seed(UUID ownerId, String externalId, String category, ExerciseSource source) {
    UUID id = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO exercises
            (id, owner_id, external_id, name, name_normalized, category, source, updated_at)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?)
        """,
        id,
        ownerId,
        externalId,
        externalId,
        externalId,
        category,
        source.name(),
        Timestamp.from(OLD));
    return id;
  }

  private String kind(UUID id) {
    return jdbc.queryForObject("SELECT default_kind FROM exercises WHERE id = ?", String.class, id);
  }

  private Instant updatedAt(UUID id) {
    Timestamp timestamp =
        jdbc.queryForObject("SELECT updated_at FROM exercises WHERE id = ?", Timestamp.class, id);
    return Objects.requireNonNull(timestamp).toInstant();
  }

  private int version(UUID id) {
    Integer version =
        jdbc.queryForObject("SELECT version FROM exercises WHERE id = ?", Integer.class, id);
    return Objects.requireNonNull(version);
  }

  private String backfillStatement() throws IOException {
    try (InputStream stream = Objects.requireNonNull(getClass().getResourceAsStream(MIGRATION))) {
      String migration = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
      int start = migration.indexOf("UPDATE exercises");
      int end = migration.indexOf(';', start);
      assertThat(start).isGreaterThanOrEqualTo(0);
      assertThat(end).isGreaterThan(start);
      return migration.substring(start, end + 1);
    }
  }
}
