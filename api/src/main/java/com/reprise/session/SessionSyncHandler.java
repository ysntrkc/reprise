package com.reprise.session;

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
import com.reprise.exception.VersionConflictException;
import com.reprise.session.dto.request.CreateSessionRequest;
import com.reprise.session.dto.request.ReplaceSessionRequest;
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
 * The session aggregate's side of the change feed.
 *
 * <p>Lives in {@code com.reprise.session} because {@code WorkoutSessionService}'s write methods are
 * the ones it calls, and the alternative — a writer in {@code com.reprise.sync} — would need those
 * methods public. It reuses {@code replace}/{@code create}/{@code delete} rather than reaching for
 * the repository, so a pushed mutation is validated by exactly the rules {@code PUT
 * /workout-sessions/&#123;id&#125;} applies: one set of rules, no second copy to drift.
 *
 * <p><b>The row is resolved with {@code findById} before any writer is called</b> — not by letting
 * {@code ResourceNotFoundException} escape a writer and catching it. That exception participates in
 * {@code MutationApplier}'s {@code REQUIRES_NEW} transaction the same way any exception thrown
 * inside {@code WorkoutSessionService.create}/{@code .replace} does: a caught-and-recovered one
 * still marks that transaction rollback-only unless the throwing method's own
 * {@code @Transactional(noRollbackFor)} names it, so the commit at method-return throws regardless
 * of what this class returns. Resolving existence, ownership and tombstone state from one unscoped
 * {@code findById} before calling a writer removes {@code ResourceNotFoundException} from that
 * writer call's possible exceptions entirely, rather than adding it to the list — the same list
 * {@code create}/{@code replace} still carry for {@code VersionConflictException}, every other
 * {@code BusinessRuleException} and {@code FieldViolationException}, each thrown before any write
 * of its own and each still needing this class's own {@code catch} below to become {@code
 * MALFORMED} rather than the {@code APPLY_FAILED} an uncaught propagation would report. {@code
 * ReopenWindowClosedException} is caught ahead of its parent so the window refusal reaches the user
 * as a choice.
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
class SessionSyncHandler implements SyncHandler {

  private static final Logger LOG = LoggerFactory.getLogger(SessionSyncHandler.class);

  private final WorkoutSessionService sessions;
  private final WorkoutSessionRepository repository;
  private final ObjectMapper objectMapper;
  private final Validator validator;

  @Override
  public SyncEntityType type() {
    return SyncEntityType.WORKOUT_SESSION;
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
    } catch (ReopenWindowClosedException e) {
      return conflictAfterRefusal(userId, mutation.entityId(), ConflictReason.REOPEN_WINDOW_CLOSED);
    } catch (InvalidRequestException | BusinessRuleException e) {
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
    Optional<WorkoutSession> existing = repository.findById(mutation.entityId());
    if (mutation.baseVersion() == null) {
      return existing
          .map(row -> refusalForExistingRow(userId, row))
          .orElseGet(() -> create(userId, mutation));
    }
    MutationOutcome refusal = refusalForOwnedWrite(userId, existing);
    if (refusal != null) {
      return refusal;
    }
    ReplaceSessionRequest bound =
        bind(mutation, ReplaceSessionRequest.class, SessionSyncEnvelope::applyEnvelope);
    sessions.replace(
        userId, mutation.entityId(), mutation.baseVersion(), bound, mutation.mutationId());
    return MutationOutcome.applied();
  }

  /**
   * A create racing an existing id falls through to {@code DuplicateResourceException},
   * deliberately uncaught here — spec §3.3: {@link #upsert}'s lookup already ruled out an existing
   * row a moment before this insert, so a collision now can only be a concurrent push landing in
   * that gap. The same bytes would have succeeded a moment earlier; the retry converges
   * deterministically, because the row exists permanently once the losing insert lands, and the
   * client's own next attempt now finds it and answers {@code VERSION_MISMATCH} with the server
   * copy. Classifying it {@code MALFORMED} would tell an offline client to discard a create that
   * exists nowhere but its own IndexedDB. {@code SyncService}'s catch-all reports it {@code
   * APPLY_FAILED}.
   */
  private MutationOutcome create(UUID userId, Mutation mutation) {
    CreateSessionRequest bound =
        bind(mutation, CreateSessionRequest.class, SessionSyncEnvelope::applyEnvelope);
    sessions.create(userId, bound, mutation.mutationId());
    return MutationOutcome.applied();
  }

  private MutationOutcome delete(UUID userId, Mutation mutation) {
    Optional<WorkoutSession> existing = repository.findById(mutation.entityId());
    MutationOutcome refusal = refusalForOwnedWrite(userId, existing);
    if (refusal != null) {
      return refusal;
    }
    if (mutation.baseVersion() == null) {
      // A delete queued while this row's create was in flight. The mismatch hands back the live
      // copy, and the device that sent the create recognises it and resends at its version.
      return refusalForExistingRow(userId, existing.get());
    }
    sessions.delete(userId, mutation.entityId(), mutation.baseVersion());
    return MutationOutcome.applied();
  }

  /**
   * {@code baseVersion: null} asserts the row is new (spec §3.2). An existing row refuses that
   * assertion three different ways: another user's ({@code FORBIDDEN}), the caller's own but
   * tombstoned ({@code DELETED}, spec §3.4 — not a silent resurrection), or the caller's own and
   * live ({@code VERSION_MISMATCH} — the ordinary "this id is already taken" case).
   */
  private MutationOutcome refusalForExistingRow(UUID userId, WorkoutSession row) {
    return conflictForForeignOrDeleted(userId, row)
        .orElseGet(() -> liveConflict(ConflictReason.VERSION_MISMATCH, row));
  }

  private MutationOutcome conflictAfterRefusal(UUID userId, UUID id, ConflictReason reason) {
    Optional<WorkoutSession> existing = repository.findById(id);
    MutationOutcome refusal = refusalForOwnedWrite(userId, existing);
    return refusal != null ? refusal : liveConflict(reason, existing.orElseThrow());
  }

  /**
   * The pre-write refusal shared by {@code UPSERT} against a named version and {@code DELETE}:
   * {@code NOT_FOUND} if the row never existed, {@code FORBIDDEN} or {@code DELETED} if it exists
   * but is not the caller's own to write, or {@code null} — the row is confirmed live and owned, so
   * the caller may proceed and let the writer's own version check decide.
   */
  private MutationOutcome refusalForOwnedWrite(UUID userId, Optional<WorkoutSession> existing) {
    // Not Optional.map: conflictForForeignOrDeleted's "proceed" answer is a null MutationOutcome,
    // and Optional.map treats a null-returning mapper as "absent" — collapsing every live, owned
    // row into this branch's own NOT_FOUND. Measured.
    if (existing.isEmpty()) {
      return MutationOutcome.conflict(ConflictReason.NOT_FOUND, null, null);
    }
    return conflictForForeignOrDeleted(userId, existing.get()).orElse(null);
  }

  private Optional<MutationOutcome> conflictForForeignOrDeleted(UUID userId, WorkoutSession row) {
    if (!row.getUserId().equals(userId)) {
      return Optional.of(MutationOutcome.forbidden());
    }
    if (row.getDeletedAt() != null) {
      return Optional.of(
          MutationOutcome.conflict(
              ConflictReason.DELETED,
              row.getVersion(),
              sessions.assembleIncludingTombstoned(row),
              row.getClientStampVersion(),
              null));
    }
    return Optional.empty();
  }

  private MutationOutcome liveConflict(ConflictReason reason, WorkoutSession row) {
    return MutationOutcome.conflict(
        reason,
        row.getVersion(),
        sessions.assembleLive(row),
        row.getClientStampVersion(),
        row.getClientMutationId());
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

  /** The keyset walk and the payload resolve both live in {@link SessionFeedReader}. */
  @Override
  public List<SyncRecord> pull(UUID userId, InstantPosition from, int limit) {
    return SessionFeedReader.pull(repository, sessions, userId, from, limit);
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
