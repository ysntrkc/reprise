package com.reprise.session.dto.response;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.reprise.session.SessionStatus;

/**
 * One row of the session history list.
 *
 * <p>Carries no nested exercises or sets: loading three levels for every row of a page is work no
 * list view needs — the same reasoning {@code RoutineSummaryResponse} gives for dropping a
 * routine's own children from its list row. {@code exerciseCount} plays the same role {@code
 * RoutineSummaryResponse.exerciseCount} does there: it is counted over the whole page in one query
 * by {@code SessionPageReader.list}, not read off any single session, so nothing here can be mapped
 * from {@link com.reprise.session.WorkoutSession} alone.
 *
 * <p>Built by {@code SessionMapper.toSummary(WorkoutSession, int)}, and returned a page at a time
 * by {@code WorkoutSessionService.list}.
 */
public record WorkoutSessionSummary(
    UUID id,
    LocalDate performedOn,
    UUID placeId,
    SessionStatus status,
    int exerciseCount,
    int version,
    Instant updatedAt) {}
