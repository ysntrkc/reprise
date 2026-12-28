package com.reprise.sync;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.security.crypto.FieldDecryptionException;
import com.reprise.sync.dto.request.MutationRequest;
import com.reprise.sync.dto.request.PushRequest;
import com.reprise.sync.dto.response.ConflictResponse;
import com.reprise.sync.dto.response.PushResponse;
import com.reprise.sync.dto.response.SyncStatusResponse;

import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;

/**
 * Walks a push batch in the order the client sent it — a batch may legitimately contain a create
 * and then an update of one id, and the client is the only party that knows which came first.
 *
 * <p>The push path is deliberately not {@code @Transactional} — the annotation on this class
 * appears on {@link #status} alone. Each mutation commits or conflicts on its own through {@link
 * MutationApplier}, in {@code REQUIRES_NEW}. {@link #outcomeFor} additionally catches any {@code
 * RuntimeException} that call lets through — a handler that threw inside its own transaction and
 * left it rollback-only, so the commit at method-return time fails with a {@code
 * TransactionSystemException} the handler never sees; {@code SyncHandlerFactory#forType}'s {@code
 * IllegalStateException} when no handler is registered for a type; or anything else unexpected.
 * Unexpected runtime failures become {@code APPLY_FAILED}, except a {@code
 * FieldDecryptionException} anywhere in the cause chain, which is rethrown for the dedicated 500
 * response. That catch is what makes the claim true: one stale or broken mutation cannot block the
 * other 499 a client brought back from a week offline; only that one entity is reported as failed,
 * and the client learns exactly which.
 */
@Service
@RequiredArgsConstructor
class SyncService {

  private static final Logger LOG = LoggerFactory.getLogger(SyncService.class);

  /** Requirements §4.4's sync conflict count; tagged by type and reason only, never by id. */
  static final String CONFLICT_METER = "reprise.sync.conflicts";

  private final MutationApplier applier;
  private final SyncHandlerFactory handlers;
  private final Clock clock;
  private final MeterRegistry meters;

  public PushResponse push(UUID userId, PushRequest request) {
    List<UUID> applied = new ArrayList<>();
    List<ConflictResponse> conflicts = new ArrayList<>();

    for (MutationRequest mutation : request.mutations()) {
      MutationOutcome outcome = outcomeFor(userId, mutation);
      if (outcome.wasApplied()) {
        applied.add(mutation.entityId());
      } else {
        countConflict(mutation.entityType(), outcome.reason());
        conflicts.add(
            new ConflictResponse(
                mutation.entityType(),
                mutation.entityId(),
                outcome.reason(),
                outcome.serverVersion(),
                outcome.serverPayload(),
                outcome.stampVersion(),
                outcome.stampMutationId()));
      }
    }
    return new PushResponse(List.copyOf(applied), List.copyOf(conflicts), clock.instant());
  }

  private void countConflict(SyncEntityType type, ConflictReason reason) {
    meters.counter(CONFLICT_METER, "type", type.name(), "reason", reason.name()).increment();
  }

  /**
   * The pushable check runs here rather than inside a handler so that the rule has one
   * implementation. A handler that also refused would be a second copy of it, free to drift.
   *
   * <p>The catch below is the batch's only safety net against a handler-layer fault reaching the
   * client as a 500 for the whole request — though it also carries a deliberate refusal of a place
   * link the caller does not own ({@link com.reprise.place.PlaceLinkException}). It is logged at
   * ERROR with its stack trace first — turning it into a conflict entry must not also make it
   * invisible, or a genuine server fault would look identical to an ordinary version race. The
   * resulting entry is reported as {@link ConflictReason#APPLY_FAILED}, not one of the four
   * disagreement reasons: this catch has no server copy to show, so {@code VERSION_MISMATCH},
   * {@code DELETED} and {@code NOT_FOUND} would each assert something about the row's state this
   * code does not know, and {@code FORBIDDEN} would send the client down an ownership dead end.
   * {@code APPLY_FAILED} carries a null {@code serverVersion} and a null {@code serverPayload} on
   * purpose — spec §3.3: a client that treated this as a disagreement would open a comparison view
   * with nothing on one side, so the honest client action is an unattended retry rather than a
   * choice between two copies.
   */
  private MutationOutcome outcomeFor(UUID userId, MutationRequest mutation) {
    if (!mutation.entityType().pushable()) {
      return MutationOutcome.forbidden();
    }
    try {
      return applier.applyInOwnTransaction(userId, toMutation(mutation));
    } catch (RuntimeException e) {
      if (FieldDecryptionException.inCauseChain(e)) {
        LOG.error(
            "Field decryption failed during push: type={} id={}",
            mutation.entityType(),
            mutation.entityId());
        throw e;
      }
      LOG.error(
          "Sync mutation failed unexpectedly: type={} operation={} entityId={}",
          mutation.entityType(),
          mutation.operation(),
          mutation.entityId(),
          e);
      return MutationOutcome.conflict(ConflictReason.APPLY_FAILED, null, null);
    }
  }

  /**
   * Three facts about the server, each aggregated across every handler rather than known to any one
   * of them.
   *
   * <p>{@code latestChangeAt} is the maximum, which is the safe direction for it: a client must
   * pull again if <em>any</em> type has moved.
   *
   * <p>{@code tombstoneHorizon} is the minimum of each handler's oldest surviving tombstone — the
   * caller's oldest tombstone still present, and nothing beyond that. It is not {@code now − 90
   * days}, and it is not a purge boundary: no job enforces the planned 90-day window yet, so no
   * tombstone has yet been lost and there is nothing here for a client to be past. Nor is the
   * minimum the metric the incremental-versus-full decision needs — that one is a maximum, and
   * {@link SyncStatusResponse} records why, along with the instruction not to make that decision
   * from this field until retention exists to make it necessary.
   *
   * <p>Both are null when no handler has an answer, which the response documents.
   *
   * <p>{@code readOnly} for the reason every read path in this codebase carries it, and for one
   * more here: two status queries per registered handler; seven handlers therefore issue fourteen
   * queries, and without a transaction each one takes its own connection. Inside one they share a
   * single connection. They do not share a snapshot: under PostgreSQL's default READ COMMITTED each
   * query still reads its own, so the two numbers can reflect different instants. The count is two
   * times the number of handlers, so it moved from eight to twelve when symptom issues and entries
   * joined, and to fourteen with body measurements — it is written out rather than left implicit so
   * a new handler is visibly a change here too.
   */
  @Transactional(readOnly = true)
  public SyncStatusResponse status(UUID userId) {
    // One reading of the clock, so serverTime is a single instant rather than one of eight. It is
    // not the instant the queries below observe: they run under READ COMMITTED and each sees the
    // data as of its own execution, which is a bound on staleness and not on consistency.
    Instant now = clock.instant();
    return new SyncStatusResponse(
        now,
        across(handler -> handler.latestChange(userId)).max(Instant::compareTo).orElse(null),
        across(handler -> handler.oldestTombstone(userId)).min(Instant::compareTo).orElse(null));
  }

  /** One field asked of every handler, with the handlers that have no answer dropped. */
  private Stream<Instant> across(Function<SyncHandler, Optional<Instant>> field) {
    return handlers.all().stream().map(field).flatMap(Optional::stream);
  }

  private static Mutation toMutation(MutationRequest request) {
    return new Mutation(
        request.entityType(),
        request.operation(),
        request.entityId(),
        request.baseVersion(),
        request.clientUpdatedAt(),
        request.payload(),
        request.mutationId());
  }
}
