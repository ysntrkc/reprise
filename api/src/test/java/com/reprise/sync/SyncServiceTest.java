package com.reprise.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.reprise.common.util.UuidV7;
import com.reprise.security.crypto.FieldDecryptionException;
import com.reprise.sync.dto.request.MutationRequest;
import com.reprise.sync.dto.request.PushRequest;
import com.reprise.sync.dto.response.PushResponse;
import com.reprise.sync.dto.response.SyncStatusResponse;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

class SyncServiceTest {

  private static final Instant FROZEN = Instant.parse("2026-08-21T12:00:00Z");
  private static final UUID USER = UuidV7.generate();

  private final MutationApplier applier = mock(MutationApplier.class);

  /**
   * The factory is a mock and no test here stubs it: {@code push} never resolves a handler — that
   * is {@code MutationApplier}'s job — and it is a constructor dependency only because {@code
   * status} fans out across the handlers. Its presence must not change a single push assertion.
   */
  private final SyncHandlerFactory handlers = mock(SyncHandlerFactory.class);

  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

  private final SyncService service =
      new SyncService(applier, handlers, Clock.fixed(FROZEN, ZoneOffset.UTC), meters);

  @Test
  void should_countEachConflictByTypeAndReason_when_mutationsAreRefused() {
    // given: two stale routines, one deleted session and one applied routine
    when(applier.applyInOwnTransaction(eq(USER), any()))
        .thenReturn(MutationOutcome.conflict(ConflictReason.VERSION_MISMATCH, 4, "server copy"))
        .thenReturn(MutationOutcome.conflict(ConflictReason.VERSION_MISMATCH, 7, "server copy"))
        .thenReturn(MutationOutcome.conflict(ConflictReason.DELETED, 2, "server copy"))
        .thenReturn(MutationOutcome.applied());
    List<MutationRequest> batch =
        List.of(
            upsert(SyncEntityType.ROUTINE),
            upsert(SyncEntityType.ROUTINE),
            upsert(SyncEntityType.WORKOUT_SESSION),
            upsert(SyncEntityType.ROUTINE));

    // when
    service.push(USER, new PushRequest(UuidV7.generate(), batch));

    // then: one series per type and reason, and nothing for the applied mutation
    assertThat(conflictCount("ROUTINE", "VERSION_MISMATCH")).isEqualTo(2.0);
    assertThat(conflictCount("WORKOUT_SESSION", "DELETED")).isEqualTo(1.0);
    assertThat(meters.find("reprise.sync.conflicts").counters()).hasSize(2);
    // and: the tags are exactly type and reason, never an id or a version
    assertThat(meters.find("reprise.sync.conflicts").counters())
        .allSatisfy(
            counter ->
                assertThat(counter.getId().getTags())
                    .extracting(tag -> tag.getKey())
                    .containsExactlyInAnyOrder("type", "reason"));
  }

  private double conflictCount(String type, String reason) {
    return meters
        .get("reprise.sync.conflicts")
        .tag("type", type)
        .tag("reason", reason)
        .counter()
        .count();
  }

  @Test
  void should_reportBothLists_when_someMutationsConflict() {
    // given: three mutations, the middle one stale
    MutationRequest first = upsert(SyncEntityType.ROUTINE);
    MutationRequest stale = upsert(SyncEntityType.ROUTINE);
    MutationRequest last = upsert(SyncEntityType.WORKOUT_SESSION);
    when(applier.applyInOwnTransaction(eq(USER), any()))
        .thenReturn(MutationOutcome.applied())
        .thenReturn(MutationOutcome.conflict(ConflictReason.VERSION_MISMATCH, 4, "server copy"))
        .thenReturn(MutationOutcome.applied());

    // when
    PushResponse response =
        service.push(USER, new PushRequest(UuidV7.generate(), List.of(first, stale, last)));

    // then: the conflict did not stop the batch
    assertThat(response.applied()).containsExactly(first.entityId(), last.entityId());
    assertThat(response.conflicts()).hasSize(1);
    assertThat(response.conflicts().get(0).entityId()).isEqualTo(stale.entityId());
    assertThat(response.conflicts().get(0).serverVersion()).isEqualTo(4);
    assertThat(response.serverTime()).isEqualTo(FROZEN);

    // and: what actually reached the applier for "first" was not silently reshaped in transit
    ArgumentCaptor<Mutation> mutationCaptor = ArgumentCaptor.forClass(Mutation.class);
    verify(applier, times(3)).applyInOwnTransaction(eq(USER), mutationCaptor.capture());
    assertThat(mutationCaptor.getAllValues().get(0))
        .isEqualTo(
            new Mutation(
                first.entityType(),
                first.operation(),
                first.entityId(),
                first.baseVersion(),
                first.clientUpdatedAt(),
                first.payload(),
                null));
  }

  @Test
  void should_recordAConflict_when_theApplierThrowsUnexpectedly() {
    // given: mutation 2 of 3 fails outright instead of returning an outcome — e.g. a
    // TransactionSystemException from a commit hitting a rollback-only transaction
    MutationRequest first = upsert(SyncEntityType.ROUTINE);
    MutationRequest broken = upsert(SyncEntityType.ROUTINE);
    MutationRequest last = upsert(SyncEntityType.WORKOUT_SESSION);
    when(applier.applyInOwnTransaction(eq(USER), any()))
        .thenReturn(MutationOutcome.applied())
        .thenThrow(new RuntimeException("commit failed on a rollback-only transaction"))
        .thenReturn(MutationOutcome.applied());

    // when
    PushResponse response =
        service.push(USER, new PushRequest(UuidV7.generate(), List.of(first, broken, last)));

    // then: the batch continued past the failure, and it surfaced as one conflict, not a 500
    assertThat(response.applied()).containsExactly(first.entityId(), last.entityId());
    assertThat(response.conflicts()).hasSize(1);
    assertThat(response.conflicts().get(0).entityId()).isEqualTo(broken.entityId());
    assertThat(response.conflicts().get(0).reason()).isEqualTo(ConflictReason.APPLY_FAILED);
    assertThat(response.conflicts().get(0).serverVersion()).isNull();
    assertThat(response.conflicts().get(0).serverPayload()).isNull();
    verify(applier, times(3)).applyInOwnTransaction(eq(USER), any());
  }

  @Test
  void should_rethrowDecryptionException_when_theApplierEncountersCorruptedCiphertext() {
    // given: the applier throws a runtime failure caused by FieldDecryptionException
    MutationRequest first = upsert(SyncEntityType.SYMPTOM_ENTRY);
    FieldDecryptionException failure = new FieldDecryptionException();
    when(applier.applyInOwnTransaction(eq(USER), any()))
        .thenThrow(new IllegalStateException("wrapped", failure));

    // when / then: push does not convert it to APPLY_FAILED; it rethrows
    PushRequest request = new PushRequest(UuidV7.generate(), List.of(first));
    assertThatThrownBy(() -> service.push(USER, request))
        .isInstanceOf(IllegalStateException.class)
        .matches(FieldDecryptionException::inCauseChain);
  }

  @Test
  void should_attemptEveryMutation_when_oneConflicts() {
    // given: the first of three conflicts
    when(applier.applyInOwnTransaction(eq(USER), any()))
        .thenReturn(MutationOutcome.conflict(ConflictReason.DELETED, 2, "tombstone"))
        .thenReturn(MutationOutcome.applied())
        .thenReturn(MutationOutcome.applied());

    // when
    service.push(
        USER,
        new PushRequest(
            UuidV7.generate(),
            List.of(
                upsert(SyncEntityType.ROUTINE),
                upsert(SyncEntityType.ROUTINE),
                upsert(SyncEntityType.ROUTINE))));

    // then: a conflict is a result, not a stop condition
    verify(applier, times(3)).applyInOwnTransaction(eq(USER), any());
  }

  @Test
  void should_refuseBeforeResolvingAHandler_when_theTypeIsNotPushable() {
    // given: EXERCISE flows down only
    MutationRequest pushed = upsert(SyncEntityType.EXERCISE);

    // when
    PushResponse response = service.push(USER, new PushRequest(UuidV7.generate(), List.of(pushed)));

    // then: reported as FORBIDDEN without the applier ever being asked
    assertThat(response.applied()).isEmpty();
    assertThat(response.conflicts()).hasSize(1);
    assertThat(response.conflicts().get(0).reason()).isEqualTo(ConflictReason.FORBIDDEN);
    verify(applier, times(0)).applyInOwnTransaction(any(), any());
  }

  @Test
  void should_takeTheNewestChangeAndTheOldestTombstone_when_handlersDisagree() {
    // given: three handlers, each answering for its own tables
    Instant recent = FROZEN.minusSeconds(60);
    Instant older = FROZEN.minusSeconds(3600);
    Instant ancient = FROZEN.minusSeconds(86_400);
    // Built before the factory is stubbed: each of these stubs a mock of its own, and nesting
    // that inside when(handlers.all()) leaves Mockito mid-stubbing.
    List<SyncHandler> three =
        List.of(handler(older, older), handler(recent, ancient), handler(ancient, recent));
    when(handlers.all()).thenReturn(three);

    // when
    SyncStatusResponse status = service.status(USER);

    // then: the maximum for latestChangeAt and the minimum for tombstoneHorizon. Both are the
    // conservative direction: a client must pull again if *any* type has moved, and must reload
    // wholesale if *any* type has already lost tombstones it would need.
    assertThat(status.serverTime()).isEqualTo(FROZEN);
    assertThat(status.latestChangeAt()).isEqualTo(recent);
    assertThat(status.tombstoneHorizon()).isEqualTo(ancient);
  }

  @Test
  void should_reportNothingButTheTime_when_noHandlerHasAnAnswer() {
    // given: a brand-new account — nothing changed, nothing deleted
    List<SyncHandler> silent = List.of(handler(null, null), handler(null, null));
    when(handlers.all()).thenReturn(silent);

    // when
    SyncStatusResponse status = service.status(USER);

    // then: null rather than a stand-in instant. The horizon in particular is defined against the
    // table, so "no tombstone exists" has to be distinguishable from "the oldest one is at T".
    assertThat(status.serverTime()).isEqualTo(FROZEN);
    assertThat(status.latestChangeAt()).isNull();
    assertThat(status.tombstoneHorizon()).isNull();
  }

  private static SyncHandler handler(Instant latestChange, Instant oldestTombstone) {
    SyncHandler handler = mock(SyncHandler.class);
    when(handler.latestChange(USER)).thenReturn(Optional.ofNullable(latestChange));
    when(handler.oldestTombstone(USER)).thenReturn(Optional.ofNullable(oldestTombstone));
    return handler;
  }

  private static MutationRequest upsert(SyncEntityType type) {
    return new MutationRequest(
        type, SyncOperation.UPSERT, UuidV7.generate(), 1, FROZEN, null, null);
  }
}
