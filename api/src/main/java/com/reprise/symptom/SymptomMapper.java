package com.reprise.symptom;

import org.mapstruct.Mapper;
import org.mapstruct.ReportingPolicy;

/**
 * Maps decrypted symptom entities to their change-feed payloads, REST responses and export
 * projections. The entities already hold plaintext: decryption is the JPA converter's, on load.
 */
@Mapper(componentModel = "spring", unmappedTargetPolicy = ReportingPolicy.ERROR)
interface SymptomMapper {

  SymptomIssuePayload issue(SymptomIssue issue);

  SymptomEntryPayload entry(SymptomEntry entry);

  SymptomEntryResponse entryResponse(SymptomEntry entry);

  SymptomIssueResponse issueResponse(SymptomIssue issue);

  SymptomExportEntry exportEntry(SymptomEntry entry);

  SymptomExportIssue exportIssue(SymptomIssue issue);
}
