package com.reprise.analytics.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Training frequency and muscle volume over an inclusive calendar-date range. */
public record TrainingSummaryResponse(
    LocalDate from,
    LocalDate to,
    int days,
    SessionsSummary sessions,
    VolumeSummary volume,
    List<TopExercise> topExercises) {

  public record SessionsSummary(
      int completed,
      BigDecimal perWeek,
      int activeWeeks,
      int totalWeeks,
      int longestWeekStreak,
      List<WeekCount> weeks) {}

  public record WeekCount(LocalDate weekStart, int sessions) {}

  public record VolumeSummary(
      List<MuscleVolume> muscles, List<String> notTrained, int unattributedSets) {}

  public record MuscleVolume(String muscle, BigDecimal hardSets, BigDecimal setsPerWeek) {}

  public record TopExercise(UUID exerciseId, String exerciseName, int sessions, int workingSets) {}
}
