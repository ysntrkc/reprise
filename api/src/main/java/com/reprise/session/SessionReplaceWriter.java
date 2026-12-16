package com.reprise.session;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

import org.springframework.stereotype.Component;

import com.reprise.exercise.Exercise;
import com.reprise.place.PlaceLinkResolver;
import com.reprise.session.dto.request.ReplaceSessionRequest;
import com.reprise.session.dto.request.SessionExerciseFields;
import com.reprise.session.dto.response.WorkoutSessionResponse;

import lombok.RequiredArgsConstructor;

/**
 * A session and its whole exercise list, replaced outright — the session analogue of {@code
 * RoutineService#replace}, whose own javadoc carries the reasoning shared rather than repeated
 * here: resolve and version-check before the payload is judged, then the exercise rules in {@link
 * WorkoutSessionService#create}'s own fixed order — BR-02 first, proved identical to create's by
 * {@code WorkoutSessionServiceWriteTest
 * #should_applyTheSameEntryRules_when_creatingAsWhenReplacing}.
 *
 * <p><b>BR-03 runs first</b> — before BR-02, the payload rules, place resolution, the lock and
 * every write — because the loaded row is exactly the one the caller's {@code If-Match} named, and
 * a refusal must leave it untouched. {@code PUT}, sync replace and import all arrive here; see
 * {@link SessionStateMachine#requireReplaceAllowed}.
 *
 * <p>Extracted from {@code WorkoutSessionService.replace} for the reason {@link
 * SessionDetailAssembler}, {@link SessionPageReader} and {@link SessionFieldWriter} were: the
 * service class sits under Checkstyle's {@code FileLength max=300} with more tasks still to extend
 * it. {@code WorkoutSessionService.replace} still resolves the row and checks the version itself —
 * {@code require} is a private helper shared by five of its own methods, and moving it here would
 * duplicate it — then hands the loaded {@link WorkoutSession} to this class for everything else.
 *
 * <p><b>Unlike {@code RoutineService.replace}, the lock is taken before the reconciler runs, not
 * after.</b> {@code entityManager.lock(session, PESSIMISTIC_FORCE_INCREMENT)} is the first write
 * action here — before {@link SessionExerciseReconciler#reconcile} and before {@link
 * SessionFieldWriter#apply(WorkoutSession, ReplaceSessionRequest, java.util.UUID)} — so the
 * exclusive lock on the parent row does not depend on {@code sessionExerciseReconciler.reconcile}'s
 * own writes staying deferred past it. This is the same reason {@code RoutineService.delete}'s own
 * javadoc gives for taking its lock explicitly and first, on the routine aggregate: "the order does
 * not depend on which {@code UPDATE} a flush happens to emit first." Children are still reconciled
 * before the session's own fields are applied, and the forced increment still lands before the
 * flush, so a replacement touching only the exercise list still spends the caller's {@code
 * If-Match}.
 *
 * <p><b>The place link is resolved before any of that</b> — ahead of {@link
 * SessionExerciseResolver#resolveVisible}, the lock, the reconciler and every repository write —
 * because a foreign or absent {@code placeId} must refuse the whole replacement before anything is
 * touched, not merely roll one back afterwards. {@link PlaceLinkResolver#resolve} is called once
 * here and the {@code UUID} it returns is handed to {@link SessionFieldWriter#apply(WorkoutSession,
 * ReplaceSessionRequest, java.util.UUID)}, which only writes what it is given and cannot itself
 * throw {@link com.reprise.place.PlaceLinkException}.
 *
 * <p>One level deeper than the routine version for the reason {@code WorkoutSessionService#create}
 * is: {@link SessionExerciseResolver#inDenseOrderWithSets} and {@link SessionSetLoader
 * #liveByExercise} carry the set level, which a routine has none of.
 *
 * <p><b>The catalogue's {@code bodyweight} and kind seeds run here and on insert</b>, for the
 * reason {@code RoutineReplaceWriter} runs the routine's: two call sites of the same resolver, and
 * a seed wired into only one of them makes an entry added by {@code PUT} differ from the identical
 * entry added by {@code POST}. It carries full-replace semantics with it — an entry that omits the
 * flag is re-seeded, because a {@code PUT} has no previous state to tell "left out" from "leave
 * alone" — exactly as {@code RoutineBodyweightSeedIT} pins for the routine.
 *
 * <p><b>The root row is written on every replace, whether or not a session field changed.</b> The
 * lock above forces {@code version} up through Hibernate's own dedicated {@code UPDATE ... SET
 * version = ...}, which bypasses the audited flush path entirely — when no session field actually
 * differs, {@link SessionFieldWriter#apply(WorkoutSession, ReplaceSessionRequest, java.util.UUID)}
 * leaves the entity clean, no ordinary {@code UPDATE} is ever issued, and {@code updated_at} would
 * otherwise stand still while {@code version} moves even though a set changed. That disagreement is
 * a defect on its own — a {@code PUT} response could carry a bumped version beside a stale {@code
 * updatedAt} — and the sync change feed orders by {@code updated_at}, so a session whose sets
 * changed would never reach a client. {@link WorkoutSessionRepository#touchUpdatedAt} closes it
 * with a bulk statement run after the flush below, deliberately outside the entity lifecycle so it
 * cannot add a second {@code version} increment on top of the forced one — see that method's own
 * javadoc, and {@code RoutineService#replace}'s for why this shape is shared. The in-memory
 * instance is detached and its field set to match, so the mapped response is not left holding the
 * pre-touch value. <b>Truncated to microseconds</b> — {@code workout_sessions.updated_at}'s own
 * column precision — so a finer-grained {@code Clock} cannot hand the response an instant Postgres
 * never actually stores; the response/column equality holds by construction rather than by luck of
 * the platform clock's resolution. Measured in {@code SessionRootTouchedIT}.
 */
@Component
@RequiredArgsConstructor
class SessionReplaceWriter {

  private final WorkoutSessionRepository workoutSessionRepository;
  private final ExerciseSetRepository exerciseSetRepository;
  private final SessionExerciseResolver sessionExerciseResolver;
  private final SessionExerciseReconciler sessionExerciseReconciler;
  private final SessionMapper sessionMapper;
  private final EntityManager entityManager;
  private final Clock clock;
  private final PlaceLinkResolver placeLinkResolver;

  WorkoutSessionResponse replace(
      UUID userId,
      UUID sessionId,
      WorkoutSession session,
      ReplaceSessionRequest request,
      UUID mutationId) {
    SessionStateMachine.requireReplaceAllowed(session, request, clock);
    SessionFieldWriter.requireCompletionInvariant(request);
    List<SessionExerciseFields> entries = request.exercises();
    SessionPayloadRules.requireIdentified(entries);
    SessionPayloadRules.requireDistinctIds(entries);
    UUID resolvedPlaceId = placeLinkResolver.resolve(session.getUserId(), request.placeId());
    Map<UUID, Exercise> exercises = sessionExerciseResolver.resolveVisible(userId, entries, true);
    List<SessionExerciseFields> seeded =
        sessionExerciseResolver.withSeededBodyweight(userId, entries);
    seeded = sessionExerciseResolver.withSeededKind(userId, seeded);
    SessionPayloadRules.requireTargetSetRepsOnStrength(seeded);
    List<SessionExerciseFields> denseWithSets =
        sessionExerciseResolver.inDenseOrderWithSets(seeded);
    entityManager.lock(session, LockModeType.PESSIMISTIC_FORCE_INCREMENT);
    List<SessionExercise> children =
        sessionExerciseReconciler.reconcile(sessionId, denseWithSets, clock.instant(), exercises);
    SessionFieldWriter.apply(session, request, resolvedPlaceId);
    WorkoutSession flushed = workoutSessionRepository.saveAndFlush(session);
    Instant touchedAt = clock.instant().truncatedTo(ChronoUnit.MICROS);
    Integer stampVersion = request.clientUpdatedAt() == null ? null : flushed.getVersion();
    UUID stampedId = stampVersion == null ? null : mutationId;
    workoutSessionRepository.touchUpdatedAt(sessionId, touchedAt, stampVersion, stampedId);
    entityManager.detach(flushed);
    flushed.setUpdatedAt(touchedAt);
    flushed.setClientStampVersion(stampVersion);
    return sessionMapper.toDetail(
        flushed, children, SessionSetLoader.liveByExercise(exerciseSetRepository, children));
  }
}
