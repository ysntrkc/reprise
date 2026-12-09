package com.reprise.analytics.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/** One session's value. {@code changePercent} is null on the first point of a series. */
public record ProgressionPoint(
    LocalDate date, BigDecimal value, UUID sessionId, BigDecimal changePercent) {}
