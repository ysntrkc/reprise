package com.reprise.export.report;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import com.reprise.export.SymptomExportRow;
import com.reprise.export.SymptomExportService;
import com.reprise.export.report.SymptomReportModel.EntryLine;
import com.reprise.export.report.SymptomReportModel.Header;
import com.reprise.export.report.SymptomReportModel.IssueSection;
import com.reprise.export.report.SymptomReportModel.RegionChart;
import com.reprise.session.SessionHistoryReader;
import com.reprise.session.SessionReader;
import com.reprise.session.dto.response.SessionExportRow;

import lombok.RequiredArgsConstructor;

/**
 * Assembles the physiotherapist PDF report sections from decrypted symptom rows and session
 * history.
 */
@Service
@RequiredArgsConstructor
class SymptomReportService {

  private static final Comparator<IssueSection> ISSUE_ORDER =
      Comparator.comparing((IssueSection s) -> s.resolvedOn() != null)
          .thenComparing(IssueSection::openedOn, Comparator.nullsLast(Comparator.naturalOrder()))
          .thenComparing(IssueSection::title, String.CASE_INSENSITIVE_ORDER);

  private final SymptomExportService symptomExportService;
  private final SessionReader sessionReader;
  private final SessionHistoryReader sessionHistoryReader;
  private final Clock clock;

  public SymptomReportModel report(UUID userId, LocalDate from, LocalDate to) {
    List<SymptomExportRow> symptomRows = symptomExportService.rows(userId, from, to);
    List<SessionExportRow> sessionRows = sessionReader.exportRows(userId, from, to);

    Set<UUID> sessionIds = sessionIdsOf(symptomRows);
    Set<UUID> deletedSessionIds =
        sessionIds.isEmpty()
            ? Set.of()
            : sessionHistoryReader.deletedSessionIds(userId, sessionIds);

    List<SessionExportRow> workingSets = extractWorkingSets(sessionRows);
    Header header = new Header(from, to, clock.instant());
    List<RegionChart> charts = buildCharts(symptomRows);
    List<IssueSection> issues = buildIssues(symptomRows, from, to, deletedSessionIds, workingSets);
    List<EntryLine> standalone =
        buildStandalone(symptomRows, from, to, deletedSessionIds, workingSets);

    return new SymptomReportModel(header, charts, issues, standalone);
  }

  private static Set<UUID> sessionIdsOf(List<SymptomExportRow> symptomRows) {
    return symptomRows.stream()
        .map(SymptomExportRow::relatedSessionId)
        .filter(Objects::nonNull)
        .collect(Collectors.toSet());
  }

  private static List<SessionExportRow> extractWorkingSets(List<SessionExportRow> rows) {
    return rows.stream()
        .filter(row -> row.setId() != null)
        .filter(row -> !"WARMUP".equals(row.setType()))
        .filter(row -> Boolean.TRUE.equals(row.completed()))
        .toList();
  }

  private List<RegionChart> buildCharts(List<SymptomExportRow> rows) {
    Map<String, List<SymptomExportRow>> byRegion =
        rows.stream()
            .filter(row -> row.bodyRegion() != null)
            .collect(
                Collectors.groupingBy(
                    SymptomExportRow::bodyRegion, LinkedHashMap::new, Collectors.toList()));

    List<RegionChart> charts = new ArrayList<>();
    for (Map.Entry<String, List<SymptomExportRow>> entry : byRegion.entrySet()) {
      String regionCode = entry.getKey();
      List<SymptomExportRow> regionRows = entry.getValue();
      String label = RegionLabels.label(regionCode);
      SeverityChartGeometry geometry = SeverityChartGeometry.of(regionRows);
      charts.add(new RegionChart(label, regionRows.size(), geometry));
    }

    charts.sort(
        Comparator.comparingInt(RegionChart::entryCount)
            .reversed()
            .thenComparing(RegionChart::region));
    return charts;
  }

  private List<IssueSection> buildIssues(
      List<SymptomExportRow> rows,
      LocalDate from,
      LocalDate to,
      Set<UUID> deletedSessionIds,
      List<SessionExportRow> workingSets) {
    Map<UUID, List<SymptomExportRow>> byIssue = new LinkedHashMap<>();
    for (SymptomExportRow row : rows) {
      if (isLiveIssue(row)) {
        byIssue.computeIfAbsent(row.issueId(), id -> new ArrayList<>()).add(row);
      }
    }

    List<IssueSection> sections = new ArrayList<>();
    for (List<SymptomExportRow> issueRows : byIssue.values()) {
      sections.add(toIssueSection(issueRows, from, to, deletedSessionIds, workingSets));
    }
    sections.sort(ISSUE_ORDER);
    return sections;
  }

  private IssueSection toIssueSection(
      List<SymptomExportRow> issueRows,
      LocalDate from,
      LocalDate to,
      Set<UUID> deletedSessionIds,
      List<SessionExportRow> workingSets) {
    SymptomExportRow first = issueRows.getFirst();
    String title = first.issueTitle() == null ? "" : first.issueTitle();
    String rawRegion =
        first.issueBodyRegion() != null ? first.issueBodyRegion() : first.bodyRegion();
    String region = RegionLabels.label(rawRegion);
    LocalDate openedOn = first.issueOpenedOn();
    LocalDate resolvedOn = first.issueResolvedOn();
    List<EntryLine> lines =
        issueRows.stream()
            .map(r -> toEntryLine(r, from, to, deletedSessionIds, workingSets))
            .toList();
    return new IssueSection(title, region, openedOn, resolvedOn, lines);
  }

  private List<EntryLine> buildStandalone(
      List<SymptomExportRow> rows,
      LocalDate from,
      LocalDate to,
      Set<UUID> deletedSessionIds,
      List<SessionExportRow> workingSets) {
    return rows.stream()
        .filter(r -> r.issueId() == null || "DELETED".equals(r.issueStatus()))
        .map(r -> toEntryLine(r, from, to, deletedSessionIds, workingSets))
        .toList();
  }

  private EntryLine toEntryLine(
      SymptomExportRow row,
      LocalDate from,
      LocalDate to,
      Set<UUID> deletedSessionIds,
      List<SessionExportRow> workingSets) {
    String trainingContext =
        TrainingContextFormatter.format(row, from, to, deletedSessionIds, workingSets);
    String description = row.description() == null ? "" : row.description();
    return new EntryLine(
        row.occurredOn(),
        row.severity(),
        RegionLabels.label(row.bodyRegion()),
        description,
        trainingContext);
  }

  private static boolean isLiveIssue(SymptomExportRow row) {
    return row.issueId() != null && !"DELETED".equals(row.issueStatus());
  }
}
