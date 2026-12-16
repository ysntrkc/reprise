package com.reprise.symptom;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Component;

import com.reprise.common.util.CursorCodec.InstantPosition;
import com.reprise.exception.InvalidRequestException;
import com.reprise.exception.VersionConflictException;
import com.reprise.sync.ConflictReason;
import com.reprise.sync.Mutation;
import com.reprise.sync.MutationOutcome;
import com.reprise.sync.SyncEntityType;
import com.reprise.sync.SyncHandler;
import com.reprise.sync.SyncRecord;

import lombok.RequiredArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/** Applies and supplies symptom-entry mutations for the change feed. */
@Component
@RequiredArgsConstructor
class SymptomEntrySyncHandler implements SyncHandler {

  private static final Logger LOG = LoggerFactory.getLogger(SymptomEntrySyncHandler.class);

  private final SymptomEntryRepository repository;
  private final SymptomService service;
  private final ObjectMapper mapper;
  private final SymptomMapper symptomMapper;

  @Override
  public SyncEntityType type() {
    return SyncEntityType.SYMPTOM_ENTRY;
  }

  @Override
  public MutationOutcome apply(UUID userId, Mutation mutation) {
    try {
      return switch (mutation.operation()) {
        case UPSERT -> upsert(userId, mutation);
        case DELETE -> delete(userId, mutation);
      };
    } catch (VersionConflictException e) {
      SymptomEntry row = repository.findByIdAndUserId(mutation.entityId(), userId).orElseThrow();
      return MutationOutcome.conflict(
          ConflictReason.VERSION_MISMATCH,
          row.getVersion(),
          symptomMapper.entry(row),
          row.getClientStampVersion(),
          row.getClientMutationId());
    } catch (SymptomWriteRefusalException e) {
      return MutationOutcome.conflict(e.reason(), e.serverVersion(), null);
    } catch (UnresolvedSymptomReferenceException e) {
      return MutationOutcome.conflict(ConflictReason.UNRESOLVED_REFERENCE, null, null);
    } catch (InvalidRequestException e) {
      LOG.warn(
          "Sync symptom entry mutation refused as malformed: operation={} entityId={} detail={}",
          mutation.operation(),
          mutation.entityId(),
          e.getMessage());
      return MutationOutcome.conflict(ConflictReason.MALFORMED, null, null);
    }
  }

  private MutationOutcome upsert(UUID userId, Mutation mutation) {
    SymptomEntryPayload payload = bind(mutation);
    Optional<Boolean> owner = repository.ownerMatches(userId, mutation.entityId());
    if (mutation.baseVersion() == null) {
      if (owner.isPresent()) {
        return existing(userId, mutation.entityId(), owner.get());
      }
      service.validateEntry(payload);
      service.createEntry(userId, payload, mutation.clientUpdatedAt(), mutation.mutationId());
      return MutationOutcome.applied();
    }
    MutationOutcome refusal = preWrite(userId, mutation.entityId(), owner);
    if (refusal != null) {
      return refusal;
    }
    service.validateEntry(payload);
    service.updateEntry(
        userId,
        mutation.entityId(),
        mutation.baseVersion(),
        payload,
        mutation.clientUpdatedAt(),
        mutation.mutationId());
    return MutationOutcome.applied();
  }

  private MutationOutcome delete(UUID userId, Mutation mutation) {
    MutationOutcome refusal =
        preWrite(userId, mutation.entityId(), repository.ownerMatches(userId, mutation.entityId()));
    if (refusal != null) {
      return refusal;
    }
    if (mutation.baseVersion() == null) {
      // Queued while the create was in flight: the live copy lets that device resend at its
      // version.
      return existing(userId, mutation.entityId(), true);
    }
    service.deleteEntry(
        userId,
        mutation.entityId(),
        mutation.baseVersion(),
        mutation.clientUpdatedAt(),
        mutation.mutationId());
    return MutationOutcome.applied();
  }

  private MutationOutcome existing(UUID userId, UUID id, boolean owned) {
    if (!owned) {
      return MutationOutcome.forbidden();
    }
    SymptomEntry row = repository.findByIdAndUserId(id, userId).orElseThrow();
    if (row.getDeletedAt() != null) {
      return deleted(row);
    }
    return MutationOutcome.conflict(
        ConflictReason.VERSION_MISMATCH,
        row.getVersion(),
        symptomMapper.entry(row),
        row.getClientStampVersion(),
        row.getClientMutationId());
  }

  private MutationOutcome preWrite(UUID userId, UUID id, Optional<Boolean> owner) {
    if (owner.isEmpty()) {
      return MutationOutcome.conflict(ConflictReason.NOT_FOUND, null, null);
    }
    if (!owner.get()) {
      return MutationOutcome.forbidden();
    }
    SymptomEntry row = repository.findByIdAndUserId(id, userId).orElseThrow();
    return row.getDeletedAt() == null ? null : deleted(row);
  }

  private MutationOutcome deleted(SymptomEntry row) {
    return MutationOutcome.conflict(
        ConflictReason.DELETED,
        row.getVersion(),
        symptomMapper.entry(row),
        row.getClientStampVersion(),
        null);
  }

  private SymptomEntryPayload bind(Mutation mutation) {
    if (mutation.payload() == null) {
      throw new InvalidRequestException("UPSERT requires payload");
    }
    try {
      SymptomEntryPayload payload =
          mapper.convertValue(mutation.payload(), SymptomEntryPayload.class);
      return new SymptomEntryPayload(
          mutation.entityId(),
          payload.occurredOn(),
          payload.bodyRegion(),
          payload.severity(),
          payload.description(),
          payload.relatedSessionId(),
          payload.relatedExerciseId(),
          payload.customExerciseName(),
          payload.issueId(),
          mutation.baseVersion(),
          null,
          null,
          null);
    } catch (JacksonException | IllegalArgumentException e) {
      throw new InvalidRequestException("Symptom entry payload does not bind");
    }
  }

  @Override
  public List<SyncRecord> pull(UUID userId, InstantPosition from, int limit) {
    InstantPosition after = InstantPosition.orStart(from);
    List<UUID> ids =
        repository.findChangedIdsForUser(userId, after.updatedAt(), after.id(), Limit.of(limit));
    return SymptomFeedLoader.load(
        type(),
        ids,
        batch -> repository.findAllByUserIdAndIdIn(userId, batch),
        id -> repository.findByIdAndUserId(id, userId),
        SymptomEntry::getId,
        row ->
            new SyncRecord(
                type(),
                row.getId(),
                row.getUpdatedAt(),
                row.getDeletedAt(),
                row.getDeletedAt() == null ? symptomMapper.entry(row) : null));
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
