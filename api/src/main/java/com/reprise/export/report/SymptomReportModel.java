package com.reprise.export.report;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Everything the physiotherapist symptom PDF prints, already decided. The template renders this and
 * computes nothing.
 */
public record SymptomReportModel(
    Header header,
    List<RegionChart> charts,
    List<IssueSection> issues,
    List<EntryLine> standalone) {

  public SymptomReportModel {
    charts = List.copyOf(charts);
    issues = List.copyOf(issues);
    standalone = List.copyOf(standalone);
  }

  public record Header(LocalDate from, LocalDate to, Instant generatedAt) {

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

  public record RegionChart(String region, int entryCount, SeverityChartGeometry geometry) {}

  public record IssueSection(
      String title,
      String region,
      LocalDate openedOn,
      LocalDate resolvedOn,
      List<EntryLine> entries) {

    public IssueSection {
      entries = List.copyOf(entries);
    }
  }

  public record EntryLine(
      LocalDate occurredOn,
      short severity,
      String region,
      String description,
      String trainingContext) {}
}
