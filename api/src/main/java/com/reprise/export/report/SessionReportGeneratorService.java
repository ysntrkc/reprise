package com.reprise.export.report;

import java.time.LocalDate;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

/** Assembly then rendering, in one read-only transaction so the two see the same rows. */
@Service
@RequiredArgsConstructor
class SessionReportGeneratorService implements SessionReportGenerator {

  private final SessionReportService reports;
  private final PdfReportRenderer renderer;

  @Override
  @Transactional(readOnly = true)
  public byte[] generate(UUID userId, String subject, LocalDate from, LocalDate to) {
    return renderer.render(reports.report(userId, subject, from, to));
  }
}
