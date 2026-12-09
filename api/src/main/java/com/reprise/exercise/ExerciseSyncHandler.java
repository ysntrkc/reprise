package com.reprise.exercise;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Component;

import com.reprise.common.util.CursorCodec.InstantPosition;
import com.reprise.exercise.dto.response.ExerciseDetailResponse;
import com.reprise.sync.Mutation;
import com.reprise.sync.MutationOutcome;
import com.reprise.sync.SyncEntityType;
import com.reprise.sync.SyncHandler;
import com.reprise.sync.SyncRecord;

import lombok.RequiredArgsConstructor;

/**
 * The exercise catalogue's side of the change feed — pull only. Unlike {@code
 * RoutineSyncHandler}/{@code SessionSyncHandler}, this handler owns no write path: {@code
 * SyncEntityType.EXERCISE} is not pushable (spec §1.2 — {@code exercises} carries no {@code
 * client_updated_at}, because no client mutates a catalogue row while offline; a custom exercise is
 * still created online through {@code POST /exercises}).
 *
 * <p>Lives in {@code com.reprise.exercise} for the same reason the other two handlers live in their
 * own packages: the visibility rule a pull must apply is already here, in {@code
 * ExerciseRepository.findVisibleIds} — copied into {@link ExerciseSyncFeedRepository} rather than
 * reached from {@code com.reprise.sync}, which depends on no aggregate.
 */
@Component
@RequiredArgsConstructor
class ExerciseSyncHandler implements SyncHandler {

  private final ExerciseSyncFeedRepository repository;
  private final ExerciseMapper mapper;

  @Override
  public SyncEntityType type() {
    return SyncEntityType.EXERCISE;
  }

  /**
   * {@code SyncService} refuses a push naming {@code EXERCISE} before any handler is resolved —
   * {@code SyncEntityType.pushable()} is the one implementation of that rule. This is the second
   * line, for a caller that bypassed it: a plain refusal, not a second copy of the rule, and not a
   * thrown exception — a conflict is this interface's ordinary result, and {@code FORBIDDEN}
   * carries no payload for the reason {@code MutationOutcome}'s own javadoc gives.
   */
  @Override
  public MutationOutcome apply(UUID userId, Mutation mutation) {
    return MutationOutcome.forbidden();
  }

  @Override
  public List<SyncRecord> pull(UUID userId, InstantPosition from, int limit) {
    InstantPosition after = InstantPosition.orStart(from);
    return repository
        .findChangedForUser(userId, after.updatedAt(), after.id(), Limit.of(limit))
        .stream()
        .map(this::toRecord)
        .toList();
  }

  private SyncRecord toRecord(Exercise row) {
    ExerciseDetailResponse payload = row.getDeletedAt() == null ? mapper.toDetail(row) : null;
    return new SyncRecord(
        SyncEntityType.EXERCISE, row.getId(), row.getUpdatedAt(), row.getDeletedAt(), payload);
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
