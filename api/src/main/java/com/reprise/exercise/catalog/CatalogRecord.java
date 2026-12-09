package com.reprise.exercise.catalog;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * One entry of the free-exercise-db feed, named as that feed names things.
 *
 * <p>Deliberately not the entity: the upstream shape is somebody else's decision and may change
 * without warning, and this record is where that change is absorbed.
 *
 * <p>Unknown properties are ignored so that a new upstream field is not an outage.
 *
 * <p>Public because {@code CatalogImportService}, which turns these into rows, lives in {@code
 * com.reprise.exercise} — one package up — and package-private access does not reach across that
 * boundary in either direction. The job that reads the feed is in this package; it is the write
 * side that is not.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record CatalogRecord(
    String id,
    String name,
    String force,
    String level,
    String mechanic,
    String equipment,
    String category,
    List<String> primaryMuscles,
    List<String> secondaryMuscles,
    List<String> instructions,
    List<String> images) {}
