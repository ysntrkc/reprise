package com.reprise.routine.dto.response;

import java.time.Instant;
import java.util.UUID;

/**
 * One row of the routine list.
 *
 * <p>Carries {@code exerciseCount} rather than the exercises themselves: a list page of fifty
 * routines carrying every child would be the whole table, and the count is what a list screen
 * shows. The count comes from a query over the page, not from a field on the row, so nothing here
 * can be mapped from {@code Routine} alone.
 *
 * <p>Built by {@code RoutineMapper.toSummary(Routine, int)}, which is handed that count, and
 * returned a page at a time by {@code RoutineService.list}. The record was declared one task ahead
 * of the listing that fills it, alongside the create half, because the two halves of the contract
 * were designed together.
 */
public record RoutineSummaryResponse(
    UUID id,
    String name,
    UUID placeId,
    boolean archived,
    int exerciseCount,
    int version,
    Instant updatedAt) {}
