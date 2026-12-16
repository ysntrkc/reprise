package com.reprise.routine;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.common.util.HexDigest;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.OwnShareAcceptanceException;
import com.reprise.exception.ShareNotAvailableException;
import com.reprise.exercise.SharedExercise;
import com.reprise.exercise.SharedExercises;
import com.reprise.routine.dto.request.CreateRoutineRequest;
import com.reprise.routine.dto.request.RoutineExerciseFields;
import com.reprise.routine.dto.response.AcceptedShareResponse;
import com.reprise.routine.dto.response.RoutineDetailResponse;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
class RoutineShareAcceptor {
  private final RoutineShareRepository shares;
  private final SharedRoutineReader reader;
  private final SharedExercises exercises;
  private final RoutineService routineService;
  private final RoutineExerciseRepository entries;
  private final Clock clock;

  @Transactional
  AcceptedShareResponse acceptById(UUID userId, UUID shareId) {
    RoutineShare share =
        shares.findByIdForUpdate(shareId).orElseThrow(ShareNotAvailableException::new);
    if (!share.isEmail() || !userId.equals(share.getSharedWithUserId())) {
      throw new ShareNotAvailableException();
    }
    return accept(userId, share);
  }

  @Transactional
  AcceptedShareResponse acceptByToken(UUID userId, String rawToken) {
    if (rawToken == null || !rawToken.matches(RoutineShareService.TOKEN_PATTERN)) {
      throw new ShareNotAvailableException();
    }
    RoutineShare share =
        shares
            .findByShareTokenForUpdate(HexDigest.sha256Hex(rawToken))
            .orElseThrow(ShareNotAvailableException::new);
    return accept(userId, share);
  }

  private AcceptedShareResponse accept(UUID userId, RoutineShare share) {
    Instant now = clock.instant();
    Routine routine = reader.requireAvailableForUpdate(share, now);
    if (share.getSharedByUserId().equals(userId)) {
      throw new OwnShareAcceptanceException();
    }
    List<RoutineExercise> rows =
        entries.findByRoutineIdAndDeletedAtIsNullOrderByOrderIndexAsc(routine.getId());
    List<UUID> referencedIds =
        rows.stream()
            .map(RoutineExercise::getExerciseId)
            .filter(Objects::nonNull)
            .distinct()
            .toList();
    Map<UUID, SharedExercise> described =
        exercises.describe(share.getSharedByUserId(), referencedIds);
    List<RoutineExerciseFields> copied =
        rows.stream().map(entry -> copyEntry(userId, entry, described)).toList();
    CreateRoutineRequest request =
        new CreateRoutineRequest(
            UuidV7.generate(), routine.getName(), routine.getDescription(), null, null, copied);
    RoutineDetailResponse copy = routineService.create(userId, request, null);
    record(share, userId, now);
    return new AcceptedShareResponse(copy.id());
  }

  private RoutineExerciseFields copyEntry(
      UUID userId, RoutineExercise entry, Map<UUID, SharedExercise> described) {
    SharedExercise source =
        entry.getExerciseId() == null ? null : described.get(entry.getExerciseId());
    UUID exerciseId = source == null ? null : exercises.adopt(userId, source).orElse(null);
    String customName =
        exerciseId == null && entry.getCustomName() == null && source != null
            ? source.name()
            : entry.getCustomName();
    return new RoutineExerciseFields(
        UuidV7.generate(),
        exerciseId,
        customName,
        entry.getOrderIndex(),
        entry.getKind(),
        entry.getSupersetGroup(),
        entry.isBodyweight(),
        entry.getTargetSets(),
        entry.getTargetReps(),
        entry.getTargetRestSeconds(),
        entry.getTargetDurationSeconds(),
        null,
        entry.getTargetSetReps(),
        null,
        entry.getNote());
  }

  private void record(RoutineShare share, UUID userId, Instant now) {
    if (share.isReusable()) {
      RoutineShare acceptance = new RoutineShare();
      acceptance.setId(UuidV7.generate());
      acceptance.setRoutineId(share.getRoutineId());
      acceptance.setSharedByUserId(share.getSharedByUserId());
      acceptance.setSharedWithUserId(userId);
      acceptance.setStatus(RoutineShareStatus.ACCEPTED);
      acceptance.setRespondedAt(now);
      acceptance.setLinkShareId(share.getId());
      shares.save(acceptance);
      return;
    }
    share.setStatus(RoutineShareStatus.ACCEPTED);
    share.setRespondedAt(now);
    share.setSharedWithUserId(userId);
  }
}
