package com.reprise.routine.dto.request;

import java.time.Instant;
import java.util.UUID;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Changes some of a routine's own fields and leaves the rest alone.
 *
 * <p><b>A null field is one the client did not mention, not one it wants blanked</b> — the opposite
 * of {@link ReplaceRoutineRequest}, where an omitted field is removed. That is the whole difference
 * between the two routes, and it is why {@code archived} is a boxed {@link Boolean} here: absent
 * has to be distinguishable from an explicit {@code false}, which un-archives.
 *
 * <p><b>There is no {@code exercises} field, and that is the design.</b> A patch cannot touch the
 * exercise list, so the rule is carried by the type rather than by a check someone has to remember
 * to write — and by the same token there is nothing here for {@code @Size} to bound. A client
 * changing the list sends {@code PUT}.
 *
 * <p>No {@code @NotBlank} on {@code name}: it rejects null, and null is the request nearly every
 * client makes. The floor underneath it is still needed — {@code routines.name} is {@code
 * varchar(120) NOT NULL} with no non-empty CHECK, so {@code {"name": ""}} would otherwise be stored
 * and the routine would be nameless in every response, in a state {@code POST} and {@code PUT}
 * refuse. It is stated the way {@link com.reprise.user.dto.request.UpdateProfileRequest} states it:
 * <b>one {@code @Pattern} requiring one non-whitespace character</b>, which also refuses a
 * whitespace-only name that a {@code @Size(min = 1)} would admit. Not paired with {@code @Size(min
 * = 1)} — the pattern subsumes it, and that pair was removed from the profile patch for reporting
 * two field errors for one mistake. {@code DOTALL} so a name containing a newline is judged on its
 * contents rather than on the newline.
 *
 * <p><b>Both bounds are enforced at {@code RoutineController}</b>, whose {@code patch} method binds
 * this type with {@code @Valid @RequestBody}: an over-long or blank name is a 400 there rather than
 * reaching the column. Without the size bound, an over-long value reaches the insert and fails —
 * before sub-project 12a, measured as a 409 {@code DUPLICATE_RESOURCE}; now as a 500 {@code
 * INTERNAL_ERROR}; {@link RoutineExerciseFields}'s javadoc has the mechanism. Without the pattern,
 * a blank value fails at nothing at all: {@code routines.name} has no non-empty {@code CHECK}, so
 * it is stored, and the routine is nameless in every response from then on. {@code
 * PatchRoutineRequestTest} validates this record directly and would notice either bound being
 * deleted from the record itself, but it says nothing about whether the controller still binds with
 * {@code @Valid} — {@code
 * RoutineControllerTest#should_return400AndPatchNothing_when_theNameIsBlank} is what catches that,
 * proved by removing {@code @Valid} from {@code RoutineController.patch} and confirming that test
 * alone turns red (a 200 with an empty body, not a 500 — {@code patch} returns the unstubbed mock's
 * null result directly, with nothing to dereference it).
 *
 * <p>{@code ownerId} and {@code originRoutineId} are not accepted, as they are not on the other two
 * routes: the owner is the authenticated caller and the origin records where a copy came from.
 */
public record PatchRoutineRequest(
    @Size(max = 120)
        @Pattern(regexp = ".*\\S.*", flags = Pattern.Flag.DOTALL, message = "must not be blank")
        String name,
    String description,
    UUID placeId,
    Boolean archived,
    Instant clientUpdatedAt) {}
