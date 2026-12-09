package com.reprise.routine.dto.response;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * One routine with its exercises, in the order the server stored them.
 *
 * <p>{@code version} is not decoration: {@code If-Match} is mandatory on PUT, PATCH and DELETE, and
 * this response is where a client learns the value it must send back. The exercise list carries no
 * version of its own, because the routine's guards it.
 *
 * <p>No {@code ownerId}: every route resolves the caller from the principal and a routine is only
 * ever returned to its owner, so the field would say the same thing on every response.
 *
 * <p>{@code clientUpdatedAt} is the stamp of the write this copy holds, as the device that made it
 * sent it; null for a row no device has written. It is here for one reader: a device whose push was
 * applied and whose answer was lost meets this copy in a {@code VERSION_MISMATCH}, and the stamp is
 * how it tells its own earlier write from somebody else's edit.
 */
public record RoutineDetailResponse(
    UUID id,
    String name,
    String description,
    UUID placeId,
    boolean archived,
    UUID originRoutineId,
    int version,
    Instant updatedAt,
    List<RoutineExerciseResponse> exercises,
    Instant clientUpdatedAt) {}
