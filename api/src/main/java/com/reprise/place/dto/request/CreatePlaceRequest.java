package com.reprise.place.dto.request;

import java.util.List;
import java.util.UUID;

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
 * Creates one place through {@code POST /api/v1/places}.
 *
 * <p>{@code id} is mandatory and client-supplied, the same reason every other resource that can be
 * created offline accepts one — though this endpoint is the caller creating a place online (the UI,
 * or an MCP client holding a token). A place named while genuinely offline instead reaches the
 * server through the sync push, which {@code PlaceSyncHandler} already handles; this record has no
 * {@code clientUpdatedAt} because a request that reaches this endpoint at all was never queued.
 *
 * <p>{@code archived} is not accepted here: a newly created place is always active, and the only
 * way to remove one is the {@code PATCH} that follows it.
 *
 * <p>{@code mode} and {@code equipment} are optional and validated exactly as {@link
 * UpdatePlaceRequest} validates them ({@code mode} against the same {@code INFERRED|DESCRIBED}
 * pattern, {@code equipment} cascading into {@link RackEntryDto}'s own constraints) — a place can
 * be created already described in one request, whether that request is this REST endpoint or {@code
 * PlaceSyncHandler}'s push path carrying the offline mutation that named and described a place
 * before either half of it ever reached the server. Unlike {@link UpdatePlaceRequest}'s tri-state
 * rule, absence here is not "leave unchanged": a newly created row has no prior rack to preserve,
 * so an absent {@code mode} or {@code equipment} simply leaves the entity at its own default
 * ({@code PlaceMode.INFERRED}, no equipment) rather than signalling "no change requested".
 */
public record CreatePlaceRequest(
    @NotNull UUID id,
    @NotBlank @Size(max = 60) String name,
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
    @Size(max = 0)
        @Schema(
            accessMode = Schema.AccessMode.WRITE_ONLY,
            description =
                "Explicit native (kind, unit) removals under the outer If-Match/baseVersion. Nonempty removals require marker 1 and present equipment; duplicate keys or keys also in equipment are invalid. Missing stored keys are no-ops. Nonempty removals on create are invalid.")
        @Valid
        List<@NotNull NativeEquipmentRemoval> removeNativeEquipment) {}
