package com.reprise.measurement;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Component;

import com.reprise.common.util.CursorCodec.InstantPosition;
import com.reprise.exception.FieldViolationException;
import com.reprise.exception.InvalidRequestException;
import com.reprise.measurement.dto.request.SaveBodyMeasurementRequest;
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
 * Body measurements' side of the change feed. It reuses {@link BodyMeasurementService}'s writers,
 * so a pushed measurement meets exactly the rules {@code POST}/{@code PUT /body-measurements}
 * apply, the future-date rule included.
 *
 * <p><b>Every refusal is decided before a writer is called</b>, from one unscoped {@code findById}
 * — missing, foreign, tombstoned, stale — as {@code PlaceSyncHandler} does and for its reason: an
 * exception a writer throws marks {@code MutationApplier}'s {@code REQUIRES_NEW} transaction
 * rollback-only, so catching it here could not turn it into an answer.
 *
 * <p><b>BR-04 (one live measurement per date) is checked here too</b>, before writing, and answered
 * with {@link ConflictReason#DATE_TAKEN} carrying the other row. A concurrent write that takes the
 * date between this check and the insert loses on {@code idx_measurements_user_date}; Postgres has
 * then aborted the transaction, so the other row cannot be read to build that answer. The writer's
 * {@code DuplicateResourceException} is therefore left to reach {@code SyncService}'s catch-all as
 * {@code APPLY_FAILED}, a retry, and the retry meets this check and answers {@code DATE_TAKEN} with
 * the other row — the same convergence a create racing its own id relies on.
 */
@Component
@RequiredArgsConstructor
class BodyMeasurementSyncHandler implements SyncHandler {

  private static final Logger LOG = LoggerFactory.getLogger(BodyMeasurementSyncHandler.class);

  private final BodyMeasurementRepository repository;
  private final BodyMeasurementService service;
  private final BodyMeasurementMapper mapper;
  private final ObjectMapper objectMapper;
  private final Validator validator;

  @Override
  public SyncEntityType type() {
    return SyncEntityType.BODY_MEASUREMENT;
  }

  @Override
  public MutationOutcome apply(UUID userId, Mutation mutation) {
    try {
      Optional<BodyMeasurement> existing = repository.findById(mutation.entityId());
      return switch (mutation.operation()) {
        case UPSERT -> upsert(userId, mutation, existing);
        case DELETE -> delete(userId, mutation, existing);
      };
    } catch (InvalidRequestException e) {
      // Permanent: the same payload fails the same way on every retry.
      LOG.warn(
          "Sync body measurement mutation refused as malformed: operation={} entityId={} detail={}",
          mutation.operation(),
          mutation.entityId(),
          e.getMessage());
      return MutationOutcome.conflict(ConflictReason.MALFORMED, null, null);
    }
  }

  private MutationOutcome upsert(
      UUID userId, Mutation mutation, Optional<BodyMeasurement> existing) {
    if (mutation.payload() == null) {
      throw new InvalidRequestException("UPSERT requires payload");
    }
    boolean create = mutation.baseVersion() == null && existing.isEmpty();
    MutationOutcome refusal = create ? null : refusal(userId, existing, mutation.baseVersion());
    if (refusal != null) {
      return refusal; // version before bind: stale wins over MALFORMED
    }
    SaveBodyMeasurementRequest bound = bind(mutation);
    Optional<MutationOutcome> taken = dateTaken(userId, mutation.entityId(), bound.measuredOn());
    if (taken.isPresent()) {
      return taken.get();
    }
    Instant stamp = mutation.clientUpdatedAt();
    if (create) {
      service.create(userId, bound, stamp, mutation.mutationId());
    } else {
      service.update(
          userId, mutation.entityId(), mutation.baseVersion(), bound, stamp, mutation.mutationId());
    }
    return MutationOutcome.applied();
  }

  private MutationOutcome delete(
      UUID userId, Mutation mutation, Optional<BodyMeasurement> existing) {
    MutationOutcome refusal = refusal(userId, existing, mutation.baseVersion());
    if (refusal != null) {
      return refusal;
    }
    service.delete(
        userId,
        mutation.entityId(),
        mutation.baseVersion(),
        mutation.clientUpdatedAt(),
        mutation.mutationId());
    return MutationOutcome.applied();
  }

  /**
   * {@code NOT_FOUND} for a row that never existed; {@code FORBIDDEN} for another user's, checked
   * before anything that would reveal its state; {@code DELETED} for a tombstone, never silently
   * resurrected; {@code VERSION_MISMATCH} with the live copy when {@code baseVersion} is stale or
   * null — a null one claims the row is new, or is a delete queued while its create was in flight.
   * {@code null} means the row is the caller's, live, and at the expected version.
   */
  private MutationOutcome refusal(
      UUID userId, Optional<BodyMeasurement> existing, Integer baseVersion) {
    if (existing.isEmpty()) {
      return MutationOutcome.conflict(ConflictReason.NOT_FOUND, null, null);
    }
    BodyMeasurement row = existing.get();
    if (!row.getUserId().equals(userId)) {
      return MutationOutcome.forbidden();
    }
    if (row.isDeleted()) {
      return conflict(ConflictReason.DELETED, row);
    }
    return row.getVersion().equals(baseVersion)
        ? null
        : conflict(ConflictReason.VERSION_MISMATCH, row);
  }

  /** The factory keeps the row's mutation id for a VERSION_MISMATCH only, so DELETED sends none. */
  private MutationOutcome conflict(ConflictReason reason, BodyMeasurement row) {
    return MutationOutcome.conflict(
        reason,
        row.getVersion(),
        mapper.toResponse(row),
        row.getClientStampVersion(),
        row.getClientMutationId());
  }

  private Optional<MutationOutcome> dateTaken(UUID userId, UUID id, LocalDate measuredOn) {
    return repository
        .findLiveOnDate(userId, measuredOn)
        .filter(other -> !other.getId().equals(id))
        .map(
            other ->
                MutationOutcome.conflict(
                    ConflictReason.DATE_TAKEN, other.getVersion(), mapper.toResponse(other)));
  }

  /**
   * Convert, put the envelope's id in place of whatever the payload carries, then validate with the
   * REST create's own group. The envelope's id is authoritative, so a create is stored under the id
   * the client reports applied.
   */
  private SaveBodyMeasurementRequest bind(Mutation mutation) {
    SaveBodyMeasurementRequest converted;
    try {
      converted = objectMapper.convertValue(mutation.payload(), SaveBodyMeasurementRequest.class);
    } catch (JacksonException | IllegalArgumentException e) {
      throw new InvalidRequestException("Body measurement payload does not bind");
    }
    SaveBodyMeasurementRequest bound =
        new SaveBodyMeasurementRequest(
            mutation.entityId(),
            converted.measuredOn(),
            converted.weightKg(),
            converted.bodyFatPercent(),
            converted.waistCm(),
            converted.chestCm(),
            converted.hipCm(),
            converted.armCm(),
            converted.thighCm(),
            converted.neckCm(),
            converted.note());
    Set<ConstraintViolation<SaveBodyMeasurementRequest>> violations =
        validator.validate(bound, SaveBodyMeasurementRequest.Create.class);
    if (!violations.isEmpty()) {
      throw FieldViolationException.of(violations);
    }
    return bound;
  }

  @Override
  public List<SyncRecord> pull(UUID userId, InstantPosition from, int limit) {
    InstantPosition after = InstantPosition.orStart(from);
    return repository
        .findChangedForUser(userId, after.updatedAt(), after.id(), Limit.of(limit))
        .stream()
        .map(
            row ->
                new SyncRecord(
                    type(),
                    row.getId(),
                    row.getUpdatedAt(),
                    row.getDeletedAt(),
                    row.isDeleted() ? null : mapper.toResponse(row)))
        .toList();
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
