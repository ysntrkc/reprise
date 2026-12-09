package com.reprise.measurement.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;

/** One body-measurement row projected for export. */
public record MeasurementExportRow(
    LocalDate measuredOn,
    BigDecimal weightKg,
    BigDecimal bodyFatPercent,
    BigDecimal waistCm,
    BigDecimal chestCm,
    BigDecimal hipCm,
    BigDecimal armCm,
    BigDecimal thighCm,
    BigDecimal neckCm,
    String note) {}
