package com.reprise.session;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

import jakarta.validation.Validator;

import org.springframework.stereotype.Component;

import com.reprise.common.util.SupersetKeys;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.FieldViolationException;
import com.reprise.exercise.Exercise;
import com.reprise.place.PlaceLinkResolver;
import com.reprise.routine.RoutineTemplate;
import com.reprise.routine.dto.response.RoutineDetailResponse;
import com.reprise.routine.dto.response.RoutineExerciseResponse;
import com.reprise.session.dto.request.CreateSessionRequest;
import com.reprise.session.dto.request.DraftSessionRequest;
import com.reprise.session.dto.request.SessionExerciseFields;
import com.reprise.session.dto.response.ExerciseLastValues;
import com.reprise.session.dto.response.SessionExerciseResponse;
import com.reprise.session.dto.response.WorkoutSessionResponse;

import lombok.RequiredArgsConstructor;

/**
 * The four-step orchestration behind {@link WorkoutSessionService#draftFromRoutine}, extracted for
 * the same {@code FileLength max=300} pressure {@link SessionWritePipeline} was — that method's own
 * javadoc carries the reasoning for the step order and for skipping the visibility check; none of
 * it is repeated here.
 *
 * <p><b>{@code @Component}-injected, matching {@link SessionWritePipeline} rather than a static,
 * parameter-fed class</b>: this collaborator has one caller today, but threading five collaborators
 * as parameters at that one call site would still be worse than the constructor argument {@link
 * WorkoutSessionService} gains instead.
 */
@Component
@RequiredArgsConstructor
class SessionFromRoutineDrafter {

  /**
   * The body an absent body stands in for, so the four fields below are read unguarded. Normalising
   * once at the entry beats a {@code request == null} test at each reader: the four tests were
   * individually correct but had to stay in agreement with each other forever, and {@code
   * RoutineService} — this route's mirror — already spells it this way.
   */
  private static final DraftSessionRequest EMPTY_DRAFT_REQUEST =
      new DraftSessionRequest(null, null, null, null);

  private final RoutineTemplate routineTemplate;
  private final LastValuesReader lastValuesReader;
  private final SessionWritePipeline sessionWritePipeline;
  private final SessionExerciseResolver sessionExerciseResolver;
  private final Clock clock;
  private final PlaceLinkResolver placeLinkResolver;
  private final Validator validator;
  private final SessionMapper sessionMapper;

  /**
   * {@code routineId} travels to {@link SessionWritePipeline#insert} as an internal parameter, so
   * the single {@code INSERT} that creates the row also writes {@code routine_id} — no second write
   * follows it, so the drafted row's {@code version} stays 0 and its {@code updatedAt} equals its
   * {@code created_at}, like any other freshly inserted session's.
   */
  WorkoutSessionResponse draft(
      UUID userId, UUID routineId, DraftSessionRequest request, boolean dryRun) {
    RoutineDetailResponse routine = routineTemplate.forOwner(userId, routineId);
    Map<UUID, ExerciseLastValues> history = historyFor(userId, routine);
    DraftSessionRequest effective = request == null ? EMPTY_DRAFT_REQUEST : request;
    CreateSessionRequest composed =
        SessionDraftFactory.compose(
            routine,
            history,
            sessionIdFor(effective),
            performedOnFor(effective),
            placeIdFor(effective, routine),
            effective.note());
    requireValid(composed);
    placeLinkResolver.resolve(userId, composed.placeId());
    if (dryRun) {
      return preview(
          composed,
          denseExercises(composed),
          routineId,
          sessionExerciseResolver.resolveVisible(userId, composed.exercises(), false));
    }
    return sessionWritePipeline.insert(userId, composed, false, routineId, null);
  }

  /**
   * The composed request is built from a stored routine and stored history, neither of which the
   * request boundary ever saw, so rows written before the numeric bounds existed can carry a
   * negative into it. Validated here — before the place check, the preview and the insert — with
   * the same annotations {@code POST /workout-sessions} applies, and the detail says where the
   * value came from, because nothing in the caller's own request was wrong.
   */
  private void requireValid(CreateSessionRequest composed) {
    var violations = validator.validate(composed);
    if (!violations.isEmpty()) {
      throw FieldViolationException.of(
          violations,
          "Composed session contains invalid values from the routine or session history");
    }
  }

  /**
   * The same renumbering {@link SessionWritePipeline#insert} runs on the real path, through {@link
   * SessionExerciseResolver#inDenseOrderWithSets} — spec §3.3 requires {@code orderIndex} to be
   * renumbered densely on every write path, and a dry-run preview is not exempt just because the
   * routine's own indices already happen to be dense.
   */
  private List<SessionExerciseFields> denseExercises(CreateSessionRequest composed) {
    return sessionExerciseResolver.inDenseOrderWithSets(composed.exercises());
  }

  /**
   * The routine's own exercise ids, deduplicated and stripped of the {@code customName}-only
   * entries that name none, answered in the three queries {@link LastValuesReader#read} makes. An
   * empty id list skips that call rather than asking it a question with no answer.
   */
  private Map<UUID, ExerciseLastValues> historyFor(UUID userId, RoutineDetailResponse routine) {
    List<UUID> exerciseIds =
        routine.exercises().stream()
            .map(RoutineExerciseResponse::exerciseId)
            .filter(Objects::nonNull)
            .distinct()
            .toList();
    if (exerciseIds.isEmpty()) {
      return Map.of();
    }
    return lastValuesReader.read(userId, new LastValuesCriteria(exerciseIds)).items().stream()
        .collect(Collectors.toMap(ExerciseLastValues::exerciseId, item -> item));
  }

  /** The body's own id when it names one, matching {@code POST /workout-sessions}'s own rule. */
  private static UUID sessionIdFor(DraftSessionRequest request) {
    return request.id() != null ? request.id() : UuidV7.generate();
  }

  /**
   * The body's own date when it names one, else today, read from the injected {@link Clock} rather
   * than {@code LocalDate.now(clock)} — {@code AmbientClockGuardTest} bans that spelling even with
   * a real {@code Clock} argument, because a text scan cannot tell it from {@code now(ZoneId)},
   * which does read the system clock.
   */
  private LocalDate performedOnFor(DraftSessionRequest request) {
    if (request.performedOn() != null) {
      return request.performedOn();
    }
    return LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
  }

  /**
   * The body's own place when it names one, else the routine's. A plain passthrough now: {@code
   * routine.placeId()} and {@code request.placeId()} are both the same {@code UUID} referencing the
   * same {@code places} row, where the pre-cutover version had to convert between {@code
   * RoutinePlace} and {@code SessionPlace} by enum constant name. There is nothing left to convert.
   */
  private static UUID placeIdFor(DraftSessionRequest request, RoutineDetailResponse routine) {
    return request.placeId() != null ? request.placeId() : routine.placeId();
  }

  /**
   * {@code version: 0}, {@code updatedAt: null} — nothing was written, so there is no stored
   * version and no audited timestamp to report. Every id in the body is the real one the persisted
   * path would mint, so the body can be replayed through {@code POST /workout-sessions} unchanged.
   * {@code denseExercises} — not {@code composed.exercises()} — carries the {@code orderIndex} the
   * real path would have stored, per {@link #denseExercises}.
   */
  private WorkoutSessionResponse preview(
      CreateSessionRequest composed,
      List<SessionExerciseFields> denseExercises,
      UUID routineId,
      Map<UUID, Exercise> resolved) {
    List<SessionExerciseResponse> exercises = previewExercises(denseExercises, resolved);
    return new WorkoutSessionResponse(
        composed.id(),
        routineId,
        composed.performedOn(),
        composed.placeId(),
        SessionStatus.DRAFT,
        composed.startedAt(),
        composed.completedAt(),
        composed.durationSeconds(),
        composed.perceivedEffort(),
        composed.note(),
        0,
        null,
        exercises,
        null);
  }

  /**
   * The previewed exercise list, with the superset keys the real path would store rather than the
   * keys the routine happens to hold.
   *
   * <p>Two things had to be settled here, and both are about the preview telling the truth about
   * the write it previews. {@code supersetGroup} used to be hardcoded {@code null} in the preview's
   * mapping, which was harmless only while composition populated nothing there, and became a lie
   * the moment {@link SessionDraftFactory#composeExercise} began carrying the routine's pairing
   * onto the session. And a key no <em>adjacent</em> entry shares is stripped on the write path by
   * {@link SessionExerciseReconciler#reconcile}, so reporting it here would promise a pairing the
   * write is about to discard.
   *
   * <p>{@link SupersetKeys#cleared} rather than a second copy of the adjacency rule: the write path
   * applies the identical function to its rows, and a preview judging adjacency by its own reading
   * of the rule is exactly the disagreement a dry run exists to avoid. Pinned by {@code
   * SessionFromRoutineIT}'s two dry-run pairing tests.
   */
  private List<SessionExerciseResponse> previewExercises(
      List<SessionExerciseFields> denseExercises, Map<UUID, Exercise> resolved) {
    List<UUID> groups =
        SupersetKeys.cleared(
            denseExercises.stream().map(SessionExerciseFields::supersetGroup).toList());
    List<SessionExerciseResponse> exercises = new ArrayList<>(denseExercises.size());
    for (int index = 0; index < denseExercises.size(); index++) {
      SessionExerciseFields entry = denseExercises.get(index);
      Exercise exercise = entry.exerciseId() == null ? null : resolved.get(entry.exerciseId());
      exercises.add(sessionMapper.toPreview(entry, groups.get(index), exercise));
    }
    return List.copyOf(exercises);
  }
}
