package com.reprise.routine.dto.request;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Replaces a routine outright: its own fields, and its whole exercise list.
 *
 * <p>No {@code id}. The routine's identity comes from the path, and a body carrying a second one
 * would be a chance for the two to disagree. The child entries do carry ids, and those are what the
 * reconciliation matches on — an entry whose id is already stored updates that row, one the payload
 * leaves out is tombstoned, and one nobody has seen before is inserted.
 *
 * <p><b>Every field named here is replaced, including the ones the request omits.</b> A description
 * left out is blanked, and {@code archived} left out means the routine is active — that is what a
 * full replacement is, and a client that wants to change one field alone has {@code PATCH}. The
 * boxed {@code Boolean} exists so an explicit {@code false} deserialises rather than being
 * rejected, not so that absent and {@code false} can mean different things here.
 *
 * <p>{@code originRoutineId} is not accepted, as it is not on create: the origin records where a
 * copy came from and only {@code RoutineService.duplicate} sets it. A replacement cannot rewrite
 * that history.
 *
 * <p>The {@code @Size} bound on the list is {@link RoutineExerciseFields#MAX_PER_ROUTINE}, whose
 * own javadoc states how it is enforced — one number, named in one place, so the create and replace
 * paths cannot come to disagree about how long a routine may be.
 *
 * <p>{@code perSetTargets: true} declares that the sender understands the per-set columns. Without
 * it, replacing a routine with stored per-set targets is refused before any mutation, so an older
 * client's full replacement cannot silently erase them.
 */
public record ReplaceRoutineRequest(
    @NotBlank @Size(max = 120) String name,
    String description,
    UUID placeId,
    Boolean archived,
    Instant clientUpdatedAt,
    @Valid @Size(max = RoutineExerciseFields.MAX_PER_ROUTINE) List<RoutineExerciseFields> exercises,
    Boolean perSetTargets) {

  /**
   * An absent list means a routine whose every exercise is being removed, not a malformed request.
   * Normalised here so the service never holds a null it would have to re-check, exactly as {@link
   * CreateRoutineRequest} does — and note that the two mean different things: absent on create is a
   * routine that has no exercises yet, absent here empties one that had some.
   */
  public ReplaceRoutineRequest {
    exercises = exercises == null ? List.of() : exercises;
  }
}
