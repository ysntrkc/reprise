package com.reprise.sync;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.reprise.exception.ResourceNotFoundException;

/**
 * Test coverage for {@link SyncRecord#tombstone()}, ensuring correct identification of tombstoned
 * records (deleted rows) vs. live records, and for {@link SyncRecord#ofRow} — the three answers a
 * keyset row can produce, including the one a concurrent delete forces.
 */
class SyncRecordTest {

  private static final Instant UPDATED_AT = Instant.parse("2026-08-24T12:00:00Z");
  private static final Instant DELETED_AT = Instant.parse("2026-08-24T13:00:00Z");
  private static final UUID ENTITY_ID = UUID.randomUUID();

  @Test
  void should_returnTrue_when_deletedAtIsPresent() {
    // given
    SyncRecord record =
        new SyncRecord(SyncEntityType.ROUTINE, ENTITY_ID, UPDATED_AT, DELETED_AT, null);

    // when
    boolean isTombstone = record.tombstone();

    // then
    assertThat(isTombstone).isTrue();
  }

  @Test
  void should_returnFalse_when_deletedAtIsNull() {
    // given
    Object payload = new Object();
    SyncRecord record =
        new SyncRecord(SyncEntityType.ROUTINE, ENTITY_ID, UPDATED_AT, null, payload);

    // when
    boolean isTombstone = record.tombstone();

    // then
    assertThat(isTombstone).isFalse();
  }

  @Test
  void should_carryTheTombstone_when_theKeysetRowWasAlreadyDeleted() {
    // given/when: a row the keyset query itself saw as deleted — the payload is never resolved
    Optional<SyncRecord> record =
        SyncRecord.ofRow(
            SyncEntityType.ROUTINE,
            ENTITY_ID,
            UPDATED_AT,
            DELETED_AT,
            () -> {
              throw new AssertionError("a tombstoned row must not resolve a payload");
            });

    // then
    assertThat(record)
        .contains(new SyncRecord(SyncEntityType.ROUTINE, ENTITY_ID, UPDATED_AT, DELETED_AT, null));
  }

  @Test
  void should_carryTheResolvedPayload_when_theRowIsStillLive() {
    // given
    Object payload = new Object();

    // when
    Optional<SyncRecord> record =
        SyncRecord.ofRow(SyncEntityType.ROUTINE, ENTITY_ID, UPDATED_AT, null, () -> payload);

    // then
    assertThat(record)
        .contains(new SyncRecord(SyncEntityType.ROUTINE, ENTITY_ID, UPDATED_AT, null, payload));
  }

  @Test
  void should_answerWithNothing_when_theRowVanishedBeforeItsPayloadWasResolved() {
    // given: the keyset query saw the row live, and another device deleted it before the payload
    // read — which is the only way the aggregate's own get() reports it missing
    // when
    Optional<SyncRecord> record =
        SyncRecord.ofRow(
            SyncEntityType.WORKOUT_SESSION,
            ENTITY_ID,
            UPDATED_AT,
            null,
            () -> {
              throw new ResourceNotFoundException("Session not found");
            });

    // then: dropped from the page rather than thrown out of it
    assertThat(record).isEmpty();
  }
}
