package com.reprise.sync;

import java.time.Instant;
import java.util.UUID;

import tools.jackson.databind.JsonNode;

/**
 * One pushed change, already validated for shape. The unit is the aggregate: {@code entityId} names
 * a root, {@code payload} carries the whole aggregate in the shape that root's own {@code PUT}
 * accepts, and {@code baseVersion} is the root's version and the only one there is.
 *
 * <p>{@code payload} stays a {@code JsonNode} at this boundary because the handler for each type is
 * what knows which request record to bind it to; binding it here would need this class to know all
 * three.
 */
public record Mutation(
    SyncEntityType entityType,
    SyncOperation operation,
    UUID entityId,
    Integer baseVersion,
    Instant clientUpdatedAt,
    JsonNode payload,
    UUID mutationId) {

  public Mutation(
      SyncEntityType entityType,
      SyncOperation operation,
      UUID entityId,
      Integer baseVersion,
      Instant clientUpdatedAt,
      JsonNode payload) {
    this(entityType, operation, entityId, baseVersion, clientUpdatedAt, payload, null);
  }
}
