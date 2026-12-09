package com.reprise.routine;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.common.util.HexDigest;
import com.reprise.exception.ShareNotAvailableException;
import com.reprise.exercise.SharedExercise;
import com.reprise.exercise.SharedExercises;
import com.reprise.routine.dto.response.SharePerson;
import com.reprise.routine.dto.response.SharedRoutineEntry;
import com.reprise.routine.dto.response.SharedRoutinePayload;
import com.reprise.user.UserRepository;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
class SharedRoutineReader {
  private final RoutineShareRepository shareRepository;
  private final RoutineRepository routineRepository;
  private final RoutineExerciseRepository entryRepository;
  private final UserRepository userRepository;
  private final SharedExercises sharedExercises;
  private final Clock clock;

  Routine requireAvailable(RoutineShare share, Instant now) {
    return requireAvailable(share, now, routineRepository::findById);
  }

  /** As {@link #requireAvailable}, locking the source routine for an accept's whole copy. */
  Routine requireAvailableForUpdate(RoutineShare share, Instant now) {
    return requireAvailable(share, now, routineRepository::findByIdForUpdate);
  }

  private Routine requireAvailable(
      RoutineShare share, Instant now, Function<UUID, Optional<Routine>> load) {
    if (share.getStatus() != RoutineShareStatus.PENDING
        || share.getLinkShareId() != null
        || share.getExpiresAt() == null
        || !share.getExpiresAt().isAfter(now)) {
      throw new ShareNotAvailableException();
    }
    Routine routine = load.apply(share.getRoutineId()).orElseThrow(ShareNotAvailableException::new);
    if (!Objects.equals(routine.getOwnerId(), share.getSharedByUserId())
        || routine.getDeletedAt() != null) {
      throw new ShareNotAvailableException();
    }
    return routine;
  }

  SharedRoutinePayload payload(RoutineShare share, Routine routine) {
    List<RoutineExercise> entries =
        entryRepository.findByRoutineIdAndDeletedAtIsNullOrderByOrderIndexAsc(routine.getId());
    List<UUID> exerciseIds =
        entries.stream()
            .map(RoutineExercise::getExerciseId)
            .filter(Objects::nonNull)
            .distinct()
            .toList();
    Map<UUID, SharedExercise> described =
        sharedExercises.describe(share.getSharedByUserId(), exerciseIds);
    SharePerson sharedBy =
        new SharePerson(
            userRepository
                .findById(share.getSharedByUserId())
                .orElseThrow(ShareNotAvailableException::new)
                .getDisplayName());
    return new SharedRoutinePayload(
        routine.getName(),
        routine.getDescription(),
        sharedBy,
        entries.stream().map(entry -> toEntry(entry, described)).toList());
  }

  @Transactional(readOnly = true)
  SharedRoutinePayload previewByToken(String rawToken) {
    if (rawToken == null || !rawToken.matches(RoutineShareService.TOKEN_PATTERN)) {
      throw new ShareNotAvailableException();
    }
    RoutineShare share =
        shareRepository
            .findByShareToken(HexDigest.sha256Hex(rawToken))
            .orElseThrow(ShareNotAvailableException::new);
    return payload(share, requireAvailable(share, clock.instant()));
  }

  @Transactional(readOnly = true)
  SharedRoutinePayload previewById(UUID userId, UUID shareId) {
    RoutineShare share =
        shareRepository.findById(shareId).orElseThrow(ShareNotAvailableException::new);
    if (!share.isEmail() || !Objects.equals(userId, share.getSharedWithUserId())) {
      throw new ShareNotAvailableException();
    }
    return payload(share, requireAvailable(share, clock.instant()));
  }

  private SharedRoutineEntry toEntry(RoutineExercise entry, Map<UUID, SharedExercise> exercises) {
    SharedExercise described =
        entry.getExerciseId() == null ? null : exercises.get(entry.getExerciseId());
    String name = entry.getCustomName();
    if (name == null) {
      name = described == null ? "Exercise" : described.name();
    }
    return new SharedRoutineEntry(
        name,
        entry.getKind(),
        entry.isBodyweight(),
        entry.getSupersetGroup(),
        entry.getTargetSets(),
        entry.getTargetReps(),
        entry.getTargetSetReps(),
        entry.getTargetDurationSeconds(),
        entry.getTargetRestSeconds(),
        entry.getNote(),
        described == null || !described.catalogue());
  }
}
