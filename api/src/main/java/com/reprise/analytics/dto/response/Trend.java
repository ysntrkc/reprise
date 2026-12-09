package com.reprise.analytics.dto.response;

import java.math.BigDecimal;

/**
 * First point against last. {@code direction} is {@code UP}, {@code DOWN} or {@code FLAT}.
 *
 * <p>The server reports the numbers and offers no interpretation, which is the line {@code
 * docs/reprise-api-endpoints.md} already draws for this endpoint.
 */
public record Trend(String direction, BigDecimal totalChange, BigDecimal totalChangePercent) {}
