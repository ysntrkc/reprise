package com.reprise.analytics;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import com.reprise.analytics.dto.response.TrainingSummaryResponse;
import com.reprise.analytics.dto.response.TrainingSummaryResponse.MuscleVolume;
import com.reprise.analytics.dto.response.TrainingSummaryResponse.SessionsSummary;
import com.reprise.analytics.dto.response.TrainingSummaryResponse.TopExercise;
import com.reprise.analytics.dto.response.TrainingSummaryResponse.VolumeSummary;
import com.reprise.analytics.dto.response.TrainingSummaryResponse.WeekCount;
import com.reprise.analytics.metric.SetEligibility;
import com.reprise.exercise.ExerciseMuscles;
import com.reprise.session.dto.response.SummarySet;

/**
 * Pure arithmetic over the caller's already-filtered completed sessions and live completed sets.
 */
final class TrainingSummaryCalculator {
  private static final BigDecimal HALF = new BigDecimal("0.5");
  private static final BigDecimal SEVEN = BigDecimal.valueOf(7);

  private TrainingSummaryCalculator() {}

  static TrainingSummaryResponse compute(
      LocalDate from,
      LocalDate to,
      List<LocalDate> sessionDates,
      List<SummarySet> sets,
      Map<UUID, ExerciseMuscles> muscles,
      Map<UUID, String> names) {
    int days = Math.toIntExact(ChronoUnit.DAYS.between(from, to) + 1);
    var working = sets.stream().filter(set -> SetEligibility.isWorking(set.setType())).toList();
    return new TrainingSummaryResponse(
        from,
        to,
        days,
        sessions(from, to, sessionDates, days),
        volume(working, muscles, days),
        topExercises(working, names));
  }

  private static SessionsSummary sessions(
      LocalDate from, LocalDate to, List<LocalDate> dates, int days) {
    var counts =
        dates.stream()
            .collect(
                Collectors.groupingBy(date -> date.with(DayOfWeek.MONDAY), Collectors.counting()));
    var weeks = new ArrayList<WeekCount>();
    int active = 0;
    int streak = 0;
    int longest = 0;
    for (var monday = from.with(DayOfWeek.MONDAY);
        !monday.isAfter(to.with(DayOfWeek.MONDAY));
        monday = monday.plusWeeks(1)) {
      int count = Math.toIntExact(counts.getOrDefault(monday, 0L));
      weeks.add(new WeekCount(monday, count));
      if (count > 0) {
        active++;
        streak++;
        longest = Math.max(longest, streak);
      } else {
        streak = 0;
      }
    }
    return new SessionsSummary(
        dates.size(),
        perWeek(BigDecimal.valueOf(dates.size()), days),
        active,
        weeks.size(),
        longest,
        List.copyOf(weeks));
  }

  private static VolumeSummary volume(
      List<SummarySet> working, Map<UUID, ExerciseMuscles> muscles, int days) {
    var weights = new HashMap<UUID, Map<String, BigDecimal>>();
    muscles.forEach((id, exercise) -> weights.put(id, weights(exercise)));
    var totals = new HashMap<String, BigDecimal>();
    int unattributed = 0;
    for (var set : working) {
      if ("CARDIO".equals(set.kind())) {
        continue;
      }
      var credit = weights.get(set.exerciseId());
      if (credit == null || credit.isEmpty()) {
        unattributed++;
      } else {
        credit.forEach((muscle, weight) -> totals.merge(muscle, weight, BigDecimal::add));
      }
    }
    var notTrained =
        CanonicalMuscles.NAMES.stream().filter(name -> !totals.containsKey(name)).toList();
    return new VolumeSummary(rankedMuscles(totals, days), notTrained, unattributed);
  }

  private static List<MuscleVolume> rankedMuscles(Map<String, BigDecimal> totals, int days) {
    return totals.entrySet().stream()
        .sorted(
            Map.Entry.<String, BigDecimal>comparingByValue()
                .reversed()
                .thenComparing(Map.Entry.comparingByKey()))
        .map(
            entry ->
                new MuscleVolume(
                    entry.getKey(),
                    entry.getValue().setScale(1, RoundingMode.HALF_UP),
                    perWeek(entry.getValue(), days)))
        .toList();
  }

  private static Map<String, BigDecimal> weights(ExerciseMuscles exercise) {
    var weights = new HashMap<String, BigDecimal>();
    credit(weights, exercise.secondary(), HALF);
    credit(weights, exercise.primary(), BigDecimal.ONE);
    return weights;
  }

  private static void credit(
      Map<String, BigDecimal> weights, List<String> names, BigDecimal weight) {
    for (var name : names) {
      String normalised = name.trim().toLowerCase(Locale.ROOT);
      if (!normalised.isEmpty()) {
        weights.put(normalised, weight);
      }
    }
  }

  private static List<TopExercise> topExercises(List<SummarySet> working, Map<UUID, String> names) {
    var byExercise =
        working.stream()
            .filter(set -> set.exerciseId() != null)
            .collect(Collectors.groupingBy(SummarySet::exerciseId));
    return byExercise.entrySet().stream()
        .map(
            entry ->
                new TopExercise(
                    entry.getKey(),
                    names.getOrDefault(entry.getKey(), "Unknown exercise"),
                    Math.toIntExact(
                        entry.getValue().stream().map(SummarySet::sessionId).distinct().count()),
                    entry.getValue().size()))
        .sorted(
            Comparator.comparingInt(TopExercise::workingSets)
                .reversed()
                .thenComparing(Comparator.comparingInt(TopExercise::sessions).reversed())
                .thenComparing(exercise -> exercise.exerciseId().toString()))
        .limit(10)
        .toList();
  }

  private static BigDecimal perWeek(BigDecimal total, int days) {
    // Multiply before dividing so partial weeks never introduce intermediate rounding.
    return total.multiply(SEVEN).divide(BigDecimal.valueOf(days), 1, RoundingMode.HALF_UP);
  }
}
