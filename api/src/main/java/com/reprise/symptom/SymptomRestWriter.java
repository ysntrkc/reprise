package com.reprise.symptom;

import java.time.Clock;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.reprise.exception.BusinessRuleException;
import com.reprise.exception.InvalidRequestException;
import com.reprise.exception.ResourceNotFoundException;

import lombok.RequiredArgsConstructor;

/** Adapts the shared diary write path to the REST contract. */
@Service
@RequiredArgsConstructor
class SymptomRestWriter {

  private final SymptomService service;
  private final SymptomMapper mapper;
  private final Clock clock;

  SymptomEntryResponse create(UUID userId, CreateSymptomEntryRequest request) {
    try {
      return mapper.entryResponse(
          service.createEntry(userId, request.toPayload(), clock.instant(), null));
    } catch (UnresolvedSymptomReferenceException e) {
      throw unresolvedReference();
    }
  }

  SymptomEntryResponse patch(UUID userId, UUID id, int ifMatch, PatchSymptomEntryRequest request) {
    if (request.changesNothing()) {
      throw new InvalidRequestException("A symptom patch must set or clear at least one field");
    }
    try {
      return mapper.entryResponse(
          service.updateEntry(userId, id, ifMatch, clock.instant(), request));
    } catch (SymptomWriteRefusalException e) {
      throw missingEntry();
    } catch (UnresolvedSymptomReferenceException e) {
      throw unresolvedReference();
    }
  }

  void delete(UUID userId, UUID id, int ifMatch) {
    try {
      service.deleteEntry(userId, id, ifMatch, clock.instant(), null);
    } catch (SymptomWriteRefusalException e) {
      throw missingEntry();
    }
  }

  private static ResourceNotFoundException missingEntry() {
    return new ResourceNotFoundException("Symptom entry not found");
  }

  private static BusinessRuleException unresolvedReference() {
    return new BusinessRuleException(
        "A referenced session, exercise or issue does not exist or is not visible to this account");
  }
}
