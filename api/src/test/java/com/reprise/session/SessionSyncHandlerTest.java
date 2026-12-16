package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.validation.Validation;
import jakarta.validation.Validator;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.reprise.common.util.CursorCodec.InstantPosition;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.BusinessRuleException;
import com.reprise.exception.DuplicateResourceException;
import com.reprise.exception.VersionConflictException;
import com.reprise.fixture.CapturedLog;
import com.reprise.session.dto.request.CreateSessionRequest;
import com.reprise.session.dto.request.ReplaceSessionRequest;
import com.reprise.session.dto.response.WorkoutSessionResponse;
import com.reprise.sync.ConflictReason;
import com.reprise.sync.Mutation;
import com.reprise.sync.MutationOutcome;
import com.reprise.sync.SyncEntityType;
import com.reprise.sync.SyncOperation;
import com.reprise.sync.SyncRecord;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class SessionSyncHandlerTest {

  private static final UUID USER = UuidV7.generate();
  private static final UUID STRANGER = UuidV7.generate();
  private static final UUID SESSION = UuidV7.generate();
  private static final Instant CLIENT_UPDATED_AT = Instant.parse("2026-08-20T06:30:00Z");
  private static final ObjectMapper MAPPER = JsonMapper.builder().findAndAddModules().build();
  private static final String PRIVATE_TEXT = "Left shoulder ached through every set";

  /**
   * The real Bean Validation engine, not a mock: {@code bind} now runs the request record's own
   * constraints, and a stubbed validator would prove only that the handler calls something.
   */
  private static final Validator VALIDATOR =
      Validation.buildDefaultValidatorFactory().getValidator();

  private final WorkoutSessionService service = mock(WorkoutSessionService.class);
  private final WorkoutSessionRepository repository = mock(WorkoutSessionRepository.class);
  private final SessionSyncHandler handler =
      new SessionSyncHandler(service, repository, MAPPER, VALIDATOR);

  @Test
  void should_declareItsType_when_asked() {
    // given / when / then
    assertThat(handler.type()).isEqualTo(SyncEntityType.WORKOUT_SESSION);
  }

  // ===================================================================================
  // CRITICAL 1 — the row is looked up first; the writer is never asked about a row it
  // would 404 on, so no path depends on noRollbackFor for anything but VersionConflictException.
  // ===================================================================================

  @Test
  void should_reportVersionMismatch_when_theServerRowMovedOn() {
    // given: an owned, live row, and the writer itself refuses the stale If-Match
    when(repository.findById(SESSION)).thenReturn(Optional.of(liveRow(USER, 4)));
    when(service.replace(eq(USER), eq(SESSION), eq(3), any(), eq(null)))
        .thenThrow(new VersionConflictException("stale", 4));
    WorkoutSessionResponse response = mock(WorkoutSessionResponse.class);
    when(service.assembleLive(any())).thenReturn(response);

    // when
    MutationOutcome outcome = handler.apply(USER, upsert(3));

    // then: a conflict, not an exception escaping into the batch loop
    assertThat(outcome.wasApplied()).isFalse();
    assertThat(outcome.reason()).isEqualTo(ConflictReason.VERSION_MISMATCH);
    assertThat(outcome.serverVersion()).isEqualTo(4);
    assertThat(outcome.serverPayload()).isEqualTo(response);
  }

  @Test
  void should_reportVersionMismatch_when_baseVersionIsNullAndTheOwnedRowExists() {
    // given: the client asserts the row is new, but the caller's own live row already has that id
    when(repository.findById(SESSION)).thenReturn(Optional.of(liveRow(USER, 7)));
    WorkoutSessionResponse response = mock(WorkoutSessionResponse.class);
    when(service.assembleLive(any())).thenReturn(response);

    // when
    MutationOutcome outcome = handler.apply(USER, upsert(null));

    // then: refused without writing — a client that lost its sync record must not overwrite
    assertThat(outcome.reason()).isEqualTo(ConflictReason.VERSION_MISMATCH);
    assertThat(outcome.serverVersion()).isEqualTo(7);
    verify(service, never()).replace(any(), any(), anyInt(), any(), any());
  }

  @Test
  void should_createTheSession_when_baseVersionIsNullAndTheRowDoesNotExist() {
    // given: the client asserts the row is new, and it really is
    when(repository.findById(SESSION)).thenReturn(Optional.empty());

    // when
    MutationOutcome outcome = handler.apply(USER, upsert(null));

    // then
    assertThat(outcome.wasApplied()).isTrue();
    verify(service).create(eq(USER), any(CreateSessionRequest.class), eq(null));
  }

  @Test
  void should_replaceTheSession_when_baseVersionMatchesAnOwnedLiveRow() {
    // given: an ordinary, agreeing update — the row is confirmed live and owned before the write
    when(repository.findById(SESSION)).thenReturn(Optional.of(liveRow(USER, 5)));
    when(service.replace(eq(USER), eq(SESSION), eq(5), any(), eq(null)))
        .thenReturn(mock(WorkoutSessionResponse.class));

    // when
    MutationOutcome outcome = handler.apply(USER, upsert(5));

    // then
    assertThat(outcome).isEqualTo(MutationOutcome.applied());
  }

  @Test
  void should_deleteTheSession_when_theRowIsOwnedAndLive() {
    // given
    when(repository.findById(SESSION)).thenReturn(Optional.of(liveRow(USER, 6)));

    // when
    MutationOutcome outcome = handler.apply(USER, delete(6));

    // then
    assertThat(outcome).isEqualTo(MutationOutcome.applied());
    verify(service).delete(USER, SESSION, 6);
  }

  /**
   * The {@code serverPayload} assertion below is a security property, so it is stubbed to be able
   * to fail. {@code service.get} is the only route a payload could arrive by, and an unstubbed mock
   * answers null for every argument — so a handler mutated to hand back the stranger's whole row
   * left this test green. It is stubbed for <em>both</em> callers a mutation could plausibly use:
   * the caller's own id, which is what {@code liveCopy} passes, and the owner's, which is what a
   * handler reaching for "the row's real copy" would pass.
   */
  @Test
  void should_reportForbidden_when_theRowBelongsToAnotherUser_onReplace() {
    // given: another user's session is pushed by id — never asked of the writer, so it never 404s
    when(repository.findById(SESSION)).thenReturn(Optional.of(liveRow(STRANGER, 1)));
    WorkoutSessionResponse strangersCopy = mock(WorkoutSessionResponse.class);
    when(service.assembleLive(any())).thenReturn(strangersCopy);
    when(service.assembleIncludingTombstoned(any())).thenReturn(strangersCopy);

    // when
    MutationOutcome outcome = handler.apply(USER, upsert(1));

    // then: no payload — that would be an existence oracle — and the writer was never called
    assertThat(outcome.reason()).isEqualTo(ConflictReason.FORBIDDEN);
    assertThat(outcome.serverPayload()).isNull();
    verify(service, never()).replace(any(), any(), anyInt(), any(), any());
  }

  @Test
  void should_reportForbidden_when_theRowBelongsToAnotherUser_onDelete() {
    // given
    when(repository.findById(SESSION)).thenReturn(Optional.of(liveRow(STRANGER, 1)));

    // when
    MutationOutcome outcome = handler.apply(USER, delete(1));

    // then
    assertThat(outcome.reason()).isEqualTo(ConflictReason.FORBIDDEN);
    verify(service, never()).delete(any(), any(), anyInt());
  }

  @Test
  void should_reportDeleted_when_theOwnRowIsTombstoned_onReplace() {
    // given: the caller's own row, but tombstoned server-side — carries the tombstoned copy
    WorkoutSession tombstoned = tombstonedRow(USER, 9);
    when(repository.findById(SESSION)).thenReturn(Optional.of(tombstoned));
    WorkoutSessionResponse response = mock(WorkoutSessionResponse.class);
    when(service.assembleIncludingTombstoned(tombstoned)).thenReturn(response);

    // when
    MutationOutcome outcome = handler.apply(USER, upsert(1));

    // then: §3.4 — the tombstoned copy, not a null payload, so the user can restore-or-discard
    assertThat(outcome.reason()).isEqualTo(ConflictReason.DELETED);
    assertThat(outcome.serverVersion()).isEqualTo(9);
    assertThat(outcome.serverPayload()).isEqualTo(response);
    verify(service, never()).replace(any(), any(), anyInt(), any(), any());
  }

  @Test
  void should_reportDeleted_when_theOwnRowIsTombstoned_onDelete() {
    // given
    WorkoutSession tombstoned = tombstonedRow(USER, 2);
    when(repository.findById(SESSION)).thenReturn(Optional.of(tombstoned));
    when(service.assembleIncludingTombstoned(tombstoned))
        .thenReturn(mock(WorkoutSessionResponse.class));

    // when
    MutationOutcome outcome = handler.apply(USER, delete(1));

    // then
    assertThat(outcome.reason()).isEqualTo(ConflictReason.DELETED);
    verify(service, never()).delete(any(), any(), anyInt());
  }

  @Test
  void should_reportDeleted_when_baseVersionIsNullAndTheOwnRowIsTombstoned() {
    // given: the client thinks the id is free, but the caller tombstoned it themselves
    WorkoutSession tombstoned = tombstonedRow(USER, 3);
    when(repository.findById(SESSION)).thenReturn(Optional.of(tombstoned));
    when(service.assembleIncludingTombstoned(tombstoned))
        .thenReturn(mock(WorkoutSessionResponse.class));

    // when
    MutationOutcome outcome = handler.apply(USER, upsert(null));

    // then: not VERSION_MISMATCH — the client needs to know it was deleted, not just stale
    assertThat(outcome.reason()).isEqualTo(ConflictReason.DELETED);
  }

  @Test
  void should_reportNotFound_when_theRowNeverExisted_onReplace() {
    // given
    when(repository.findById(SESSION)).thenReturn(Optional.empty());

    // when
    MutationOutcome outcome = handler.apply(USER, upsert(1));

    // then
    assertThat(outcome.reason()).isEqualTo(ConflictReason.NOT_FOUND);
    assertThat(outcome.serverVersion()).isNull();
    assertThat(outcome.serverPayload()).isNull();
    verify(service, never()).replace(any(), any(), anyInt(), any(), any());
  }

  @Test
  void should_reportNotFound_when_theRowNeverExisted_onDelete() {
    // given
    when(repository.findById(SESSION)).thenReturn(Optional.empty());

    // when
    MutationOutcome outcome = handler.apply(USER, delete(1));

    // then
    assertThat(outcome.reason()).isEqualTo(ConflictReason.NOT_FOUND);
    verify(service, never()).delete(any(), any(), anyInt());
  }

  // ===================================================================================
  // CRITICAL 2 — the envelope's entityId is authoritative on create, not the payload's own id.
  // ===================================================================================

  @Test
  void should_useTheEnvelopeEntityId_when_creating() {
    // given
    when(repository.findById(SESSION)).thenReturn(Optional.empty());

    // when
    handler.apply(USER, upsert(null));

    // then: the id the client synced against, never the payload's own (unset) id
    verify(service)
        .create(
            eq(USER),
            org.mockito.ArgumentMatchers.<CreateSessionRequest>argThat(
                request -> SESSION.equals(request.id())),
            eq(null));
  }

  /**
   * The fixture payload above carries no {@code id} at all, so it proves only "the envelope is used
   * when the payload has none" — not that the envelope wins a genuine disagreement. A payload
   * naming a <em>different</em> id closes that gap.
   */
  @Test
  void should_preferTheEnvelopeEntityId_when_thePayloadNamesADifferentId() {
    // given: a payload naming a conflicting id of its own
    when(repository.findById(SESSION)).thenReturn(Optional.empty());
    UUID conflicting = UuidV7.generate();
    ObjectNode payload = MAPPER.createObjectNode();
    payload.put("performedOn", "2026-08-20");
    payload.put("id", conflicting.toString());
    Mutation mutation =
        new Mutation(
            SyncEntityType.WORKOUT_SESSION,
            SyncOperation.UPSERT,
            SESSION,
            null,
            CLIENT_UPDATED_AT,
            payload,
            null);

    // when
    handler.apply(USER, mutation);

    // then: the envelope's id, not the payload's conflicting one
    verify(service)
        .create(
            eq(USER),
            org.mockito.ArgumentMatchers.<CreateSessionRequest>argThat(
                request -> SESSION.equals(request.id()) && !conflicting.equals(request.id())),
            eq(null));
  }

  // ===================================================================================
  // IMPORTANT 5 — the envelope's clientUpdatedAt is authoritative over the payload's own.
  // ===================================================================================

  @Test
  void should_useTheEnvelopeClientUpdatedAt_when_creating() {
    // given
    when(repository.findById(SESSION)).thenReturn(Optional.empty());

    // when
    handler.apply(USER, upsert(null));

    // then
    verify(service)
        .create(
            eq(USER),
            org.mockito.ArgumentMatchers.<CreateSessionRequest>argThat(
                request -> CLIENT_UPDATED_AT.equals(request.clientUpdatedAt())),
            eq(null));
  }

  @Test
  void should_useTheEnvelopeClientUpdatedAt_when_replacing() {
    // given
    when(repository.findById(SESSION)).thenReturn(Optional.of(liveRow(USER, 5)));
    when(service.replace(eq(USER), eq(SESSION), eq(5), any(), eq(null)))
        .thenReturn(mock(WorkoutSessionResponse.class));

    // when
    handler.apply(USER, upsert(5));

    // then
    verify(service)
        .replace(
            eq(USER),
            eq(SESSION),
            eq(5),
            org.mockito.ArgumentMatchers.<ReplaceSessionRequest>argThat(
                request -> CLIENT_UPDATED_AT.equals(request.clientUpdatedAt())),
            eq(null));
  }

  // ===================================================================================
  // CRITICAL 3 — MALFORMED, permanent, never APPLY_FAILED.
  // ===================================================================================

  @Test
  void should_reportMalformed_when_upsertPayloadIsNull() {
    // given: a malformed push — UPSERT without a payload is not a version disagreement
    Mutation malformed =
        new Mutation(
            SyncEntityType.WORKOUT_SESSION, SyncOperation.UPSERT, SESSION, 1, null, null, null);

    // when
    MutationOutcome outcome = handler.apply(USER, malformed);

    // then: permanent, so MALFORMED — not APPLY_FAILED, which promises a retry can succeed
    assertThat(outcome.reason()).isEqualTo(ConflictReason.MALFORMED);
    assertThat(outcome.serverVersion()).isNull();
    assertThat(outcome.serverPayload()).isNull();
  }

  @Test
  void should_reportVersionMismatch_when_aDeleteWithoutABaseVersionMeetsTheOwnedRow() {
    // given: a delete queued while this row's create was still in flight, so it never learned a
    // version. Its device recognises the conflict as its own create and rebases the delete.
    when(repository.findById(SESSION)).thenReturn(Optional.of(liveRow(USER, 0)));
    WorkoutSessionResponse response = mock(WorkoutSessionResponse.class);
    when(service.assembleLive(any())).thenReturn(response);
    Mutation delete =
        new Mutation(
            SyncEntityType.WORKOUT_SESSION, SyncOperation.DELETE, SESSION, null, null, null, null);

    // when
    MutationOutcome outcome = handler.apply(USER, delete);

    // then: nothing deleted, and the live copy goes back with its version
    assertThat(outcome.reason()).isEqualTo(ConflictReason.VERSION_MISMATCH);
    assertThat(outcome.serverVersion()).isZero();
    assertThat(outcome.serverPayload()).isSameAs(response);
    verify(service, never()).delete(any(), any(), anyInt());
  }

  @Test
  void should_reportNotFound_when_aDeleteWithoutABaseVersionNamesNoRow() {
    // given: the create it followed never reached the server
    when(repository.findById(SESSION)).thenReturn(Optional.empty());
    Mutation delete =
        new Mutation(
            SyncEntityType.WORKOUT_SESSION, SyncOperation.DELETE, SESSION, null, null, null, null);

    // when / then: the client drops it, since the row it wanted gone does not exist
    assertThat(handler.apply(USER, delete).reason()).isEqualTo(ConflictReason.NOT_FOUND);
  }

  @Test
  void should_reportMalformed_when_thePayloadWillNotBind() {
    // given: an array where an object is expected — convertValue raises a databind failure
    when(repository.findById(SESSION)).thenReturn(Optional.of(liveRow(USER, 1)));
    Mutation malformed =
        new Mutation(
            SyncEntityType.WORKOUT_SESSION,
            SyncOperation.UPSERT,
            SESSION,
            1,
            CLIENT_UPDATED_AT,
            MAPPER.createArrayNode(),
            null);

    // when
    MutationOutcome outcome = handler.apply(USER, malformed);

    // then
    assertThat(outcome.reason()).isEqualTo(ConflictReason.MALFORMED);
  }

  /**
   * {@code bind}'s own {@code validator.validate} reaches {@code @SingleEffortScale} on {@code
   * ExerciseSetFields} the same as {@code WorkoutSessionController}'s {@code @Valid @RequestBody}
   * does — the identical validator over the identical object graph — so a pushed set carrying both
   * {@code rir} and {@code rpe} never reaches {@code sessions.replace} at all, and never the 409
   * {@code chk_sets_effort_scale} would otherwise answer with.
   */
  @Test
  void should_reportMalformed_when_aPushedSetCarriesBothRirAndRpe() {
    // given: an owned, live row — bind() runs before the writer is ever asked
    when(repository.findById(SESSION)).thenReturn(Optional.of(liveRow(USER, 1)));
    ObjectNode payload = MAPPER.createObjectNode();
    payload.put("performedOn", "2026-08-20");
    ObjectNode exercise = payload.putArray("exercises").addObject();
    exercise.put("customName", "Bench Press");
    exercise.put("orderIndex", 0);
    exercise.put("kind", "STRENGTH");
    ObjectNode set = exercise.putArray("sets").addObject();
    set.put("setIndex", 0);
    set.put("setType", "WORKING");
    set.put("rir", 2);
    set.put("rpe", 8);

    // when
    MutationOutcome outcome = handler.apply(USER, upsertOf(payload, 1));

    // then: permanent, so MALFORMED — the writer is never called
    assertThat(outcome.reason()).isEqualTo(ConflictReason.MALFORMED);
    verify(service, never()).replace(any(), any(), anyInt(), any(), any());
  }

  /**
   * The field-level half of the same cascade: {@code rpe}'s own 6–10 floor, reached the same way.
   */
  @Test
  void should_reportMalformed_when_aPushedSetHasRpeBelowItsFloor() {
    // given: RPE 3 — below the scale's floor of 6
    when(repository.findById(SESSION)).thenReturn(Optional.of(liveRow(USER, 1)));
    ObjectNode payload = MAPPER.createObjectNode();
    payload.put("performedOn", "2026-08-20");
    ObjectNode exercise = payload.putArray("exercises").addObject();
    exercise.put("customName", "Bench Press");
    exercise.put("orderIndex", 0);
    exercise.put("kind", "STRENGTH");
    ObjectNode set = exercise.putArray("sets").addObject();
    set.put("setIndex", 0);
    set.put("setType", "WORKING");
    set.put("rpe", 3);

    // when
    MutationOutcome outcome = handler.apply(USER, upsertOf(payload, 1));

    // then
    assertThat(outcome.reason()).isEqualTo(ConflictReason.MALFORMED);
    verify(service, never()).replace(any(), any(), anyInt(), any(), any());
  }

  /**
   * The same half of the cascade for the other scale, and the one that matters most here: without
   * {@code @DecimalMin}/{@code @DecimalMax} on {@code ExerciseSetFields.rir}, an out-of-range
   * {@code rir} binds cleanly, reaches {@code chk_sets_rir} inside the {@code REQUIRES_NEW} commit,
   * and {@code SyncService.outcomeFor}'s catch-all reports {@code APPLY_FAILED} — the reason the
   * sync design treats as transient, so the client's outbox retries forever a mutation no retry can
   * fix. {@code MALFORMED} is permanent, and permanent is what this is.
   */
  @Test
  void should_reportMalformed_when_aPushedSetHasRirAboveItsCeiling() {
    // given: RIR 12 — above the scale's ceiling of 10
    when(repository.findById(SESSION)).thenReturn(Optional.of(liveRow(USER, 1)));
    ObjectNode payload = MAPPER.createObjectNode();
    payload.put("performedOn", "2026-08-20");
    ObjectNode exercise = payload.putArray("exercises").addObject();
    exercise.put("customName", "Bench Press");
    exercise.put("orderIndex", 0);
    exercise.put("kind", "STRENGTH");
    ObjectNode set = exercise.putArray("sets").addObject();
    set.put("setIndex", 0);
    set.put("setType", "WORKING");
    set.put("rir", 12);

    // when
    MutationOutcome outcome = handler.apply(USER, upsertOf(payload, 1));

    // then
    assertThat(outcome.reason()).isEqualTo(ConflictReason.MALFORMED);
    verify(service, never()).replace(any(), any(), anyInt(), any(), any());
  }

  @Test
  void should_reportMalformed_when_theWriterRefusesABusinessRule() {
    // given: BR-02 — a completed session must carry completedAt
    when(repository.findById(SESSION)).thenReturn(Optional.of(liveRow(USER, 1)));
    when(service.replace(eq(USER), eq(SESSION), eq(1), any(), eq(null)))
        .thenThrow(new BusinessRuleException("A completed session must record when it completed"));

    // when
    MutationOutcome outcome = handler.apply(USER, upsert(1));

    // then
    assertThat(outcome.reason()).isEqualTo(ConflictReason.MALFORMED);
  }

  @Test
  void should_reportReopenWindowClosedWithBothCopies_when_theWriterRefusesTheWindow() {
    // given: an owned live row; the writer refuses the reopen
    when(repository.findById(SESSION)).thenReturn(Optional.of(liveRow(USER, 6)));
    when(service.replace(eq(USER), eq(SESSION), eq(6), any(), eq(null)))
        .thenThrow(new ReopenWindowClosedException());
    WorkoutSessionResponse live = mock(WorkoutSessionResponse.class);
    when(service.assembleLive(any())).thenReturn(live);

    // when
    MutationOutcome outcome = handler.apply(USER, upsert(6));

    // then: a choice for the user, not MALFORMED's dead letter
    assertThat(outcome.reason()).isEqualTo(ConflictReason.REOPEN_WINDOW_CLOSED);
    assertThat(outcome.serverVersion()).isEqualTo(6);
    assertThat(outcome.serverPayload()).isEqualTo(live);
  }

  @Test
  void should_passTheClientsReopenedAt_when_thePayloadCarriesOne() {
    // given
    when(repository.findById(SESSION)).thenReturn(Optional.of(liveRow(USER, 2)));
    ObjectNode payload = (ObjectNode) upsert(2).payload();
    payload.put("reopenedAt", "2026-08-19T08:00:00Z");

    // when
    handler.apply(USER, upsertOf(payload, 2));

    // then
    ArgumentCaptor<ReplaceSessionRequest> bound =
        ArgumentCaptor.forClass(ReplaceSessionRequest.class);
    verify(service).replace(eq(USER), eq(SESSION), eq(2), bound.capture(), eq(null));
    assertThat(bound.getValue().reopenedAt()).isEqualTo(Instant.parse("2026-08-19T08:00:00Z"));
  }

  @Test
  void should_fallBackToTheEnvelopeClientUpdatedAt_when_thePayloadCarriesNoReopenedAt() {
    // given: a bundle predating reopenedAt (spec §3.5)
    when(repository.findById(SESSION)).thenReturn(Optional.of(liveRow(USER, 2)));

    // when
    handler.apply(USER, upsert(2));

    // then
    ArgumentCaptor<ReplaceSessionRequest> bound =
        ArgumentCaptor.forClass(ReplaceSessionRequest.class);
    verify(service).replace(eq(USER), eq(SESSION), eq(2), bound.capture(), eq(null));
    assertThat(bound.getValue().reopenedAt()).isEqualTo(CLIENT_UPDATED_AT);
  }

  @Test
  void should_logTheRefusedFieldsAndNotThePayload_when_aPushIsRefusedAsMalformed() {
    // given: a replacement its own constraints refuse — no performedOn — carrying a note no log
    // line may ever repeat
    when(repository.findById(SESSION)).thenReturn(Optional.of(liveRow(USER, 1)));
    ObjectNode payload = MAPPER.createObjectNode();
    payload.put("note", PRIVATE_TEXT);

    try (CapturedLog log = CapturedLog.raisingToDebug()) {
      // when
      MutationOutcome outcome = handler.apply(USER, upsertOf(payload, 1));

      // then: all the client is told is that it is malformed — ConflictResponse has no errors array
      assertThat(outcome.reason()).isEqualTo(ConflictReason.MALFORMED);

      // and: so the field paths reach an operator here instead, or a mutation permanently stuck in
      // a client's outbox could not be diagnosed at all
      assertThat(log.lines())
          .anyMatch(
              line ->
                  line.contains("entityId=" + SESSION) && line.contains("performedOn must not"));

      // and: never what the user typed — training data today, health data once symptoms sync
      assertThat(log.lines()).noneMatch(line -> line.contains(PRIVATE_TEXT));

      // and: WARN, and the message rather than a stack, as every caller-caused refusal is logged
      assertThat(refusalIn(log))
          .satisfies(event -> assertThat(event.getLevel()).isEqualTo(Level.WARN))
          .satisfies(event -> assertThat(event.getThrowableProxy()).isNull());
    }
  }

  @Test
  void should_letDuplicateResourceExceptionEscape_when_aCreateRacesAnExistingId() {
    // given: the pre-check saw nothing, but the insert loses a race to a concurrent create —
    // spec §3.3: transient, not MALFORMED, so this is NOT caught here; SyncService's catch-all
    // reports it APPLY_FAILED, and the loser's own next attempt converges on VERSION_MISMATCH
    when(repository.findById(SESSION)).thenReturn(Optional.empty());
    DuplicateResourceException raced =
        new DuplicateResourceException("A session with that id already exists");
    when(service.create(eq(USER), any(), eq(null))).thenThrow(raced);

    // when / then
    assertThatThrownBy(() -> handler.apply(USER, upsert(null))).isSameAs(raced);
  }

  @Test
  void should_letIllegalArgumentExceptionEscape_when_itIsNotThrownByBind() {
    // given: apply()'s catch no longer names IllegalArgumentException at all — bind() narrows its
    // own try to objectMapper.convertValue and rethrows InvalidRequestException instead, so an
    // IllegalArgumentException raised anywhere else beneath apply (a genuine programming fault, not
    // a malformed request) must propagate rather than be misreported MALFORMED
    when(repository.findById(SESSION)).thenReturn(Optional.of(liveRow(USER, 1)));
    IllegalArgumentException fault = new IllegalArgumentException("not a bind failure");
    when(service.replace(eq(USER), eq(SESSION), eq(1), any(), eq(null))).thenThrow(fault);

    // when / then
    assertThatThrownBy(() -> handler.apply(USER, upsert(1))).isSameAs(fault);
  }

  // ===================================================================================
  // pull() / oldestTombstone() — unaffected by this round, still covered
  // ===================================================================================

  @Test
  void should_delegateToTheRepository_when_pullingTheFirstPage() {
    // given: no cursor yet — the client's first ever pull
    WorkoutSession row = new WorkoutSession();
    row.setId(SESSION);
    row.setUserId(USER);
    row.setUpdatedAt(Instant.parse("2026-08-21T09:00:00Z"));
    when(repository.findChangedForUser(eq(USER), eq(Instant.EPOCH), any(), any()))
        .thenReturn(List.of(row));
    WorkoutSessionResponse response = mock(WorkoutSessionResponse.class);
    when(service.get(USER, SESSION)).thenReturn(response);

    // when
    List<SyncRecord> page = handler.pull(USER, null, 50);

    // then
    assertThat(page).singleElement().satisfies(r -> assertThat(r.payload()).isEqualTo(response));
  }

  @Test
  void should_omitThePayload_when_theRowIsTombstoned() {
    // given: a pulled row carrying a deletedAt
    WorkoutSession row = new WorkoutSession();
    row.setId(SESSION);
    row.setUserId(USER);
    row.setUpdatedAt(Instant.parse("2026-08-21T09:00:00Z"));
    row.setDeletedAt(Instant.parse("2026-08-21T09:05:00Z"));
    InstantPosition from = new InstantPosition(Instant.EPOCH, new UUID(0L, 0L));
    when(repository.findChangedForUser(eq(USER), any(), any(), any())).thenReturn(List.of(row));

    // when
    List<SyncRecord> page = handler.pull(USER, from, 50);

    // then: the client needs only the id to drop its local copy, nothing more
    assertThat(page).singleElement().satisfies(r -> assertThat(r.payload()).isNull());
    verify(service, never()).get(any(), any());
  }

  @Test
  void should_returnTheOldestTombstone_when_asked() {
    // given
    Instant oldest = Instant.parse("2026-01-01T00:00:00Z");
    when(repository.findOldestTombstone(USER)).thenReturn(Optional.of(oldest));

    // when
    Optional<Instant> result = handler.oldestTombstone(USER);

    // then
    assertThat(result).contains(oldest);
  }

  @Test
  void should_returnTheLatestChange_when_asked() {
    // given
    Instant newest = Instant.parse("2026-08-24T09:00:00Z");
    when(repository.findLatestChange(USER)).thenReturn(Optional.of(newest));

    // when
    Optional<Instant> result = handler.latestChange(USER);

    // then: the newest updatedAt, which pull() cannot supply — that walk is ascending, so its
    // first row is the oldest one still visible rather than the latest change
    assertThat(result).contains(newest);
  }

  @Test
  void should_returnNothing_when_theUserHasNoRowsAtAll() {
    // given
    when(repository.findLatestChange(USER)).thenReturn(Optional.empty());

    // when / then: null all the way up to latestChangeAt, not an epoch standing in for "never"
    assertThat(handler.latestChange(USER)).isEmpty();
  }

  // ------------------------------------------------------------------------------- fixtures

  private static WorkoutSession liveRow(UUID owner, int version) {
    WorkoutSession row = new WorkoutSession();
    row.setId(SESSION);
    row.setUserId(owner);
    return withVersion(row, version);
  }

  private static WorkoutSession tombstonedRow(UUID owner, int version) {
    WorkoutSession row = new WorkoutSession();
    row.setId(SESSION);
    row.setUserId(owner);
    row.setDeletedAt(Instant.parse("2026-08-20T00:00:00Z"));
    return withVersion(row, version);
  }

  /** {@code version} has no public setter ({@code @Version} is Hibernate-managed); reflection. */
  private static WorkoutSession withVersion(WorkoutSession row, int version) {
    try {
      java.lang.reflect.Field field =
          com.reprise.common.entity.SyncableEntity.class.getDeclaredField("version");
      field.setAccessible(true);
      field.set(row, version);
    } catch (ReflectiveOperationException e) {
      throw new IllegalStateException(e);
    }
    return row;
  }

  private static ILoggingEvent refusalIn(CapturedLog log) {
    return log.events().stream()
        .filter(event -> event.getFormattedMessage().startsWith("Sync mutation refused"))
        .reduce((first, second) -> fail("more than one refusal was logged"))
        .orElseGet(() -> fail("no refusal was logged"));
  }

  private static Mutation upsertOf(JsonNode payload, Integer baseVersion) {
    return new Mutation(
        SyncEntityType.WORKOUT_SESSION,
        SyncOperation.UPSERT,
        SESSION,
        baseVersion,
        CLIENT_UPDATED_AT,
        payload,
        null);
  }

  private static Mutation upsert(Integer baseVersion) {
    ObjectNode payload = MAPPER.createObjectNode();
    payload.put("performedOn", "2026-08-20");
    JsonNode node = payload;
    return new Mutation(
        SyncEntityType.WORKOUT_SESSION,
        SyncOperation.UPSERT,
        SESSION,
        baseVersion,
        CLIENT_UPDATED_AT,
        node,
        null);
  }

  private static Mutation delete(Integer baseVersion) {
    return new Mutation(
        SyncEntityType.WORKOUT_SESSION,
        SyncOperation.DELETE,
        SESSION,
        baseVersion,
        CLIENT_UPDATED_AT,
        null,
        null);
  }
}
