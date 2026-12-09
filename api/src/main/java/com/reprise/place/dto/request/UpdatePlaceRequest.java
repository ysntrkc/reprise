package com.reprise.place.dto.request;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import com.reprise.place.dto.RackEntryDto;

import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * Renames, archives and/or describes the equipment at one place through {@code PATCH
 * /api/v1/places/{id}}.
 *
 * <p><b>{@code archived} is a boxed {@link Boolean}, deliberately, and that is load-bearing beyond
 * this class.</b> Absent must mean "no change requested", never {@code false}: a primitive {@code
 * boolean} would silently un-archive a place on every rename-only patch, because Jackson has no way
 * to leave a primitive field unset and would bind an omitted field to its default. This is the
 * tri-state {@code PlaceSyncHandler} used to be unable to represent when it read the push payload
 * by string key and could not tell "absent" from "present and false" — {@code
 * PlaceSyncHandler#bind} now converts every push into this same record before {@code
 * PlaceService#update(java.util.UUID, java.util.UUID, int, UpdatePlaceRequest, java.time.Instant)}
 * ever sees it, so the REST {@code PATCH} and the sync push share one validated shape rather than
 * one binding it and the other hand-picking fields. Do not "tidy" this to a primitive. {@code mode}
 * and {@code equipment} (V17, sub-project 8b) follow the identical tri-state rule, documented at
 * {@code mode} below: a rename or archive must not silently wipe a rack description.
 *
 * <p>{@code name} is required on every patch, unlike {@code PatchRoutineRequest}'s optional one: a
 * caller renaming, archiving or describing a place is expected to resend the name it already has if
 * it is not the field changing.
 */
public record UpdatePlaceRequest(
    @NotBlank @Size(max = 60) String name,
    Boolean archived,

    /**
     * Absent means "no change requested", the same tri-state rule {@code archived} documents above.
     * A rename must not silently wipe a rack description.
     */
    @Pattern(regexp = "INFERRED|DESCRIBED") String mode,
    @Valid List<@NotNull RackEntryDto> equipment,
    @Min(1)
        @Max(1)
        @JsonDeserialize(using = NativeEquipmentVersionDeserializer.class)
        @Schema(
            accessMode = Schema.AccessMode.WRITE_ONLY,
            description =
                "Optional capability marker, exactly integer 1. Absent or null preserves unmarked behavior; omission never removes native equipment.")
        Integer nativeEquipmentVersion,
    @Schema(
            accessMode = Schema.AccessMode.WRITE_ONLY,
            description =
                "Explicit native (kind, unit) removals under the outer If-Match/baseVersion. Nonempty removals require marker 1 and present equipment; duplicate keys or keys also in equipment are invalid. Missing stored keys are no-ops. Nonempty removals on create are invalid.")
        @Valid
        List<@NotNull NativeEquipmentRemoval> removeNativeEquipment) {}
