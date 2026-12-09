package com.reprise.session.dto.response;

import java.util.List;

/**
 * The answer to {@code GET /workout-sessions/last-values}.
 *
 * <p>Not a {@code CursorPage}: the request is bounded at 200 ids and the response cannot exceed it,
 * so there is nothing to page and no cursor to keep stable.
 *
 * <p><b>{@code items} is not positionally aligned with the requested ids and may be shorter,
 * including empty.</b> An id the caller cannot see and an id with no completed history are both
 * absent. Reporting "no history" while omitting the invisible ones would let a caller subtract one
 * set from the other and learn that a UUID names somebody's private exercise — the existence oracle
 * {@code ExerciseVisibility} exists to close.
 */
public record LastValuesResponse(List<ExerciseLastValues> items) {}
