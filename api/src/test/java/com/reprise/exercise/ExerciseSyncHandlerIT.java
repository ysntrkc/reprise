package com.reprise.exercise;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.CursorCodec.InstantPosition;
import com.reprise.common.util.UuidV7;
import com.reprise.exercise.dto.response.ExerciseDetailResponse;
import com.reprise.sync.SyncRecord;

/**
 * Real rows through the feed query — the exercise analogue of {@code RoutineSyncHandlerIT}, plus
 * the one thing that has no routine equivalent: visibility across three owners in one table.
 */
@Transactional
class ExerciseSyncHandlerIT extends AbstractIntegrationTest {

  @Autowired private ExerciseSyncHandler handler;
  @Autowired private JdbcTemplate jdbc;

  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Sync Handler Probe");
    return id;
  }

  /** {@code ownerId} null makes a global catalogue row; non-null makes it that user's own. */
  private UUID insertExercise(UUID ownerId, UUID id, Instant updatedAt, Instant deletedAt) {
    String name = "Exercise " + id;
    jdbc.update(
        "INSERT INTO exercises (id, owner_id, name, name_normalized, source, version, "
            + "updated_at, deleted_at) VALUES (?, ?, ?, ?, ?, 0, ?, ?)",
        id,
        ownerId,
        name,
        NameNormalizer.normalize(name),
        ownerId == null ? "FREE_EXERCISE_DB" : "USER",
        Timestamp.from(updatedAt),
        deletedAt == null ? null : Timestamp.from(deletedAt));
    return id;
  }

  @Test
  void should_carryCatalogueAndOwnRows_butNotAnotherUsersCustomExercise_when_pulling() {
    // given: a global catalogue row, this user's own custom exercise, and a stranger's own
    UUID user = insertUser(uniqueEmail("sync-visibility-user"));
    UUID stranger = insertUser(uniqueEmail("sync-visibility-stranger"));
    Instant now = Instant.parse("2026-08-24T09:00:00Z");
    UUID catalogueRow = insertExercise(null, UuidV7.generate(), now, null);
    UUID ownRow = insertExercise(user, UuidV7.generate(), now.plusSeconds(1), null);
    insertExercise(stranger, UuidV7.generate(), now.plusSeconds(2), null);

    // when
    List<SyncRecord> page = handler.pull(user, null, 10);

    // then: the catalogue row and this user's own — nothing belonging to the stranger
    assertThat(page)
        .extracting(SyncRecord::entityId)
        .containsExactlyInAnyOrder(catalogueRow, ownRow);
  }

  @Test
  void should_returnBothRows_when_twoShareAnUpdatedAtToTheMicrosecond() {
    // given: two catalogue rows written at one instant, and a page that ends between them
    UUID user = insertUser(uniqueEmail("sync-tie"));
    Instant tie = Instant.parse("2026-08-20T10:00:00.123456Z");
    UUID lower = UUID.fromString("018f5b10-0000-7000-8000-00000000000a");
    UUID higher = UUID.fromString("018f5b10-0000-7000-8000-00000000000b");
    insertExercise(null, higher, tie, null);
    insertExercise(null, lower, tie, null);

    // when: the first page of one row is walked, then resumed from its cursor
    List<SyncRecord> firstPage = handler.pull(user, null, 1);
    assertThat(firstPage).singleElement().satisfies(r -> assertThat(r.entityId()).isEqualTo(lower));

    InstantPosition cursor =
        new InstantPosition(firstPage.get(0).updatedAt(), firstPage.get(0).entityId());
    List<SyncRecord> secondPage = handler.pull(user, cursor, 1);

    // then: the second row arrives on page two rather than being skipped
    assertThat(secondPage)
        .singleElement()
        .satisfies(r -> assertThat(r.entityId()).isEqualTo(higher));
  }

  @Test
  void should_carryImagePaths_when_aCatalogueRowHasImages() {
    // given: a catalogue row whose image_paths holds two stored relative names
    UUID user = insertUser(uniqueEmail("sync-images"));
    UUID id = insertExercise(null, UuidV7.generate(), Instant.parse("2026-08-24T09:00:00Z"), null);
    jdbc.update(
        "UPDATE exercises SET image_paths = '{Barbell_Squat/0.jpg,Barbell_Squat/1.jpg}' "
            + "WHERE id = ?",
        id);

    // when
    List<SyncRecord> page = handler.pull(user, null, 10);

    // then: the payload carries them in stored order
    assertThat(page)
        .singleElement()
        .satisfies(
            r ->
                assertThat(((ExerciseDetailResponse) r.payload()).imagePaths())
                    .containsExactly("Barbell_Squat/0.jpg", "Barbell_Squat/1.jpg"));
  }

  @Test
  void should_includeTombstones_when_walkingTheFeed() {
    // given: a deleted catalogue exercise
    UUID user = insertUser(uniqueEmail("sync-tombstone"));
    UUID id = UuidV7.generate();
    Instant updatedAt = Instant.parse("2026-08-21T09:00:00Z");
    Instant deletedAt = Instant.parse("2026-08-21T09:05:00Z");
    insertExercise(null, id, updatedAt, deletedAt);

    // when
    List<SyncRecord> page = handler.pull(user, null, 10);

    // then: present, carrying deletedAt and no payload
    assertThat(page)
        .singleElement()
        .satisfies(
            r -> {
              assertThat(r.entityId()).isEqualTo(id);
              assertThat(r.deletedAt()).isEqualTo(deletedAt);
              assertThat(r.payload()).isNull();
              assertThat(r.tombstone()).isTrue();
            });
  }
}
