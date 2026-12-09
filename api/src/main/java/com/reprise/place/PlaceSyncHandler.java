package com.reprise.place;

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
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Component;

import com.reprise.common.util.CursorCodec.InstantPosition;
import com.reprise.exception.BusinessRuleException;
import com.reprise.exception.FieldViolationException;
import com.reprise.exception.InvalidRequestException;
import com.reprise.exception.VersionConflictException;
import com.reprise.place.dto.request.CreatePlaceRequest;
import com.reprise.place.dto.request.UpdatePlaceRequest;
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
 * Places' side of the change feed — the direct analogue of {@code RoutineSyncHandler}, whose own
 * javadoc carries the reasoning shared rather than repeated here. Unlike {@code
 * ExerciseSyncHandler} this one owns a write path, because a place is named offline: {@code
 * places.client_updated_at} exists for exactly that reason.
 *
 * <p>It reuses {@link PlaceService#create(UUID, CreatePlaceRequest, Instant, boolean)} and {@link
 * PlaceService#update(UUID, UUID, int, UpdatePlaceRequest, Instant)} rather than reaching for the
 * repository, so a pushed mutation is validated by exactly the rules {@code POST}/{@code PATCH
 * /api/v1/places} apply: one set of rules, no second copy to drift. Binding happens here, not in
 * {@code PlaceService}, for the same reason {@code RoutineSyncHandler} binds rather than the
 * service it calls: only this class knows the mutation envelope, and only it must answer a conflict
 * rather than let an exception escape.
 *
 * <p><b>The row is resolved with {@code findById} before either service method is called</b> — not
 * by letting {@code ResourceNotFoundException} escape {@code PlaceService#update} and catching it —
 * for the reason {@code RoutineSyncHandler}'s own javadoc records: a caught-and-recovered exception
 * still marks {@code MutationApplier}'s {@code REQUIRES_NEW} transaction rollback-only, so the
 * commit at method-return throws regardless of what this class returns. Resolving ownership and
 * existence from one unscoped {@code findById} first removes {@code ResourceNotFoundException} from
 * {@code update}'s possible outcomes on this path entirely — {@code require}'s own {@code
 * !place.isDeleted()} filter still runs inside it, but never fires here, because nothing sets
 * {@code places.deleted_at} today (see the file's own out-of-scope note below) and this handler's
 * own refusal never lets a foreign row reach the service call either. It is defence in depth, not a
 * second copy of the rule.
 *
 * <p><b>Unlike {@code RoutineSyncHandler}, {@code apply} does not switch on {@code
 * mutation.operation()}</b>: unlike routines and sessions, no path in the application soft-deletes
 * a place — removal is archiving, a flag on this same row ({@code is_archived}) — so every mutation
 * this handler sees is written the same way, whether the client's own outbox labelled it a create
 * or a rename.
 *
 * <p><b>There is no {@code DELETED} branch</b>, unlike {@code RoutineSyncHandler}'s: nothing sets
 * {@code places.deleted_at} today, so the refusal methods below only ever answer {@code FORBIDDEN},
 * {@code NOT_FOUND} or {@code VERSION_MISMATCH} for an existing row. Latent rather than reachable —
 * but {@link #toRecord} and {@link PlaceRepository#findOldestTombstone} both already treat a
 * tombstone as real, so this handler's write side would need a fourth branch the day something
 * first sets that column. Documented in Task 6 as deliberately out of scope for this task, and left
 * that way here too.
 */
@Component
@RequiredArgsConstructor
class PlaceSyncHandler implements SyncHandler {

  private static final Logger LOG = LoggerFactory.getLogger(PlaceSyncHandler.class);

  private final PlaceRepository repository;
  private final PlaceService service;
  private final PlaceMapper mapper;
  private final ObjectMapper objectMapper;
  private final Validator validator;

  @Override
  public SyncEntityType type() {
    return SyncEntityType.PLACE;
  }

  @Override
  public MutationOutcome apply(UUID userId, Mutation mutation) {
    try {
      return upsert(userId, mutation);
    } catch (VersionConflictException e) {
      return refusalForExistingRow(userId, repository.findById(mutation.entityId()).orElseThrow());
    } catch (InvalidRequestException | BusinessRuleException e) {
      // Permanent, never transient — spec §3.3: MALFORMED, or a client retries forever something
      // no retry can ever fix. Deliberately NOT catching IllegalArgumentException here: it is
      // scoped to bind()'s own call site, so a genuine programming fault elsewhere is not
      // misreported as the client's error.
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
    Optional<Place> existing = repository.findById(mutation.entityId());
    if (mutation.baseVersion() == null) {
      return existing
          .map(row -> refusalForExistingRow(userId, row))
          .orElseGet(() -> create(userId, mutation));
    }
    MutationOutcome refusal = refusalForOwnedWrite(userId, existing);
    if (refusal != null) {
      return refusal;
    }
    Place row = existing.orElseThrow(); // version before bind: stale wins over MALFORMED
    if (!row.getVersion().equals(mutation.baseVersion())) {
      return versionConflict(row);
    }
    UpdatePlaceRequest bound = bind(mutation, UpdatePlaceRequest.class);
    service.update(
        userId, mutation.entityId(), mutation.baseVersion(), bound, mutation.clientUpdatedAt());
    return MutationOutcome.applied();
  }

  /**
   * A create racing an existing id fails as a plain {@code DataIntegrityViolationException} at
   * commit, after this method has returned (unlike {@code RoutineService#create}, which flushes and
   * translates it), surfacing at {@code MutationApplier}'s proxy; a retry gets VERSION_MISMATCH.
   */
  private MutationOutcome create(UUID userId, Mutation mutation) {
    CreatePlaceRequest bound =
        bind(mutation, CreatePlaceRequest.class, PlaceSyncHandler::applyEnvelope);
    service.create(userId, bound, mutation.clientUpdatedAt(), archivedOf(mutation));
    return MutationOutcome.applied();
  }

  /**
   * {@link CreatePlaceRequest} deliberately has no {@code archived} component — {@link
   * PlaceService#create(UUID, CreatePlaceRequest, Instant, boolean)}'s own javadoc explains why a
   * REST caller cannot pre-archive a place, and why an offline client can. That is the one field
   * this handler still reads directly off the payload rather than through a bound record — a
   * narrow, named exception to the rule the rest of this file follows.
   *
   * <p>Absent means {@code false}, with no tri-state to lose the way {@link UpdatePlaceRequest}'s
   * boxed {@code Boolean} matters for an existing row: there is no current value to preserve on an
   * insert, so "not mentioned" and "explicitly false" are the same instruction — start active,
   * exactly as {@link PlaceController}'s own {@code POST} always does.
   */
  private static boolean archivedOf(Mutation mutation) {
    return mutation.payload().path("archived").asBoolean(false);
  }

  /**
   * {@code baseVersion: null} asserts the row is new. An existing row refuses that assertion two
   * ways: another user's ({@code FORBIDDEN}, checked first so the response cannot be used to probe
   * whether an id exists) or the caller's own ({@code VERSION_MISMATCH}, carrying the live copy —
   * the ordinary "this id is already taken" case).
   */
  private MutationOutcome refusalForExistingRow(UUID userId, Place row) {
    if (!row.getOwnerId().equals(userId)) {
      return MutationOutcome.forbidden();
    }
    return versionConflict(row);
  }

  private MutationOutcome versionConflict(Place row) {
    return MutationOutcome.conflict(
        ConflictReason.VERSION_MISMATCH,
        row.getVersion(),
        mapper.toResponse(row),
        row.getClientStampVersion());
  }

  /**
   * The pre-write refusal shared by every mutation naming an explicit {@code baseVersion}: {@code
   * NOT_FOUND} if the row never existed, {@code FORBIDDEN} if it exists but belongs to someone
   * else, or {@code null} — the row is confirmed owned, so the caller may proceed and let {@link
   * PlaceService#update}'s own version check decide.
   */
  private MutationOutcome refusalForOwnedWrite(UUID userId, Optional<Place> existing) {
    if (existing.isEmpty()) {
      return MutationOutcome.conflict(ConflictReason.NOT_FOUND, null, null);
    }
    if (!existing.get().getOwnerId().equals(userId)) {
      return MutationOutcome.forbidden();
    }
    return null;
  }

  private void requirePayload(Mutation mutation) {
    if (mutation.payload() == null) {
      throw new InvalidRequestException(
          "UPSERT mutation for " + mutation.entityId() + " carries no payload");
    }
  }

  /**
   * {@code UpdatePlaceRequest} needs no envelope substitution — unlike {@code CreatePlaceRequest},
   * it carries no {@code id} for the envelope's {@code entityId} to outrank, and no {@code
   * clientUpdatedAt} component at all (that value reaches {@code PlaceService#update} as its own
   * parameter — see that method's javadoc). So this overload passes an identity function to the
   * three-argument one below rather than repeating its body.
   */
  private <T> T bind(Mutation mutation, Class<T> type) {
    return bind(mutation, type, (converted, mut) -> converted);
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
   * The envelope's {@code entityId} is authoritative over anything the payload itself carries — see
   * {@code RoutineSyncHandler}'s own javadoc for why: a create that trusted the payload's own
   * (usually absent, or attacker-controlled) {@code id} would store the row under a fresh UUID
   * while reporting the client's id applied, breaking Key Decision 1 on the very first sync.
   */
  private static CreatePlaceRequest applyEnvelope(CreatePlaceRequest request, Mutation mutation) {
    return new CreatePlaceRequest(
        mutation.entityId(),
        request.name(),
        request.mode(),
        request.equipment(),
        request.nativeEquipmentVersion(),
        request.removeNativeEquipment());
  }

  @Override
  public List<SyncRecord> pull(UUID userId, InstantPosition from, int limit) {
    InstantPosition after = InstantPosition.orStart(from);
    return repository
        .findChangedForOwner(userId, after.updatedAt(), after.id(), Limit.of(limit))
        .stream()
        .map(this::toRecord)
        .toList();
  }

  private SyncRecord toRecord(Place row) {
    return new SyncRecord(
        SyncEntityType.PLACE,
        row.getId(),
        row.getUpdatedAt(),
        row.getDeletedAt(),
        row.getDeletedAt() == null ? mapper.toResponse(row) : null);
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
