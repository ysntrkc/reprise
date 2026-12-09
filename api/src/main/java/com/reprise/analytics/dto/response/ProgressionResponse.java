package com.reprise.analytics.dto.response;

import java.util.List;
import java.util.UUID;

import com.reprise.analytics.MetricType;

/** The shape specified at {@code docs/reprise-api-endpoints.md}, honoured field for field. */
public record ProgressionResponse(
    UUID exerciseId,
    String exerciseName,
    MetricType metric,
    String unit,
    List<ProgressionPoint> points,
    Trend trend) {}
