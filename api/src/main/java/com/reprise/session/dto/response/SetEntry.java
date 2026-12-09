package com.reprise.session.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One eligible set, already joined to the session that holds it — the projection every progression
 * metric folds over.
 *
 * <p>Liveness, ownership, {@code COMPLETED} status and {@code is_completed} are guaranteed by the
 * query that produces this and are deliberately <b>not</b> represented here: a metric that could
 * re-check them could also forget to. {@code setType} is carried because the warm-up rule is the
 * one eligibility decision each metric makes for itself.
 *
 * <p>A plain record rather than the Spring Data interface projection behind it, so that a metric
 * test can construct one without a database or a mock.
 */
public record SetEntry(
    UUID exerciseId,
    UUID sessionId,
    LocalDate performedOn,
    String setType,
    Short reps,
    BigDecimal weightKg,
    boolean perSide,
    Integer durationSeconds,
    BigDecimal distanceKm,
    Short setIndex) {}
