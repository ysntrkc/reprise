package com.reprise.export.report;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.reprise.analytics.MetricType;
import com.reprise.analytics.dto.response.ProgressionPoint;
import com.reprise.analytics.dto.response.Trend;

/**
 * Everything the PDF report prints, already decided. The template renders this and computes
 * nothing: a number that appears in the document is a number assembled here, so the one test that
 * checks the report agrees with the API has a single place to point at.
 *
 * <p>Four sections in order — header, session frequency by week, volume, then one progression table
 * per exercise. The exercise list is deliberately bounded (two sessions minimum, twenty maximum);
 * {@link Header#truncatedFrom()} carries the count it was cut from, so the report can say so
 * instead of quietly showing less.
 */
public record SessionReportModel(
    Header header, List<WeekCount> frequency, VolumeSummary volume, List<ExerciseTable> exercises) {

  public SessionReportModel {
    frequency = List.copyOf(frequency);
    exercises = List.copyOf(exercises);
  }

  /** {@code truncatedFrom} is null when nothing was cut, and the qualifying count when it was. */
  /**
   * {@code subject} names the account the report is about. A report is downloaded by its own owner,
   * so it is not there to tell them something they know -- it is there for the copy they forward to
   * a physiotherapist, which otherwise says whose training it is nowhere at all.
   */
  public record Header(
      LocalDate from,
      LocalDate to,
      Instant generatedAt,
      String subject,
      int sessionCount,
      Integer truncatedFrom) {

    /**
     * The range in words, because both bounds are optional and the template does no arithmetic.
     * Interpolating the two dates directly printed "null to null" for the commonest request of all
     * -- the whole history, with no dates given.
     */
    public String range() {
      if (from == null && to == null) {
        return "All history";
      }
      if (to == null) {
        return from + " onwards";
      }
      if (from == null) {
        return "up to " + to;
      }
      return from + " to " + to;
    }
  }

  /** {@code weekStart} is the Monday of the ISO week. */
  public record WeekCount(LocalDate weekStart, int sessions) {}

  /**
   * {@code sessionsCounted} is how many sessions contributed a value, which is not the range's
   * session count: a session whose sets carry no weight-and-reps pair contributes none.
   */
  public record VolumeSummary(BigDecimal totalKg, int sessionsCounted) {}

  /** {@code name} is the row's own name, not {@code ProgressionResponse}'s — they agree. */
  public record ExerciseTable(
      UUID exerciseId,
      String name,
      int sessions,
      MetricType metric,
      String unit,
      List<ProgressionPoint> points,
      Trend trend) {

    public ExerciseTable {
      points = List.copyOf(points);
    }
  }
}
