package com.reprise.export.report;

import java.time.LocalDate;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

/**
 * Assembly then rendering inside one read-only transaction. It is not a snapshot: under
 * PostgreSQL's default READ COMMITTED each query sees what was committed when it ran, so an edit
 * committed between the symptom read and the session read can appear in one and not the other.
 */
@Service
@RequiredArgsConstructor
class SymptomReportGeneratorService implements SymptomReportGenerator {

  private final SymptomReportService reports;
  private final PdfReportRenderer renderer;

  @Override
  @Transactional(readOnly = true)
  public byte[] generate(UUID userId, LocalDate from, LocalDate to) {
    return renderer.render(reports.report(userId, from, to));
  }
}
