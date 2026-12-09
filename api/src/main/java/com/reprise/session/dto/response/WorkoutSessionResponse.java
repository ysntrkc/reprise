package com.reprise.session.dto.response;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.reprise.session.SessionStatus;

/**
 * One session with its exercises, in the order the server stored them, each carrying its own sets
 * in the same server order.
 *
 * <p>{@code version} is not decoration: {@code If-Match} is mandatory on every route that mutates a
 * session — {@code ConditionalRequests.requireIfMatch} — and this response is where a client learns
 * the value it must send back. Neither child level carries a version of its own — the session's
 * guards the whole aggregate.
 *
 * <p>No {@code userId}: every route resolves the caller from the principal and a session is only
 * ever returned to its owner, so the field would say the same thing on every response — the same
 * omission {@code RoutineDetailResponse} makes for {@code ownerId}.
 *
 * <p>{@code routineId} names the routine a session was drafted from. Sub-project 2b produced it
 * null on every response, having no write path that set it; {@code POST
 * /workout-sessions/from-routine/{routineId}} is that write path, added by sub-project 2c. It is
 * still null for a session created through {@code POST /workout-sessions}, which accepts no such
 * field — the column records where a session came from, not a client assertion.
 *
 * <p>{@code clientUpdatedAt} is the stamp of the write this copy holds, as the device that made it
 * sent it; null for a row no device has written. It is here for one reader: a device whose push was
 * applied and whose answer was lost meets this copy in a {@code VERSION_MISMATCH}, and the stamp is
 * how it tells its own earlier write from somebody else's edit.
 */
public record WorkoutSessionResponse(
    UUID id,
    UUID routineId,
    LocalDate performedOn,
    UUID placeId,
    SessionStatus status,
    Instant startedAt,
    Instant completedAt,
    Integer durationSeconds,
    Short perceivedEffort,
    String note,
    int version,
    Instant updatedAt,
    List<SessionExerciseResponse> exercises,
    Instant clientUpdatedAt) {}
