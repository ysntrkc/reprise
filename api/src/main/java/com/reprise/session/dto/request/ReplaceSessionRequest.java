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
 * Replaces a session outright: its own fields, and its whole exercise list — the direct analogue of
 * {@code ReplaceRoutineRequest}, one level deeper for the reason {@link CreateSessionRequest}'s own
 * javadoc gives: a session's children carry children of their own.
 *
 * <p>No {@code id}. The session's identity comes from the path, exactly as a routine's does on its
 * own replace, and a body carrying a second one would be a chance for the two to disagree.
 *
 * <p><b>Every field named here is written, including the ones the request omits</b> — that is what
 * a full replacement is, and a client that wants to change one field alone has {@code PATCH}.
 * {@code status} and {@code completedAt} both ride along, unlike {@link PatchSessionRequest}: this
 * route rewrites the whole row, so BR-02 — {@link com.reprise.session.SessionFieldWriter
 * #requireCompletionInvariant(ReplaceSessionRequest)} — has to run over it exactly as it does over
 * {@link CreateSessionRequest}, and an absent {@code status} defaults to {@code DRAFT} for the same
 * reason it does there.
 *
 * <p>{@code perceivedEffort} carries the identical {@code @Min(1) @Max(10)} bound {@link
 * CreateSessionRequest#perceivedEffort} does, for the identical reason: {@code chk_sessions_effort}
 * would otherwise answer an out-of-range value with a 500 {@code INTERNAL_ERROR} rather than the
 * 400 this bound turns it into once a controller binds this body with {@code @Valid} — the same
 * wrong-status-for-the-wrong-reason {@link ExerciseSetFields} already documents.
 *
 * <p>{@code reopenedAt} — the client's instant of the reopen this replacement carries, judged by
 * {@code SessionStateMachine.requireReplaceAllowed} and never stored. Absent on REST means the
 * server clock.
 */
public record ReplaceSessionRequest(
    @NotNull LocalDate performedOn,
    UUID placeId,
    SessionStatus status,
    Instant startedAt,
    Instant completedAt,
    @PositiveOrZero Integer durationSeconds,
    @Min(1) @Max(10) Short perceivedEffort,
    String note,
    Instant clientUpdatedAt,
    @Valid @Size(max = SessionExerciseFields.MAX_EXERCISES_PER_SESSION)
        List<SessionExerciseFields> exercises,
    Instant reopenedAt) {

  /**
   * An absent list means a session whose every exercise is being removed, not a malformed request —
   * matching {@code ReplaceRoutineRequest}'s own compact constructor, and note that this is the
   * opposite of {@link CreateSessionRequest}'s absent list, which describes a session that has no
   * exercises yet.
   */
  public ReplaceSessionRequest {
    exercises = exercises == null ? List.of() : exercises;
  }
}
