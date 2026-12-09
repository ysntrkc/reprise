package com.reprise.export.report;

import java.time.LocalDate;
import java.util.UUID;

/** Generates the physiotherapist symptom PDF report. */
public interface SymptomReportGenerator {

  /** Both bounds are nullable and inclusive; a null bound means unbounded on that side. */
  byte[] generate(UUID userId, LocalDate from, LocalDate to);
}
