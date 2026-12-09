package com.reprise.exercise;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;

/**
 * The names the image mirror is told to fetch: live free-exercise-db rows only, distinct, sorted.
 */
class LiveImagePathsIT extends AbstractIntegrationTest {

  private static final Instant STAMP = Instant.parse("2026-01-01T00:00:00Z");

  @Autowired private JdbcTemplate jdbc;
  @Autowired private CatalogueImageNames catalogueImageNames;

  @BeforeEach
  void emptyTheSystemBefore() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    jdbc.execute("DELETE FROM exercises");
  }

  @AfterEach
  void emptyTheSystemAfter() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    jdbc.execute("DELETE FROM exercises");
  }

  private void insertExercise(String source, String imagePaths, Instant deletedAt) {
    UUID id = UuidV7.generate();
    String name = "Exercise " + id;
    jdbc.update(
        "INSERT INTO exercises (id, external_id, name, name_normalized, source, image_paths, "
            + "version, created_at, updated_at, deleted_at) "
            + "VALUES (?, ?, ?, ?, ?, ?::text[], 0, ?, ?, ?)",
        id,
        "ext-" + id,
        name,
        name.toLowerCase(),
        source,
        imagePaths,
        Timestamp.from(STAMP),
        Timestamp.from(STAMP),
        deletedAt == null ? null : Timestamp.from(deletedAt));
  }

  @Test
  void should_listDistinctSortedNames_when_onlyLiveFreeRowsCount() {
    // Given two live free rows sharing a name, a tombstoned free row, a wger row and a user row
    insertExercise("FREE_EXERCISE_DB", "{B/0.jpg,A/0.jpg}", null);
    insertExercise("FREE_EXERCISE_DB", "{A/0.jpg}", null);
    insertExercise("FREE_EXERCISE_DB", "{C/0.jpg}", Instant.parse("2026-01-02T00:00:00Z"));
    insertExercise("WGER", "{D/0.jpg}", null);
    insertExercise("USER", "{E/0.jpg}", null);

    // When the live names are read
    var names = catalogueImageNames.liveImagePaths();

    // Then only the live free-exercise-db names come back, once each, in order
    assertThat(names).containsExactly("A/0.jpg", "B/0.jpg");
  }
}
