package com.reprise.export;

import java.util.function.Function;

/** The ordered column set of a symptom flat export. */
public enum SymptomColumn implements ColumnDefinition<SymptomExportRow> {
  OCCURRED_ON("occurred_on", row -> text(row.occurredOn())),
  BODY_REGION("body_region", SymptomExportRow::bodyRegion),
  SEVERITY("severity", row -> text(row.severity())),
  DESCRIPTION("description", SymptomExportRow::description),
  ISSUE_TITLE("issue_title", SymptomExportRow::issueTitle),
  ISSUE_STATUS("issue_status", SymptomExportRow::issueStatus),
  ISSUE_OPENED_ON("issue_opened_on", row -> text(row.issueOpenedOn())),
  ISSUE_RESOLVED_ON("issue_resolved_on", row -> text(row.issueResolvedOn())),
  SESSION_PERFORMED_ON("session_performed_on", row -> text(row.sessionPerformedOn())),
  EXERCISE_NAME("exercise_name", SymptomExportRow::exerciseName);

  private final String header;
  private final Function<SymptomExportRow, String> extractor;

  SymptomColumn(String header, Function<SymptomExportRow, String> extractor) {
    this.header = header;
    this.extractor = extractor;
  }

  @Override
  public String header() {
    return header;
  }

  @Override
  public String read(SymptomExportRow row) {
    String value = extractor.apply(row);
    return value == null ? "" : value;
  }

  private static String text(Object value) {
    return value == null ? null : value.toString();
  }
}
