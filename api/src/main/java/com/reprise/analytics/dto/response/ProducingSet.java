package com.reprise.analytics.dto.response;

import java.math.BigDecimal;

/**
 * The set a record came from. An estimate of 142.5 kg from 100 × 10 is a different claim from the
 * same number from 140 × 1, and a record that cannot say which cannot be argued with.
 *
 * <p>Null on {@code MAX_VOLUME}, whose record is a session rather than a set.
 */
public record ProducingSet(
    Short reps,
    BigDecimal weightKg,
    boolean perSide,
    Integer durationSeconds,
    BigDecimal distanceKm) {}
