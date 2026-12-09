package com.reprise.sync.dto.response;

import java.util.Map;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.reprise.sync.SyncEntityType;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * One live row on its way down, with its type declared rather than inferred.
 *
 * <p>The type is a <em>sibling</em> of the payload's own fields, not a wrapper around them, and
 * that is deliberate: {@code runSync} on the client writes its cursor unconditionally at the end of
 * every page, so a change an older bundle cannot classify is dead-lettered <em>and</em> stepped
 * over — gone from the mirror until a full resync. Flat keeps the old shape rules matching while
 * the new ones read {@link #entityType} directly.
 *
 * <p>{@code fields}'s {@code @Schema(hidden = true)} is load-bearing, not decoration. Without it
 * springdoc reflects the record component as an ordinary nested property named {@code fields} —
 * describing a wrapper this type is built specifically not to have. {@code @JsonAnyGetter} splices
 * the map's entries onto the object at serialisation time, so on the wire there is no {@code
 * fields} key at all; hiding the component and declaring the type itself open via {@code
 * additionalProperties} is what makes the schema match {@code ChangeResponseSerializationTest}'s
 * pinned shape instead of contradicting it.
 */
@Schema(
    additionalProperties = Schema.AdditionalPropertiesValue.TRUE,
    description =
        "One live row on its way down. entityType is declared explicitly; the row's own fields"
            + " (id, name, and the rest of that entity type's payload) appear as siblings of it,"
            + " not nested under a wrapper key.")
public record ChangeResponse(
    SyncEntityType entityType, @JsonAnyGetter @Schema(hidden = true) Map<String, Object> fields) {}
