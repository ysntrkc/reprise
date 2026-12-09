package com.reprise.routine;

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
import com.reprise.sync.SyncRecord;

/** Real rows through the feed query: ordering, the tie-break, and tombstone visibility. */
@Transactional
class RoutineSyncHandlerIT extends AbstractIntegrationTest {

  @Autowired private RoutineSyncHandler handler;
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

  private void insertRoutine(UUID ownerId, UUID id, Instant updatedAt, Instant deletedAt) {
    jdbc.update(
        "INSERT INTO routines (id, owner_id, name, version, updated_at, deleted_at) "
            + "VALUES (?, ?, ?, 0, ?, ?)",
        id,
        ownerId,
        "Push Day",
        Timestamp.from(updatedAt),
        deletedAt == null ? null : Timestamp.from(deletedAt));
  }

  @Test
  void should_returnBothRows_when_twoShareAnUpdatedAtToTheMicrosecond() {
    // given: two routines written at one instant, and a page that ends between them
    UUID owner = insertUser(uniqueEmail("sync-tie"));
    Instant tie = Instant.parse("2026-08-20T10:00:00.123456Z");
    UUID lower = UUID.fromString("018f5b10-0000-7000-8000-00000000000a");
    UUID higher = UUID.fromString("018f5b10-0000-7000-8000-00000000000b");
    insertRoutine(owner, higher, tie, null);
    insertRoutine(owner, lower, tie, null);

    // when: the first page of one row is walked, then resumed from its cursor
    List<SyncRecord> firstPage = handler.pull(owner, null, 1);
    assertThat(firstPage).singleElement().satisfies(r -> assertThat(r.entityId()).isEqualTo(lower));

    InstantPosition cursor =
        new InstantPosition(firstPage.get(0).updatedAt(), firstPage.get(0).entityId());
    List<SyncRecord> secondPage = handler.pull(owner, cursor, 1);

    // then: the second row arrives on page two rather than being skipped
    assertThat(secondPage)
        .singleElement()
        .satisfies(r -> assertThat(r.entityId()).isEqualTo(higher));
  }

  @Test
  void should_includeTombstones_when_walkingTheFeed() {
    // given: a deleted routine
    UUID owner = insertUser(uniqueEmail("sync-tombstone"));
    UUID id = UuidV7.generate();
    Instant updatedAt = Instant.parse("2026-08-21T09:00:00Z");
    Instant deletedAt = Instant.parse("2026-08-21T09:05:00Z");
    insertRoutine(owner, id, updatedAt, deletedAt);

    // when
    List<SyncRecord> page = handler.pull(owner, null, 10);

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
