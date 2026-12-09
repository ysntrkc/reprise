package com.reprise.measurement.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record MeasurementSeriesResponse(String field, String unit, List<Point> points) {

  public record Point(LocalDate date, BigDecimal value) {}
}
