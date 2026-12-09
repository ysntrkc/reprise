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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;

class SharedExercisesIT extends AbstractIntegrationTest {

  @Autowired private SharedExercises shared;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private PlatformTransactionManager transactions;

  @BeforeEach
  @AfterEach
  void clean() {
    jdbc.execute("TRUNCATE users CASCADE");
    jdbc.update("DELETE FROM exercises WHERE owner_id IS NULL AND name LIKE 'Sharing IT %'");
  }

  @Test
  void should_describeCatalogueAndOwnDeletedRows_when_askedBySharer() {
    UUID owner = fixture.user().id();
    UUID stranger = fixture.user().id();
    UUID catalogue = insert(null, "Sharing IT catalogue", false);
    UUID catalogueDeleted = insert(null, "Sharing IT deleted catalogue", true);
    UUID own = insert(owner, "Own exercise", false);
    UUID ownDeleted = insert(owner, "Own deleted", true);
    UUID foreign = insert(stranger, "Private exercise", false);
    UUID foreignDeleted = insert(stranger, "Private deleted", true);
    UUID absent = UuidV7.generate();

    Map<UUID, SharedExercise> described =
        shared.describe(
            owner,
            List.of(catalogue, catalogueDeleted, own, ownDeleted, foreign, foreignDeleted, absent));

    assertThat(described).containsOnlyKeys(catalogue, catalogueDeleted, own, ownDeleted);
    assertThat(described.get(catalogue).catalogue()).isTrue();
    assertThat(described.get(catalogue).live()).isTrue();
    assertThat(described.get(catalogueDeleted).live()).isFalse();
    assertThat(described.get(own).catalogue()).isFalse();
    assertThat(described.get(ownDeleted))
        .isEqualTo(
            new SharedExercise(
                ownDeleted,
                false,
                false,
                "Own deleted",
                ExerciseKind.STRENGTH,
                null,
                List.of(),
                List.of(),
                null));
    assertThat(shared.describe(owner, List.of())).isEmpty();
  }

  @Test
  void should_reuseRecipientsExercise_when_nameDiffersOnlyInCaseAndSpacing() {
    UUID recipient = fixture.user().id();
    UUID owner = fixture.user().id();
    UUID existing = insert(recipient, "Bulgarian Split Squat", false);
    UUID original = insert(owner, "bulgarian  split squat", false);

    assertThat(shared.adopt(recipient, shared.describe(owner, List.of(original)).get(original)))
        .contains(existing);
    assertThat(ownedCount(recipient)).isEqualTo(1);
  }

  @Test
  void should_copyNameKindMusclesEquipmentAndInstructions_when_recipientHasNoMatch() {
    UUID recipient = fixture.user().id();
    UUID owner = fixture.user().id();
    UUID original = insert(owner, "Custom hold", true);
    jdbc.update(
        """
        UPDATE exercises SET default_kind = 'HOLD', equipment = 'dumbbell',
          primary_muscles = ARRAY['quadriceps', 'glutes'], secondary_muscles = ARRAY['calves'],
          instructions = '["Stand upright", "Hold still"]'::jsonb WHERE id = ?
        """,
        original);
    SharedExercise exercise = shared.describe(owner, List.of(original)).get(original);

    UUID adopted = shared.adopt(recipient, exercise).orElseThrow();

    assertThat(adopted).isNotEqualTo(original);
    Map<String, Object> row =
        jdbc.queryForMap(
            """
            SELECT owner_id, source, name, default_kind, equipment, deleted_at, external_id,
              primary_muscles[1] AS primary_one, primary_muscles[2] AS primary_two,
              cardinality(primary_muscles) AS primary_count,
              secondary_muscles[1] AS secondary_one, cardinality(secondary_muscles) AS secondary_count,
              instructions->>0 AS instruction_one, instructions->>1 AS instruction_two,
              jsonb_array_length(instructions) AS instruction_count
            FROM exercises WHERE id = ?
            """,
            adopted);
    assertThat(row)
        .containsEntry("owner_id", recipient)
        .containsEntry("source", "USER")
        .containsEntry("name", exercise.name())
        .containsEntry("default_kind", "HOLD")
        .containsEntry("equipment", "dumbbell")
        .containsEntry("deleted_at", null)
        .containsEntry("external_id", null)
        .containsEntry("primary_one", "quadriceps")
        .containsEntry("primary_two", "glutes")
        .containsEntry("primary_count", 2)
        .containsEntry("secondary_one", "calves")
        .containsEntry("secondary_count", 1)
        .containsEntry("instruction_one", "Stand upright")
        .containsEntry("instruction_two", "Hold still")
        .containsEntry("instruction_count", 2);
    assertThat(exercise.primaryMuscles()).containsExactly("quadriceps", "glutes");
    assertThat(exercise.secondaryMuscles()).containsExactly("calves");
    assertThat(exercise.instructions()).containsExactly("Stand upright", "Hold still");
    assertThat(ownedCount(recipient)).isEqualTo(1);
  }

  @Test
  void should_adoptOnce_when_twoEntriesNameOneCustomExercise() {
    UUID recipient = fixture.user().id();
    UUID owner = fixture.user().id();
    UUID original = insert(owner, "Repeated exercise", false);
    SharedExercise exercise = shared.describe(owner, List.of(original)).get(original);

    new TransactionTemplate(transactions)
        .executeWithoutResult(
            status -> {
              UUID first = shared.adopt(recipient, exercise).orElseThrow();
              assertThat(shared.adopt(recipient, exercise)).contains(first);
            });

    assertThat(ownedCount(recipient)).isEqualTo(1);
  }

  @Test
  void should_returnEmpty_when_catalogueRowIsTombstoned() {
    UUID recipient = fixture.user().id();
    UUID catalogue = insert(null, "Sharing IT tombstone", true);
    SharedExercise exercise = shared.describe(recipient, List.of(catalogue)).get(catalogue);

    assertThat(shared.adopt(recipient, exercise)).isEmpty();
    assertThat(ownedCount(recipient)).isZero();
  }

  @Test
  void should_keepCatalogueId_when_catalogueRowIsLive() {
    UUID recipient = fixture.user().id();
    UUID catalogue = insert(null, "Sharing IT live", false);

    assertThat(
            shared.adopt(recipient, shared.describe(recipient, List.of(catalogue)).get(catalogue)))
        .contains(catalogue);
    assertThat(ownedCount(recipient)).isZero();
  }

  @Test
  void should_copyInsteadOfReuse_when_recipientsMatchIsDeleted() {
    UUID recipient = fixture.user().id();
    UUID owner = fixture.user().id();
    UUID deleted = insert(recipient, "Bulgarian Split Squat", true);
    UUID original = insert(owner, "bulgarian  split squat", false);

    UUID adopted =
        shared
            .adopt(recipient, shared.describe(owner, List.of(original)).get(original))
            .orElseThrow();

    assertThat(adopted).isNotIn(deleted, original);
    assertThat(ownedCount(recipient)).isEqualTo(2);
    assertThat(
            jdbc.queryForObject(
                "SELECT deleted_at IS NULL FROM exercises WHERE id = ?", Boolean.class, adopted))
        .isTrue();
  }

  private int ownedCount(UUID owner) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM exercises WHERE owner_id = ?", Integer.class, owner);
  }

  private UUID insert(UUID owner, String name, boolean deleted) {
    UUID id = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO exercises (id, owner_id, name, name_normalized, source, deleted_at)
        VALUES (?, ?, ?, ?, ?, ?)
        """,
        id,
        owner,
        name,
        NameNormalizer.normalize(name),
        owner == null ? "FREE_EXERCISE_DB" : "USER",
        deleted ? Timestamp.from(Instant.parse("2026-10-01T00:00:00Z")) : null);
    return id;
  }
}
