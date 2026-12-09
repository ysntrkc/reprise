package com.reprise.export.report;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Generates the session PDF report. It stays separate from the flat CSV encoder and the nested
 * session JSON renderer because it consumes analytics as well as exported rows.
 */
public interface SessionReportGenerator {

  /**
   * Both bounds are nullable and inclusive; a null bound means unbounded on that side.
   *
   * <p>{@code subject} is what the header prints to say whose training this is. It is passed in
   * rather than looked up: the caller is holding the authenticated principal already, and a report
   * package that reached into {@code com.reprise.user} for a display string would owe that package
   * a port for it. A null subject prints no account row.
   */
  byte[] generate(UUID userId, String subject, LocalDate from, LocalDate to);
}
