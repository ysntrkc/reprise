package com.reprise.session.dto.request;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

import com.fasterxml.jackson.annotation.JsonValue;

/**
 * Changes some of a session's own fields and leaves the rest alone — the direct analogue of {@code
 * PatchRoutineRequest}.
 *
 * <p><b>A null field is one the client did not mention, not one it wants blanked</b> — the opposite
 * of {@link ReplaceSessionRequest}, where an omitted field is cleared. A field named in {@code
 * clearFields} is set to {@code null}; naming one that also carries a value is a 400 naming it
 * ({@link ClearsOnlyUnsetFields}).
 *
 * <p><b>There is no {@code exercises} field, and that is the design</b> — the same reason {@code
 * PatchRoutineRequest} carries none: a patch cannot touch the child list, so the rule is carried by
 * the type rather than by a check someone has to remember to write. A client changing the exercise
 * list sends {@code PUT}.
 *
 * <p><b>There is also no {@code status} and no {@code completedAt}</b>, and neither is an
 * oversight. The session state machine (Requirements §3.5) makes {@code POST /complete} and {@code
 * POST /reopen} the governed path for {@code status}: a bare {@code PATCH {"status":"COMPLETED"}}
 * would bypass BR-03's 48-hour completion window and whatever effort validation that route carries,
 * and letting a patch set {@code completedAt} on its own could leave a {@code COMPLETED} row with a
 * null one — legal here, where nothing checks it, but a straight {@code chk_sessions_completed}
 * violation reported as a 500 {@code INTERNAL_ERROR}, the exact fault BR-02 exists to turn into a
 * 422 on the routes that do carry both fields together.
 *
 * <p>{@code perceivedEffort} carries the same {@code @Min(1) @Max(10)} bound {@link
 * com.reprise.session.dto.request.CreateSessionRequest#perceivedEffort} and {@link
 * com.reprise.session.dto.request.ReplaceSessionRequest#perceivedEffort} carry — a gap R12's own
 * text names only for those two, but {@code SessionFieldWriter.apply(WorkoutSession,
 * PatchSessionRequest)} writes this field exactly as they do, through the identical {@code
 * setIfPresent}, so an out-of-range value reaches {@code chk_sessions_effort} and surfaces as the
 * same 500 {@code INTERNAL_ERROR} whichever of the three routes sent it — the same
 * wrong-status-for-the-wrong-reason {@link ExerciseSetFields} already documents. Left off would be
 * the same bug R12 names, reachable one route later.
 */
@ClearsOnlyUnsetFields
public record PatchSessionRequest(
    LocalDate performedOn,
    UUID placeId,
    Instant startedAt,
    @PositiveOrZero Integer durationSeconds,
    @Min(1) @Max(10) Short perceivedEffort,
    String note,
    Instant clientUpdatedAt,
    Set<@NotNull ClearableField> clearFields) {

  /**
   * The fields a patch may empty, by their JSON names: the nullable, user-owned session fields.
   * {@code performedOn} is {@code NOT NULL}; {@code clientUpdatedAt}, {@code status} and {@code
   * completedAt} belong to sync and the state machine.
   */
  public enum ClearableField {
    NOTE("note"),
    PLACE_ID("placeId"),
    STARTED_AT("startedAt"),
    DURATION_SECONDS("durationSeconds"),
    PERCEIVED_EFFORT("perceivedEffort");

    private final String jsonName;

    ClearableField(String jsonName) {
      this.jsonName = jsonName;
    }

    @JsonValue
    public String jsonName() {
      return jsonName;
    }

    /** The value the same request gives this field, or {@code null} when it gives none. */
    Object valueIn(PatchSessionRequest request) {
      return switch (this) {
        case NOTE -> request.note();
        case PLACE_ID -> request.placeId();
        case STARTED_AT -> request.startedAt();
        case DURATION_SECONDS -> request.durationSeconds();
        case PERCEIVED_EFFORT -> request.perceivedEffort();
      };
    }
  }
}
