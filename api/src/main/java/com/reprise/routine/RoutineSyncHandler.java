package com.reprise.routine;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.reprise.common.util.CursorCodec.InstantPosition;
import com.reprise.exception.BusinessRuleException;
import com.reprise.exception.FieldViolationException;
import com.reprise.exception.InvalidRequestException;
import com.reprise.exception.PerSetTargetsUnsupportedException;
import com.reprise.exception.VersionConflictException;
import com.reprise.routine.dto.request.CreateRoutineRequest;
import com.reprise.routine.dto.request.ReplaceRoutineRequest;
import com.reprise.sync.ConflictReason;
import com.reprise.sync.Mutation;
import com.reprise.sync.MutationOutcome;
import com.reprise.sync.SyncEntityType;
import com.reprise.sync.SyncHandler;
import com.reprise.sync.SyncRecord;

import lombok.RequiredArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * The routine aggregate's side of the change feed — the direct analogue of {@code
 * SessionSyncHandler}, whose own javadoc carries the reasoning shared rather than repeated here.
 *
 * <p>Lives in {@code com.reprise.routine} because {@code RoutineService}'s write methods are the
 * ones it calls, and the alternative — a writer in {@code com.reprise.sync} — would need those
 * methods public. It reuses {@code replace}/{@code create}/{@code delete} rather than reaching for
 * the repository, so a pushed mutation is validated by exactly the rules {@code PUT
 * /routines/&#123;id&#125;} applies: one set of rules, no second copy to drift.
 *
 * <p><b>The row is resolved with {@code findById} before any writer is called</b> — not by letting
 * {@code ResourceNotFoundException} escape a writer and catching it, for the identical reason
 * {@code SessionSyncHandler}'s own javadoc records: a caught-and-recovered exception still marks
 * {@code MutationApplier}'s {@code REQUIRES_NEW} transaction rollback-only unless the throwing
 * method's own {@code @Transactional(noRollbackFor)} names it, so the commit at method-return
 * throws regardless of what this class returns. Resolving existence, ownership and tombstone state
 * from one unscoped {@code findById} before calling a writer removes {@code
 * ResourceNotFoundException} from that writer call's possible exceptions entirely — the same list
 * {@code create}/{@code replace} still carry for {@code VersionConflictException} and {@code
 * FieldViolationException}, each thrown before any write of its own and each still needing this
 * class's own {@code catch} below to become {@code MALFORMED} rather than the {@code APPLY_FAILED}
 * an uncaught propagation would report.
 *
 * <p><b>{@code DuplicateResourceException} and {@link com.reprise.place.PlaceLinkException} are the
 * two exceptions deliberately left off both lists.</b> The first is thrown from {@code
 * saveAndFlush}, after Postgres has already aborted the transaction — {@code noRollbackFor} cannot
 * make that recoverable, and {@link #create}'s own javadoc records why letting it reach {@code
 * SyncService}'s catch-all as {@code APPLY_FAILED} is the *correct* answer for a create racing
 * another push for the same id, not a fallback. {@code PlaceLinkException} is left off by design so
 * it reaches {@code SyncService}'s {@code APPLY_FAILED} catch-all and keeps the aggregate queued
 * for retry — see {@link com.reprise.place.PlaceLinkResolver}.
 */
@Component
@RequiredArgsConstructor
class RoutineSyncHandler implements SyncHandler {

  private static final Logger LOG = LoggerFactory.getLogger(RoutineSyncHandler.class);

  private final RoutineService routines;
  private final RoutineRepository repository;
  private final ObjectMapper objectMapper;
  private final Validator validator;

  @Override
  public SyncEntityType type() {
    return SyncEntityType.ROUTINE;
  }

  @Override
  public MutationOutcome apply(UUID userId, Mutation mutation) {
    try {
      return switch (mutation.operation()) {
        case UPSERT -> upsert(userId, mutation);
        case DELETE -> delete(userId, mutation);
      };
    } catch (VersionConflictException e) {
      return conflictAfterRefusal(userId, mutation.entityId(), ConflictReason.VERSION_MISMATCH);
    } catch (InvalidRequestException
        | BusinessRuleException
        | PerSetTargetsUnsupportedException e) {
      // Permanent, never transient — spec §3.3: MALFORMED, or a client retries forever something
      // no retry can ever fix. Deliberately NOT catching IllegalArgumentException or
      // DuplicateResourceException here: the first is scoped to bind()'s own call site so a
      // genuine programming fault elsewhere is not misreported as the client's error, and the
      // second is left to escape to SyncService's catch-all on purpose — see create()'s javadoc.
      //
      // Logged first, because MALFORMED is the one refusal that reaches the client carrying
      // nothing it can act on: ConflictResponse has no errors array. FieldViolationException.of
      // records what this line carries and what it deliberately leaves out.
      LOG.warn(
          "Sync mutation refused as malformed: type={} operation={} entityId={} detail={}",
          mutation.entityType(),
          mutation.operation(),
          mutation.entityId(),
          e.getMessage());
      return MutationOutcome.conflict(ConflictReason.MALFORMED, null, null);
    }
  }

  private MutationOutcome upsert(UUID userId, Mutation mutation) {
    requirePayload(mutation);
    Optional<Routine> existing = repository.findById(mutation.entityId());
    if (mutation.baseVersion() == null) {
      return existing
          .map(row -> refusalForExistingRow(userId, row))
          .orElseGet(() -> create(userId, mutation));
    }
    MutationOutcome refusal = refusalForOwnedWrite(userId, existing);
    if (refusal != null) {
      return refusal;
    }
    ReplaceRoutineRequest bound =
        bind(mutation, ReplaceRoutineRequest.class, RoutineSyncHandler::applyEnvelope);
    routines.replace(userId, mutation.entityId(), mutation.baseVersion(), bound);
    return MutationOutcome.applied();
  }

  /**
   * A create racing an existing id falls through to {@code DuplicateResourceException},
   * deliberately uncaught here — see {@code SessionSyncHandler#create}'s own javadoc, word for
   * word: the same bytes would have succeeded a moment earlier, and the retry converges
   * deterministically once the client's own next attempt finds the row and answers {@code
   * VERSION_MISMATCH} with the server copy.
   */
  private MutationOutcome create(UUID userId, Mutation mutation) {
    CreateRoutineRequest bound =
        bind(mutation, CreateRoutineRequest.class, RoutineSyncHandler::applyEnvelope);
    routines.create(userId, bound);
    return MutationOutcome.applied();
  }

  private MutationOutcome delete(UUID userId, Mutation mutation) {
    Optional<Routine> existing = repository.findById(mutation.entityId());
    MutationOutcome refusal = refusalForOwnedWrite(userId, existing);
    if (refusal != null) {
      return refusal;
    }
    if (mutation.baseVersion() == null) {
      // A delete queued while this row's create was in flight. The mismatch hands back the live
      // copy, and the device that sent the create recognises it and resends at its version.
      return refusalForExistingRow(userId, existing.get());
    }
    routines.delete(userId, mutation.entityId(), mutation.baseVersion());
    return MutationOutcome.applied();
  }

  /**
   * {@code baseVersion: null} asserts the row is new (spec §3.2). An existing row refuses that
   * assertion three different ways: another user's ({@code FORBIDDEN}), the caller's own but
   * tombstoned ({@code DELETED}, spec §3.4 — not a silent resurrection), or the caller's own and
   * live ({@code VERSION_MISMATCH} — the ordinary "this id is already taken" case).
   */
  private MutationOutcome refusalForExistingRow(UUID userId, Routine row) {
    return conflictForForeignOrDeleted(userId, row)
        .orElseGet(() -> liveConflict(ConflictReason.VERSION_MISMATCH, row));
  }

  private MutationOutcome conflictAfterRefusal(UUID userId, UUID id, ConflictReason reason) {
    Optional<Routine> existing = repository.findById(id);
    MutationOutcome refusal = refusalForOwnedWrite(userId, existing);
    return refusal != null ? refusal : liveConflict(reason, existing.orElseThrow());
  }

  /**
   * The pre-write refusal shared by {@code UPSERT} against a named version and {@code DELETE}:
   * {@code NOT_FOUND} if the row never existed, {@code FORBIDDEN} or {@code DELETED} if it exists
   * but is not the caller's own to write, or {@code null} — the row is confirmed live and owned, so
   * the caller may proceed and let the writer's own version check decide.
   */
  private MutationOutcome refusalForOwnedWrite(UUID userId, Optional<Routine> existing) {
    // Not Optional.map: conflictForForeignOrDeleted's "proceed" answer is a null MutationOutcome,
    // and Optional.map treats a null-returning mapper as "absent" — collapsing every live, owned
    // row into this branch's own NOT_FOUND. Measured.
    if (existing.isEmpty()) {
      return MutationOutcome.conflict(ConflictReason.NOT_FOUND, null, null);
    }
    return conflictForForeignOrDeleted(userId, existing.get()).orElse(null);
  }

  private Optional<MutationOutcome> conflictForForeignOrDeleted(UUID userId, Routine row) {
    if (!row.getOwnerId().equals(userId)) {
      return Optional.of(MutationOutcome.forbidden());
    }
    if (row.getDeletedAt() != null) {
      return Optional.of(
          MutationOutcome.conflict(
              ConflictReason.DELETED,
              row.getVersion(),
              routines.assembleIncludingTombstoned(row),
              row.getClientStampVersion()));
    }
    return Optional.empty();
  }

  private MutationOutcome liveConflict(ConflictReason reason, Routine row) {
    return MutationOutcome.conflict(
        reason, row.getVersion(), routines.assembleLive(row), row.getClientStampVersion());
  }

  private void requirePayload(Mutation mutation) {
    if (mutation.payload() == null) {
      throw new InvalidRequestException(
          "UPSERT mutation for " + mutation.entityId() + " carries no payload");
    }
  }

  /**
   * Convert, substitute the envelope, then validate. {@link FieldViolationException#of} carries why
   * the third step belongs here, and why it runs after the envelope rather than before it; {@link
   * #apply}'s own {@code catch} carries why this one stays scoped to {@code convertValue}.
   *
   * <p>Both types: Jackson 2 wrapped a mismatch as {@code IllegalArgumentException}, which {@code
   * convertValue} still declares; Jackson 3 lets the databind failure out unwrapped, and naming
   * only the old one turns a malformed payload into a 500.
   */
  private <T> T bind(Mutation mutation, Class<T> type, BiFunction<T, Mutation, T> envelope) {
    T converted;
    try {
      converted = objectMapper.convertValue(mutation.payload(), type);
    } catch (JacksonException | IllegalArgumentException e) {
      throw new InvalidRequestException(
          "Mutation payload for "
              + mutation.entityId()
              + " does not bind to "
              + type.getSimpleName());
    }
    T bound = envelope.apply(converted, mutation);
    Set<ConstraintViolation<T>> violations = validator.validate(bound);
    if (!violations.isEmpty()) {
      throw FieldViolationException.of(violations);
    }
    return bound;
  }

  /**
   * The envelope's {@code entityId} and {@code clientUpdatedAt} are authoritative over anything the
   * payload itself carries — see {@code SessionSyncHandler}'s own javadoc for why: a create that
   * trusted the payload's own (usually absent) {@code id} would store the row under a fresh UUID
   * while reporting the client's id applied, breaking Key Decision 1 on the very first sync.
   */
  private static CreateRoutineRequest applyEnvelope(
      CreateRoutineRequest request, Mutation mutation) {
    return new CreateRoutineRequest(
        mutation.entityId(),
        request.name(),
        request.description(),
        request.placeId(),
        mutation.clientUpdatedAt(),
        request.exercises());
  }

  /**
   * Unlike {@link CreateRoutineRequest}, {@link ReplaceRoutineRequest} carries no {@code id} —
   * {@code RoutineService.replace} takes the routine id as its own parameter, already {@code
   * mutation.entityId()} at the call site above — so only {@code clientUpdatedAt} needs
   * substituting here.
   */
  private static ReplaceRoutineRequest applyEnvelope(
      ReplaceRoutineRequest request, Mutation mutation) {
    return new ReplaceRoutineRequest(
        request.name(),
        request.description(),
        request.placeId(),
        request.archived(),
        mutation.clientUpdatedAt(),
        request.exercises(),
        request.perSetTargets());
  }

  /** The keyset walk and the payload resolve both live in {@link RoutineFeedReader}. */
  @Override
  public List<SyncRecord> pull(UUID userId, InstantPosition from, int limit) {
    return RoutineFeedReader.pull(repository, routines, userId, from, limit);
  }

  @Override
  public Optional<Instant> oldestTombstone(UUID userId) {
    return repository.findOldestTombstone(userId);
  }

  @Override
  public Optional<Instant> latestChange(UUID userId) {
    return repository.findLatestChange(userId);
  }
}
