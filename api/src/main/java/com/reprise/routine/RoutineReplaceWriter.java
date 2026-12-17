package com.reprise.routine;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

import org.springframework.stereotype.Component;

import com.reprise.exception.PerSetTargetsUnsupportedException;
import com.reprise.place.PlaceLinkResolver;
import com.reprise.routine.dto.request.ReplaceRoutineRequest;
import com.reprise.routine.dto.request.RoutineExerciseFields;
import com.reprise.routine.dto.response.RoutineDetailResponse;

import lombok.RequiredArgsConstructor;

/**
 * A routine and its whole exercise list, replaced outright — the write body of {@code
 * RoutineService#replace}.
 *
 * <p>Extracted from {@code RoutineService.replace} for the reason {@link RoutineFieldWriter},
 * {@link RoutineExerciseReconciler} and {@link RoutineDetailReader} were: the service class sits
 * under Checkstyle's {@code FileLength max=300} with the change feed's own handler still to add.
 * {@code RoutineService.replace} still resolves the routine and checks the version itself — {@code
 * require} is a private helper shared by five of its own methods, and moving it here would
 * duplicate it — then hands the loaded {@link Routine} to this class for everything else.
 *
 * <p>The exercise rules run in create's order and for its reasons, with two additions, exactly as
 * {@code RoutineService.replace}'s own javadoc used to record: BR-01 first, being free. Distinct
 * ids second, before anything resolves an id — without it, the first entry sharing an id matches
 * and updates the stored row, but {@link RoutineExerciseReconciler#reconcile} removes what it
 * matches from its own working map, so the second entry finds nothing there and takes the insert
 * path instead: two instances under one id reach {@code saveAll} together, and the fresh one's
 * {@code persist()} collides immediately with the identity the matched instance already claims in
 * the session — {@code NonUniqueObjectException}, thrown inside {@code persist()} itself before any
 * SQL runs. <b>Place ownership third</b>: {@link PlaceLinkResolver#resolve} is called once, here,
 * and the resolved {@code UUID} is handed to {@link RoutineFieldWriter#apply(Routine,
 * ReplaceRoutineRequest, UUID)} rather than resolved inside it — a foreign or absent place must
 * refuse the whole replacement before the reconciler or any repository write runs, not merely roll
 * one back afterwards, which is what relying on {@code apply}'s own call used to mean, since it ran
 * last, after both. Visibility fourth, and this path needs it exactly as much as create does:
 * {@code fk_routine_exercises_exercise} accepts any row in {@code exercises} and the routine really
 * is the caller's, so nothing else stops a stranger's private exercise id being planted inside it.
 * Per-set targets are checked after kind seeding, followed by the sender's awareness of stored
 * per-set targets; both checks finish before dense ordering and reconciliation.
 *
 * <p>The version is forced up whether or not a routine field changed. A replacement rewriting only
 * the exercise list leaves nothing dirty on {@code routines}, so the version would stand still and
 * two clients holding it could both rewrite that list with neither told — the one thing the
 * aggregate's single {@code If-Match} exists to prevent. The delta is +1 when no routine field
 * changed and +2 when one did, a dirty entity incrementing again at flush on top of the forced
 * increment; both are pinned, and neither is a defect, because the response is mapped after the
 * flush and always carries the row's own value. {@code PESSIMISTIC_FORCE_INCREMENT} and not {@code
 * OPTIMISTIC_FORCE_INCREMENT}: the optimistic mode defers its increment past the read that builds
 * the response, so the row ended at 1 while the response said 0 — measured.
 *
 * <p><b>The root row is written on every replace, whether or not a routine field changed.</b> The
 * lock above forces {@code version} up through Hibernate's own dedicated {@code UPDATE ... SET
 * version = ...}, which bypasses the audited flush path entirely — when no routine field actually
 * differs, {@link RoutineFieldWriter#apply(Routine, ReplaceRoutineRequest, UUID)} leaves the entity
 * clean, no ordinary {@code UPDATE} is ever issued, and {@code updated_at} would otherwise stand
 * still while {@code version} moves. That disagreement is a defect on its own — a {@code PUT}
 * response could carry a bumped version beside a stale {@code updatedAt} — and the sync change feed
 * orders by {@code updated_at}, so a routine whose exercise list changed would never reach a
 * client. {@link RoutineRepository#touchUpdatedAt} closes it with a bulk statement run after the
 * flush below, deliberately outside the entity lifecycle so it cannot add a second {@code version}
 * increment on top of the forced one — see that method's own javadoc. The in-memory instance is
 * detached and its field set to match, so the mapped response is not left holding the pre-touch
 * value. <b>Truncated to microseconds</b> — this column's own precision — so the response/column
 * equality holds by construction, not by luck of the clock's resolution. Measured in {@code
 * RoutineRootTouchedIT}.
 */
@Component
@RequiredArgsConstructor
class RoutineReplaceWriter {

  private final RoutineRepository routineRepository;
  private final RoutineExerciseResolver routineExerciseResolver;
  private final RoutineExerciseReconciler routineExerciseReconciler;
  private final RoutineMapper routineMapper;
  private final EntityManager entityManager;
  private final Clock clock;
  private final PlaceLinkResolver placeLinkResolver;
  private final RoutineExerciseRepository routineExerciseRepository;

  RoutineDetailResponse replace(
      UUID userId,
      UUID routineId,
      Routine routine,
      ReplaceRoutineRequest request,
      UUID mutationId) {
    List<RoutineExerciseFields> entries = request.exercises();
    RoutineExerciseReconciler.requireIdentified(entries);
    RoutineExerciseReconciler.requireDistinctIds(entries);
    UUID resolvedPlaceId = placeLinkResolver.resolve(routine.getOwnerId(), request.placeId());
    routineExerciseResolver.requireVisible(userId, entries);
    List<RoutineExerciseFields> seeded =
        routineExerciseResolver.withSeededBodyweight(userId, entries);
    seeded = routineExerciseResolver.withSeededKind(userId, seeded);
    RoutineEntryChecks.requirePerSetTargets(seeded);
    requirePerSetAware(routineId, request);
    List<RoutineExerciseFields> dense = routineExerciseResolver.inDenseOrder(seeded);
    List<RoutineExercise> children = routineExerciseReconciler.reconcile(routineId, dense);
    RoutineFieldWriter.apply(routine, request, resolvedPlaceId);
    entityManager.lock(routine, LockModeType.PESSIMISTIC_FORCE_INCREMENT);
    Routine flushed = routineRepository.saveAndFlush(routine);
    Instant touchedAt = clock.instant().truncatedTo(ChronoUnit.MICROS);
    Integer stampVersion = request.clientUpdatedAt() == null ? null : flushed.getVersion();
    routineRepository.touchUpdatedAt(
        routineId, touchedAt, stampVersion, stampVersion == null ? null : mutationId);
    entityManager.detach(flushed);
    flushed.setUpdatedAt(touchedAt);
    flushed.setClientStampVersion(stampVersion);
    return routineMapper.toDetail(flushed, children);
  }

  private void requirePerSetAware(UUID routineId, ReplaceRoutineRequest request) {
    if (Boolean.TRUE.equals(request.perSetTargets())) return;
    boolean varied =
        routineExerciseRepository
            .findByRoutineIdAndDeletedAtIsNullOrderByOrderIndexAsc(routineId)
            .stream()
            .anyMatch(
                entry -> entry.getTargetSetReps() != null || entry.getTargetSetWeightsKg() != null);
    if (varied) throw new PerSetTargetsUnsupportedException();
  }
}
