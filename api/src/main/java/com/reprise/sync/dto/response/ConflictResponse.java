package com.reprise.sync.dto.response;

import java.util.UUID;

import com.reprise.sync.ConflictReason;
import com.reprise.sync.SyncEntityType;

import io.swagger.v3.oas.annotations.media.Schema;

/** One unapplied mutation, with the server's own copy inline for the user to compare. */
public record ConflictResponse(
    SyncEntityType entityType,
    UUID entityId,
    ConflictReason reason,
    Integer serverVersion,
    Object serverPayload,
    @Schema(description = "Server version that stored the client timestamp, when known")
        Integer stampVersion,
    @Schema(
            description =
                "Mutation id that wrote the client timestamp on a version mismatch, when known")
        UUID stampMutationId) {}
