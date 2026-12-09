package com.reprise.symptom;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Published read access to one user's symptom diary for export.
 *
 * <p>Decrypts and maps entries and issues to unmodifiable records inside the transaction. Every
 * query takes {@code userId}.
 */
public interface SymptomReader {

  /**
   * Non-deleted entries of this user dated within [from, to], decrypted, oldest first.
   *
   * <p>Both {@code from} and {@code to} are inclusive and optional; null means unbounded.
   */
  List<SymptomExportEntry> exportEntries(UUID userId, LocalDate from, LocalDate to);

  /** Every non-deleted issue of this user, decrypted, oldest openedOn first. */
  List<SymptomExportIssue> exportIssues(UUID userId);
}
