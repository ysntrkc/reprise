package com.reprise.session.dto.request;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import com.reprise.session.SessionStatus;

/**
 * Creates a session together with its whole exercise list, each exercise carrying its own sets.
 *
 * <p>{@code id} is optional, unlike {@link com.reprise.routine.dto.request.CreateRoutineRequest}'s
 * mandatory one: a session's children are two levels deep and every one of them already carries an
 * optional client id of its own ({@link SessionExerciseFields#id}, {@link ExerciseSetFields#id}),
 * so there is no aggregate-wide rule forcing the root to be client-named too. {@code
 * SessionFieldWriter} mints one when the client sends none, exactly as {@code
 * ExerciseCatalogService.create} does for a custom exercise.
 *
 * <p>{@code status} is left absent-able: an absent value defaults to {@code DRAFT}, matching {@code
 * workout_sessions.status}'s own column default. BR-02 — a {@code COMPLETED} session must carry a
 * {@code completedAt} — is enforced by {@code SessionFieldWriter.requireCompletionInvariant} as a
 * 422, before {@code chk_sessions_completed} would otherwise answer the same fault with a 500
 * {@code INTERNAL_ERROR} rather than a status naming the rule actually broken.
 *
 * <p>{@code clientUpdatedAt} is the client's own mutation time and is stored as sent, for the
 * reason {@link com.reprise.routine.dto.request.CreateRoutineRequest}'s own field is: it is what
 * conflict resolution will compare, and a server instant substituted here would resolve every later
 * conflict the wrong way round.
 *
 * <p>{@code perceivedEffort} carries {@code chk_sessions_effort}'s own bound, 1–10, with
 * {@code @Min}/{@code @Max} — the same annotation {@link CompleteSessionRequest#perceivedEffort}
 * already carries. Without it an out-of-range value reaches the CHECK constraint and surfaces as a
 * 500 {@code INTERNAL_ERROR} rather than the 400 Task 13's controller now gives it, once a
 * controller exists to bind this body with {@code @Valid} at all — the same
 * wrong-status-for-the-wrong-reason {@link ExerciseSetFields} already documents for its own bound.
 *
 * <p>{@code routineId} is optional and records which routine this session was composed from. It is
 * here rather than only on {@code POST /workout-sessions/from-routine/{routineId}} because the PWA
 * composes offline and never calls that route; see {@code SessionRoutineLinkResolver}. It is
 * deliberately <b>absent from {@link ReplaceSessionRequest}</b>: replace has no source for the
 * value and therefore cannot touch the column, which makes the link write-once provenance. Were it
 * added there, full-replacement semantics would blank the link on the first offline edit — and a
 * pushed {@code UPSERT} against an existing session routes to replace, so that is every edit after
 * the first.
 */
public record CreateSessionRequest(
    UUID id,
    @NotNull LocalDate performedOn,
    UUID placeId,
    SessionStatus status,
    Instant startedAt,
    Instant completedAt,
    @PositiveOrZero Integer durationSeconds,
    @Min(1) @Max(10) Short perceivedEffort,
    String note,
    UUID routineId,
    Instant clientUpdatedAt,
    @Valid @Size(max = SessionExerciseFields.MAX_EXERCISES_PER_SESSION)
        List<SessionExerciseFields> exercises) {

  /**
   * An absent list means a session with no exercises yet, not a malformed request. Normalised here
   * so the service never holds a null it would have to re-check, matching {@code
   * CreateRoutineRequest}'s own compact constructor.
   */
  public CreateSessionRequest {
    exercises = exercises == null ? List.of() : exercises;
  }
}
