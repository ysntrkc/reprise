package com.reprise.exercise.dto.response;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One exercise an uploaded name might mean, with how sure the catalogue is.
 *
 * <p>{@code confidence} is {@code word_similarity}'s own return value, not a score computed on top
 * of it: the matching and the number that describes it come from the same place, so a suggestion
 * cannot claim a confidence the query did not earn.
 */
public record ExerciseSuggestion(UUID exerciseId, String name, BigDecimal confidence) {}
