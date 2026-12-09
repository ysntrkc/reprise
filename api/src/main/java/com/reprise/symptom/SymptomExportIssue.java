package com.reprise.symptom;

import java.time.LocalDate;
import java.util.UUID;

/** One decrypted symptom issue projected for export. */
public record SymptomExportIssue(
    UUID id, String title, String bodyRegion, LocalDate openedOn, LocalDate resolvedOn) {}
