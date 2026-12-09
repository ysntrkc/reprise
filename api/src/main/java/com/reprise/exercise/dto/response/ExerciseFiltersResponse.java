package com.reprise.exercise.dto.response;

import java.util.List;

/**
 * The values a client may filter the catalogue by, for building a menu.
 *
 * <p>Catalogue values only. A user's own exercises are deliberately absent: this answer is shared
 * between callers, so a value that came from one user's row would be shown to every other one.
 */
public record ExerciseFiltersResponse(
    List<String> equipment, List<String> muscles, List<String> categories) {}
