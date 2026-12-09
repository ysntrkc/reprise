package com.reprise.sync.dto.response;

import java.time.Instant;
import java.util.UUID;

import com.reprise.sync.SyncEntityType;

/**
 * A tombstone on its way to the client: enough to remove a local copy, and no more. Never carries a
 * payload — a deleted row's last known contents are not this response's concern.
 */
public record DeletionResponse(SyncEntityType entityType, UUID entityId, Instant deletedAt) {}
