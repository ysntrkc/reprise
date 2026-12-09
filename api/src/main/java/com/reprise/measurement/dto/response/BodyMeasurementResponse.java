package com.reprise.measurement.dto.response;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record BodyMeasurementResponse(
    UUID id,
    LocalDate measuredOn,
    BigDecimal weightKg,
    BigDecimal bodyFatPercent,
    BigDecimal waistCm,
    BigDecimal chestCm,
    BigDecimal hipCm,
    BigDecimal armCm,
    BigDecimal thighCm,
    BigDecimal neckCm,
    String note,
    Integer version,
    Instant updatedAt) {}
