package com.reprise.exercise.catalog;

import java.util.List;

import com.reprise.exercise.ExerciseKind;

/** One normalised catalogue entry, independent of the upstream feed format. */
public record CatalogEntry(
    String externalId,
    String name,
    String force,
    String level,
    String mechanic,
    String equipment,
    String category,
    ExerciseKind kind,
    List<String> primaryMuscles,
    List<String> secondaryMuscles,
    List<String> instructions,
    List<String> imagePaths,
    String licenseCode,
    String licenseAuthor,
    String sourceUrl) {}
