package com.reprise.export.report;

import static com.reprise.analytics.MetricType.TOP_SET_WEIGHT;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import com.reprise.analytics.ProgressionService;
import com.reprise.analytics.dto.response.ProgressionResponse;
import com.reprise.analytics.metric.TotalVolumeMetric;
import com.reprise.exercise.ExerciseVisibility;
import com.reprise.export.report.SessionReportModel.ExerciseTable;
import com.reprise.export.report.SessionReportModel.Header;
import com.reprise.export.report.SessionReportModel.VolumeSummary;
import com.reprise.export.report.SessionReportModel.WeekCount;
import com.reprise.session.SessionReader;
import com.reprise.session.dto.response.SessionExportRow;
import com.reprise.session.dto.response.SetEntry;

import lombok.RequiredArgsConstructor;

/**
 * Assembles the four bounded sections of the training report from session rows and analytics.
 *
 * <p>A free-text-only session exercise has no exercise id. It still contributes to session
 * frequency and volume, but cannot have a progression table because {@link ProgressionService} is
 * keyed by exercise id.
 *
 * <p><b>An exercise the caller may no longer reference is dropped from section 4 the same way, and
 * that is not cosmetic.</b> {@code exportRows} joins the catalogue without a tombstone filter, so a
 * soft-deleted exercise keeps a non-null id in the rows, while {@code ExerciseVisibility} does
 * filter tombstones — so asking {@link ProgressionService} about one throws {@code
 * ResourceNotFoundException} and would fail the whole report over a single deleted row. The
 * visibility check therefore runs before the cap, over the qualifying ids only, so the twenty kept
 * and the count reported as truncated both mean tables that can actually be built. The exercise's
 * sessions still count towards frequency and its sets towards volume: the history happened. Giving
 * a deleted exercise its progression table back needs a history-aware analytics path, which is a
 * change to {@code com.reprise.analytics}, not to this report.
 */
@Service
@RequiredArgsConstructor
class SessionReportService {

  private static final int MAX_EXERCISES = 20;
  private static final Comparator<ExerciseHistory> EXERCISE_ORDER =
      Comparator.comparingInt(ExerciseHistory::sessionCount)
          .reversed()
          .thenComparing(ExerciseHistory::name)
          .thenComparing(ExerciseHistory::id);

  private final SessionReader sessions;
  private final ProgressionService progression;
  private final ExerciseVisibility visibility;
  private final TotalVolumeMetric totalVolume;
  private final Clock clock;

  SessionReportModel report(UUID userId, String subject, LocalDate from, LocalDate to) {
    List<SessionExportRow> rows = sessions.exportRows(userId, from, to);
    Map<UUID, LocalDate> sessionDates = sessionDates(rows);
    List<ExerciseHistory> qualifying = qualifyingExercises(userId, rows);
    Integer truncatedFrom = qualifying.size() > MAX_EXERCISES ? qualifying.size() : null;
    Header header =
        new Header(from, to, clock.instant(), subject, sessionDates.size(), truncatedFrom);
    return new SessionReportModel(
        header,
        frequencyOf(sessionDates),
        volumeOf(sessions.eligibleSets(userId, null, from, to)),
        exerciseTables(userId, from, to, qualifying));
  }

  private Map<UUID, LocalDate> sessionDates(List<SessionExportRow> rows) {
    return rows.stream()
        .collect(
            Collectors.toMap(
                SessionExportRow::sessionId,
                SessionExportRow::performedOn,
                (first, ignored) -> first,
                LinkedHashMap::new));
  }

  private List<WeekCount> frequencyOf(Map<UUID, LocalDate> sessionDates) {
    Map<LocalDate, Long> byWeek =
        sessionDates.values().stream()
            .collect(Collectors.groupingBy(this::weekStart, TreeMap::new, Collectors.counting()));
    return byWeek.entrySet().stream()
        .map(entry -> new WeekCount(entry.getKey(), entry.getValue().intValue()))
        .toList();
  }

  private LocalDate weekStart(LocalDate date) {
    return date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
  }

  private VolumeSummary volumeOf(List<SetEntry> sets) {
    Map<UUID, List<SetEntry>> bySession =
        sets.stream()
            .collect(
                Collectors.groupingBy(
                    SetEntry::sessionId, LinkedHashMap::new, Collectors.toList()));
    BigDecimal sum = BigDecimal.ZERO;
    int sessionsCounted = 0;
    for (List<SetEntry> sessionSets : bySession.values()) {
      var value = totalVolume.valueFor(sessionSets);
      if (value.isPresent()) {
        sum = sum.add(value.orElseThrow());
        sessionsCounted++;
      }
    }
    return new VolumeSummary(sum, sessionsCounted);
  }

  private List<ExerciseHistory> qualifyingExercises(UUID userId, List<SessionExportRow> rows) {
    Map<UUID, ExerciseHistory> byExercise = new LinkedHashMap<>();
    for (SessionExportRow row : rows) {
      if (row.exerciseId() == null) {
        continue;
      }
      ExerciseHistory history =
          byExercise.computeIfAbsent(
              row.exerciseId(), id -> new ExerciseHistory(id, row.exerciseName(), new HashSet<>()));
      history.sessionIds().add(row.sessionId());
    }
    List<ExerciseHistory> trained =
        byExercise.values().stream().filter(history -> history.sessionCount() >= 2).toList();
    if (trained.isEmpty()) {
      return List.of();
    }
    Set<UUID> referenceable =
        visibility.visibleIds(
            userId, trained.stream().map(ExerciseHistory::id).collect(Collectors.toSet()));
    return trained.stream()
        .filter(history -> referenceable.contains(history.id()))
        .sorted(EXERCISE_ORDER)
        .toList();
  }

  private List<ExerciseTable> exerciseTables(
      UUID userId, LocalDate from, LocalDate to, List<ExerciseHistory> qualifying) {
    List<ExerciseTable> tables = new ArrayList<>();
    qualifying.stream()
        .limit(MAX_EXERCISES)
        .forEach(history -> tables.add(exerciseTable(userId, from, to, history)));
    return tables;
  }

  private ExerciseTable exerciseTable(
      UUID userId, LocalDate from, LocalDate to, ExerciseHistory history) {
    ProgressionResponse response =
        progression.progression(userId, history.id(), TOP_SET_WEIGHT, from, to);
    return new ExerciseTable(
        history.id(),
        history.name(),
        history.sessionCount(),
        response.metric(),
        response.unit(),
        response.points(),
        response.trend());
  }

  private record ExerciseHistory(UUID id, String name, Set<UUID> sessionIds) {

    int sessionCount() {
      return sessionIds.size();
    }
  }
}
