package com.reprise.sync.dto.request;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

import com.reprise.sync.SyncEntityType;
import com.reprise.sync.SyncOperation;

import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.JsonNode;

/**
 * One mutation on the wire.
 *
 * <p>{@code baseVersion} is deliberately nullable and deliberately {@code @PositiveOrZero} when
 * present: null asserts "this row is new", and spec §3.2 makes that assertion a conflict rather
 * than a blind overwrite when the row turns out to exist.
 *
 * <p>{@code clientUpdatedAt} is stored and never compared. Conflict detection is {@code version}
 * alone — a rule keyed on an unverifiable client clock would let a device with a fast clock win
 * every conflict it takes part in.
 *
 * <p>{@code payload}'s {@code @Schema} is load-bearing, not decoration. Without it springdoc
 * reflects {@code JsonNode} as an ordinary Java bean and publishes its two dozen {@code isXxx()}
 * predicates as {@code components.schemas.JsonNode} — that document describes the internals of
 * Jackson's parser, not the contract of an endpoint that accepts arbitrary JSON, and it misleads
 * every generated client into typing this field as a bag of booleans. Worse, that reflection order
 * is not stable across JVM runs, so it made {@code OpenApiSnapshotIT} fail nondeterministically.
 * Forcing a free-form object schema here fixes both: the document matches what the endpoint
 * actually accepts, and it stops depending on JVM-specific method ordering.
 *
 * <p>{@code implementation = Map.class}, not {@code type = "object"}: with the swagger-core on this
 * classpath, an explicit {@code type()} string and no {@code implementation} was observed to emit
 * {@code "type":"string"} for this property — tried across four annotation variants, each of which
 * did suppress the {@code JsonNode} bean reflection but typed the property wrongly. Why it resolves
 * that way was not traced to swagger-core's source, so treat the mechanism as observed rather than
 * established; what is established is the emitted document. Pointing {@code implementation} at
 * {@code Map.class} makes springdoc resolve the schema from a type it already renders as a plain
 * object, and {@code type()} is redundant once {@code implementation} is set, so it is omitted
 * rather than left in as dead noise. If a later swagger-core makes the simpler spelling work,
 * {@code OpenApiSnapshotIT} is what will tell you: change the annotation, run it, and read the diff
 * it writes.
 */
public record MutationRequest(
    @NotNull SyncEntityType entityType,
    @NotNull SyncOperation operation,
    @NotNull UUID entityId,
    @PositiveOrZero Integer baseVersion,
    @NotNull Instant clientUpdatedAt,
    @Schema(
            implementation = Map.class,
            additionalProperties = Schema.AdditionalPropertiesValue.TRUE,
            description =
                "The full post-mutation state of the row, as the client holds it. Free-form by"
                    + " design: the handler for each SyncEntityType binds it to that type's own"
                    + " DTO, so this boundary is deliberately untyped.")
        JsonNode payload,
    @Schema(description = "Client-generated UUIDv7 for this mutation payload; reused on retry")
        UUID mutationId) {

  public MutationRequest(
      SyncEntityType entityType,
      SyncOperation operation,
      UUID entityId,
      Integer baseVersion,
      Instant clientUpdatedAt,
      JsonNode payload) {
    this(entityType, operation, entityId, baseVersion, clientUpdatedAt, payload, null);
  }
}
