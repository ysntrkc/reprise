package com.reprise.export;

import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import com.reprise.exception.InvalidRequestException;
import com.reprise.exercise.ExerciseVisibility;
import com.reprise.export.writer.CsvEncoder;
import com.reprise.export.writer.FlatJsonRenderer;
import com.reprise.session.SessionHistoryReader;
import com.reprise.symptom.SymptomExportEntry;
import com.reprise.symptom.SymptomExportIssue;
import com.reprise.symptom.SymptomReader;

import lombok.RequiredArgsConstructor;

/** Reads and renders one caller's symptoms for export. */
@Service
@RequiredArgsConstructor
public class SymptomExportService {

  private final SymptomReader symptomReader;
  private final SessionHistoryReader sessionHistoryReader;
  private final ExerciseVisibility exerciseVisibility;
  private final CsvEncoder csvEncoder;
  private final FlatJsonRenderer jsonRenderer;

  public List<SymptomExportRow> rows(UUID userId, LocalDate from, LocalDate to) {
    List<SymptomExportEntry> entries = symptomReader.exportEntries(userId, from, to);
    List<SymptomExportIssue> issuesList = symptomReader.exportIssues(userId);
    Map<UUID, SymptomExportIssue> issues =
        issuesList.stream().collect(Collectors.toMap(SymptomExportIssue::id, Function.identity()));

    Set<UUID> sessionIds =
        entries.stream()
            .map(SymptomExportEntry::relatedSessionId)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
    Set<UUID> exerciseIds =
        entries.stream()
            .map(SymptomExportEntry::relatedExerciseId)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());

    Map<UUID, LocalDate> sessionDates =
        sessionHistoryReader.performedOnIncludingDeleted(userId, sessionIds);
    Map<UUID, String> exerciseNames = exerciseVisibility.namesIncludingDeleted(userId, exerciseIds);

    return entries.stream()
        .map(entry -> toRow(entry, issues, sessionDates, exerciseNames))
        .toList();
  }

  byte[] generateFlat(UUID userId, ExportFormat format, LocalDate from, LocalDate to) {
    List<SymptomExportRow> rows = rows(userId, from, to);
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    Runnable action =
        switch (format) {
          case CSV -> () -> csvEncoder.write(rows, List.of(SymptomColumn.values()), out);
          case JSON -> () -> jsonRenderer.writeSymptoms(rows, out);
          case PDF ->
              () -> {
                throw new InvalidRequestException("PDF is not a flat export format");
              };
        };
    action.run();
    return out.toByteArray();
  }

  private static SymptomExportRow toRow(
      SymptomExportEntry entry,
      Map<UUID, SymptomExportIssue> issues,
      Map<UUID, LocalDate> sessionDates,
      Map<UUID, String> names) {
    SymptomExportIssue issue = entry.issueId() == null ? null : issues.get(entry.issueId());
    String issueTitle = issue == null ? "" : issue.title();
    String issueBodyRegion = issue == null ? null : issue.bodyRegion();
    LocalDate issueOpenedOn = issue == null ? null : issue.openedOn();
    LocalDate issueResolvedOn = issue == null ? null : issue.resolvedOn();
    LocalDate sessionPerformedOn =
        entry.relatedSessionId() == null ? null : sessionDates.get(entry.relatedSessionId());
    return new SymptomExportRow(
        entry.occurredOn(),
        entry.bodyRegion(),
        entry.severity(),
        entry.description(),
        issueTitle,
        issueBodyRegion,
        issueStatus(entry, issue),
        issueOpenedOn,
        issueResolvedOn,
        sessionPerformedOn,
        exerciseName(entry, names),
        entry.relatedSessionId(),
        entry.relatedExerciseId(),
        entry.customExerciseName(),
        entry.issueId());
  }

  private static String issueStatus(SymptomExportEntry entry, SymptomExportIssue issue) {
    if (entry.issueId() == null) {
      return "";
    }
    if (issue == null) {
      return "DELETED";
    }
    return issue.resolvedOn() == null ? "OPEN" : "RESOLVED";
  }

  private static String exerciseName(SymptomExportEntry entry, Map<UUID, String> names) {
    if (entry.customExerciseName() != null) {
      return entry.customExerciseName();
    }
    return entry.relatedExerciseId() == null
        ? ""
        : names.getOrDefault(entry.relatedExerciseId(), "");
  }
}
