package com.reprise.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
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
 * V24 re-sends the free-exercise-db rows that carry images, so phones that already mirror the
 * catalogue pull the new {@code imagePaths} field. The migration's own SQL is run again over seeded
 * rows: Flyway ran it once, on an empty table.
 *
 * <p>Deliberately not {@code @Transactional}: cleanup is an explicit {@code TRUNCATE} before and
 * after, as in {@code ImportReopenWindowIT}.
 */
class ResendExercisesWithImagesIT extends AbstractIntegrationTest {

  private static final Instant STAMP = Instant.parse("2026-01-01T00:00:00Z");

  @Autowired private JdbcTemplate jdbc;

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

  private UUID insertExercise(String source, String imagePaths, Instant deletedAt) {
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
    return id;
  }

  private void runV24() throws Exception {
    jdbc.execute(
        Files.readString(
            Path.of(
                getClass()
                    .getResource("/db/migration/V24__resend_exercises_with_images.sql")
                    .toURI())));
  }

  private int version(UUID id) {
    return jdbc.queryForObject("SELECT version FROM exercises WHERE id = ?", Integer.class, id);
  }

  private Instant updatedAt(UUID id) {
    return jdbc.queryForObject("SELECT updated_at FROM exercises WHERE id = ?", Timestamp.class, id)
        .toInstant();
  }

  @Test
  void should_bumpVersionAndUpdatedAt_when_rowHasImages() throws Exception {
    // Given three rows at version 0 stamped 2026-01-01: a free-exercise-db row with images, one
    // without, and a wger row with images
    UUID withImages = insertExercise("FREE_EXERCISE_DB", "{Barbell_Squat/0.jpg}", null);
    UUID noImages = insertExercise("FREE_EXERCISE_DB", "{}", null);
    UUID wger = insertExercise("WGER", "{Foo/0.jpg}", null);

    // When V24's own SQL runs again over them
    runV24();

    // Then only the free-exercise-db row with images moved, in both columns
    assertThat(version(withImages)).isEqualTo(1);
    assertThat(updatedAt(withImages)).isAfter(STAMP);
    assertThat(version(noImages)).isZero();
    assertThat(updatedAt(noImages)).isEqualTo(STAMP);
    assertThat(version(wger)).isZero();
    assertThat(updatedAt(wger)).isEqualTo(STAMP);
  }

  @Test
  void should_leaveTombstonedRows_when_theyHaveImages() throws Exception {
    // Given a free-exercise-db row with images that has been soft-deleted
    UUID tombstone =
        insertExercise(
            "FREE_EXERCISE_DB", "{Barbell_Squat/0.jpg}", Instant.parse("2026-01-02T00:00:00Z"));

    // When V24's own SQL runs again over it
    runV24();

    // Then it stays where it was: a tombstone carries no payload to refresh
    assertThat(version(tombstone)).isZero();
    assertThat(updatedAt(tombstone)).isEqualTo(STAMP);
  }
}
