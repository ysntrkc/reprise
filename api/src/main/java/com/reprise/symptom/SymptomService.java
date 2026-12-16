package com.reprise.symptom;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.common.dto.CursorPage;
import com.reprise.common.dto.CursorRequest;
import com.reprise.common.util.CursorCodec;
import com.reprise.common.util.CursorCodec.Position;
import com.reprise.exception.BusinessRuleException;
import com.reprise.exception.FieldViolationException;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.exception.VersionConflictException;
import com.reprise.sync.ConflictReason;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
@Transactional(
    noRollbackFor = {
      FieldViolationException.class,
      UnresolvedSymptomReferenceException.class,
      SymptomWriteRefusalException.class,
      VersionConflictException.class
    })
class SymptomService implements SymptomReader {

  private final SymptomEntryRepository entries;
  private final SymptomIssueRepository issues;
  private final SymptomReferenceResolver references;
  private final SymptomValidation validation;
  private final Clock clock;
  private final SymptomMapper mapper;

  /** Spec §3.4 alone, for a caller that must refuse MALFORMED before resolving references. */
  void validateEntry(SymptomEntryPayload payload) {
    validation.entry(payload);
  }

  void validateIssue(SymptomIssuePayload payload) {
    validation.issue(payload);
  }

  static final String UNRESOLVED_REFERENCE =
      "A referenced session, exercise or issue does not exist or is not visible to this account";

  /**
   * The REST create (spec §5.4). A refused reference becomes a 422 that does not say which of the
   * three failed or whether it exists for someone else (R4); a repeated id reaches the global
   * handler as a unique violation and answers 409 (R5).
   */
  SymptomEntryResponse create(UUID userId, CreateSymptomEntryRequest request) {
    try {
      return mapper.entryResponse(createEntry(userId, request.toPayload(), clock.instant()));
    } catch (UnresolvedSymptomReferenceException e) {
      throw new BusinessRuleException(UNRESOLVED_REFERENCE);
    }
  }

  SymptomEntry createEntry(UUID userId, SymptomEntryPayload payload, Instant clientUpdatedAt) {
    return createEntry(userId, payload, clientUpdatedAt, null);
  }

  SymptomEntry createEntry(
      UUID userId, SymptomEntryPayload payload, Instant clientUpdatedAt, UUID mutationId) {
    validation.entry(payload);
    requireReferences(userId, payload);
    SymptomEntry row = new SymptomEntry();
    row.setId(payload.id());
    row.setUserId(userId);
    applyEntry(row, payload, clientUpdatedAt);
    return saveEntry(row, mutationId);
  }

  SymptomEntry updateEntry(
      UUID userId, UUID id, int ifMatch, SymptomEntryPayload payload, Instant clientUpdatedAt) {
    return updateEntry(userId, id, ifMatch, payload, clientUpdatedAt, null);
  }

  SymptomEntry updateEntry(
      UUID userId,
      UUID id,
      int ifMatch,
      SymptomEntryPayload payload,
      Instant clientUpdatedAt,
      UUID mutationId) {
    SymptomEntry row = requireEntry(userId, id);
    requireVersion(row.getVersion(), ifMatch);
    validation.entry(payload);
    requireReferences(userId, payload);
    applyEntry(row, payload, clientUpdatedAt);
    return saveEntry(row, mutationId);
  }

  void deleteEntry(UUID userId, UUID id, int ifMatch, Instant clientUpdatedAt) {
    deleteEntry(userId, id, ifMatch, clientUpdatedAt, null);
  }

  void deleteEntry(UUID userId, UUID id, int ifMatch, Instant clientUpdatedAt, UUID mutationId) {
    SymptomEntry row = requireEntry(userId, id);
    requireVersion(row.getVersion(), ifMatch);
    row.setDeletedAt(clock.instant());
    row.setClientUpdatedAt(clientUpdatedAt);
    saveEntry(row, mutationId);
  }

  SymptomIssue createIssue(UUID userId, SymptomIssuePayload payload, Instant clientUpdatedAt) {
    return createIssue(userId, payload, clientUpdatedAt, null);
  }

  SymptomIssue createIssue(
      UUID userId, SymptomIssuePayload payload, Instant clientUpdatedAt, UUID mutationId) {
    validation.issue(payload);
    SymptomIssue row = new SymptomIssue();
    row.setId(payload.id());
    row.setUserId(userId);
    applyIssue(row, payload, clientUpdatedAt);
    return saveIssue(row, mutationId);
  }

  SymptomIssue updateIssue(
      UUID userId, UUID id, int ifMatch, SymptomIssuePayload payload, Instant clientUpdatedAt) {
    return updateIssue(userId, id, ifMatch, payload, clientUpdatedAt, null);
  }

  SymptomIssue updateIssue(
      UUID userId,
      UUID id,
      int ifMatch,
      SymptomIssuePayload payload,
      Instant clientUpdatedAt,
      UUID mutationId) {
    SymptomIssue row = requireIssue(userId, id);
    requireVersion(row.getVersion(), ifMatch);
    validation.issue(payload);
    applyIssue(row, payload, clientUpdatedAt);
    return saveIssue(row, mutationId);
  }

  void deleteIssue(UUID userId, UUID id, int ifMatch, Instant clientUpdatedAt) {
    deleteIssue(userId, id, ifMatch, clientUpdatedAt, null);
  }

  void deleteIssue(UUID userId, UUID id, int ifMatch, Instant clientUpdatedAt, UUID mutationId) {
    SymptomIssue row = requireIssue(userId, id);
    requireVersion(row.getVersion(), ifMatch);
    row.setDeletedAt(clock.instant());
    row.setClientUpdatedAt(clientUpdatedAt);
    saveIssue(row, mutationId);
  }

  private SymptomEntry saveEntry(SymptomEntry row, UUID mutationId) {
    Integer versionBefore = row.getVersion();
    SymptomEntry saved = entries.saveAndFlush(row);
    entries.recordClientStamp(saved, versionBefore, mutationId);
    return saved;
  }

  private SymptomIssue saveIssue(SymptomIssue row, UUID mutationId) {
    Integer versionBefore = row.getVersion();
    SymptomIssue saved = issues.saveAndFlush(row);
    issues.recordClientStamp(saved, versionBefore, mutationId);
    return saved;
  }

  @Override
  @Transactional(readOnly = true)
  public List<SymptomExportEntry> exportEntries(UUID userId, LocalDate from, LocalDate to) {
    return entries.findExportEntries(userId, from, to).stream().map(mapper::exportEntry).toList();
  }

  @Override
  @Transactional(readOnly = true)
  public List<SymptomExportIssue> exportIssues(UUID userId) {
    return issues.findExportIssues(userId).stream().map(mapper::exportIssue).toList();
  }

  @Transactional(readOnly = true)
  CursorPage<SymptomEntryResponse> listEntries(
      UUID userId,
      LocalDate from,
      LocalDate to,
      String bodyRegion,
      Short minSeverity,
      String cursor,
      int requestedLimit) {
    int limit = new CursorRequest(cursor, requestedLimit).limit();
    Position after = cursor == null ? null : CursorCodec.decode(cursor);
    List<SymptomEntry> fetched =
        entries.findPage(
            userId,
            from,
            to,
            bodyRegion,
            minSeverity,
            after != null,
            after == null ? null : after.date(),
            after == null ? null : after.id(),
            PageRequest.of(0, limit + 1));
    CursorPage<SymptomEntry> page =
        CursorPage.of(fetched, limit, e -> new Position(e.getOccurredOn(), e.getId()));
    return page.map(mapper::entryResponse);
  }

  @Transactional(readOnly = true)
  SymptomEntryResponse getEntry(UUID userId, UUID id) {
    return entries
        .findByIdAndUserId(id, userId)
        .filter(row -> !row.isDeleted())
        .map(mapper::entryResponse)
        .orElseThrow(() -> new ResourceNotFoundException("Symptom entry not found"));
  }

  @Transactional(readOnly = true)
  CursorPage<SymptomIssueResponse> listIssues(UUID userId, String cursor, int requestedLimit) {
    int limit = new CursorRequest(cursor, requestedLimit).limit();
    Position after = cursor == null ? null : CursorCodec.decode(cursor);
    List<SymptomIssue> fetched =
        issues.findPage(
            userId,
            after != null,
            after == null ? null : after.date(),
            after == null ? null : after.id(),
            PageRequest.of(0, limit + 1));
    CursorPage<SymptomIssue> page =
        CursorPage.of(fetched, limit, i -> new Position(i.getOpenedOn(), i.getId()));
    return page.map(mapper::issueResponse);
  }

  private void requireReferences(UUID userId, SymptomEntryPayload payload) {
    if (!references.resolves(
        userId, payload.relatedSessionId(), payload.relatedExerciseId(), payload.issueId())) {
      throw new UnresolvedSymptomReferenceException();
    }
  }

  private SymptomEntry requireEntry(UUID userId, UUID id) {
    SymptomEntry row = entries.findByIdAndUserId(id, userId).orElse(null);
    if (row == null) {
      throw new SymptomWriteRefusalException(targetReason(entries.ownerMatches(userId, id)), null);
    }
    if (row.isDeleted()) {
      throw new SymptomWriteRefusalException(ConflictReason.DELETED, row.getVersion());
    }
    return row;
  }

  private SymptomIssue requireIssue(UUID userId, UUID id) {
    SymptomIssue row = issues.findByIdAndUserId(id, userId).orElse(null);
    if (row == null) {
      throw new SymptomWriteRefusalException(targetReason(issues.ownerMatches(userId, id)), null);
    }
    if (row.isDeleted()) {
      throw new SymptomWriteRefusalException(ConflictReason.DELETED, row.getVersion());
    }
    return row;
  }

  private static ConflictReason targetReason(java.util.Optional<Boolean> ownerMatches) {
    return ownerMatches.isPresent() ? ConflictReason.FORBIDDEN : ConflictReason.NOT_FOUND;
  }

  private static void requireVersion(Integer current, int supplied) {
    if (!Objects.equals(current, supplied)) {
      throw new VersionConflictException("Symptom version changed", current);
    }
  }

  private static void applyEntry(
      SymptomEntry row, SymptomEntryPayload payload, Instant clientUpdatedAt) {
    row.setOccurredOn(payload.occurredOn());
    row.setBodyRegion(payload.bodyRegion());
    row.setSeverity(payload.severity());
    row.setDescription(payload.description());
    row.setRelatedSessionId(payload.relatedSessionId());
    row.setRelatedExerciseId(payload.relatedExerciseId());
    row.setCustomExerciseName(payload.customExerciseName());
    row.setIssueId(payload.issueId());
    row.setClientUpdatedAt(clientUpdatedAt);
  }

  private static void applyIssue(
      SymptomIssue row, SymptomIssuePayload payload, Instant clientUpdatedAt) {
    row.setTitle(payload.title());
    row.setBodyRegion(payload.bodyRegion());
    row.setOpenedOn(payload.openedOn());
    row.setResolvedOn(payload.resolvedOn());
    row.setClientUpdatedAt(clientUpdatedAt);
  }
}
