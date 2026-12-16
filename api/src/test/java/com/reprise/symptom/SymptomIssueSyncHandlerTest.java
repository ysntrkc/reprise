package com.reprise.symptom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import com.reprise.common.util.UuidV7;
import com.reprise.exception.FieldViolationException;
import com.reprise.exception.FieldViolationException.FieldViolation;
import com.reprise.exception.VersionConflictException;
import com.reprise.sync.ConflictReason;
import com.reprise.sync.Mutation;
import com.reprise.sync.MutationOutcome;
import com.reprise.sync.SyncEntityType;
import com.reprise.sync.SyncOperation;
import com.reprise.sync.SyncRecord;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class SymptomIssueSyncHandlerTest {

  private static final UUID USER = UuidV7.generate();
  private static final UUID ID = UuidV7.generate();
  private static final Instant CLIENT_TIME = Instant.parse("2026-09-20T09:00:00Z");
  private static final Instant UPDATED_AT = Instant.parse("2026-09-21T09:00:00Z");
  private static final ObjectMapper MAPPER = JsonMapper.builder().findAndAddModules().build();
  private static final SymptomMapper SYMPTOM_MAPPER = Mappers.getMapper(SymptomMapper.class);

  private final SymptomIssueRepository repository = mock(SymptomIssueRepository.class);
  private final SymptomService service = mock(SymptomService.class);
  private final SymptomIssueSyncHandler handler =
      new SymptomIssueSyncHandler(repository, service, MAPPER, SYMPTOM_MAPPER);

  @Test
  void should_declareItsType_when_asked() {
    assertThat(handler.type()).isEqualTo(SyncEntityType.SYMPTOM_ISSUE);
  }

  @Test
  void should_createIssueWithEnvelopeValues_when_baseVersionIsAbsentAndIdIsUnused() {
    // Given
    when(repository.ownerMatches(USER, ID)).thenReturn(Optional.empty());
    UUID payloadId = UuidV7.generate();

    // When
    MutationOutcome outcome = handler.apply(USER, upsert(null, payloadId));

    // Then
    assertThat(outcome).isEqualTo(MutationOutcome.applied());
    verify(service).validateIssue(argThat(p -> ID.equals(p.id()) && p.version() == null));
    verify(service)
        .createIssue(eq(USER), argThat(p -> ID.equals(p.id())), eq(CLIENT_TIME), eq(null));
  }

  @Test
  void should_bindEveryPayloadField_when_creatingIssue() {
    // Given
    when(repository.ownerMatches(USER, ID)).thenReturn(Optional.empty());
    LocalDate openedOn = LocalDate.of(2026, 9, 20);
    LocalDate resolvedOn = LocalDate.of(2026, 9, 25);
    Map<String, Object> map =
        Map.of(
            "id", UuidV7.generate().toString(),
            "title", "Knee rehab",
            "bodyRegion", "KNEE_LEFT",
            "openedOn", "2026-09-20",
            "resolvedOn", "2026-09-25");
    Mutation mutation =
        new Mutation(
            SyncEntityType.SYMPTOM_ISSUE,
            SyncOperation.UPSERT,
            ID,
            null,
            CLIENT_TIME,
            MAPPER.valueToTree(map),
            null);

    // When
    MutationOutcome outcome = handler.apply(USER, mutation);

    // Then
    assertThat(outcome).isEqualTo(MutationOutcome.applied());
    ArgumentCaptor<SymptomIssuePayload> captor = ArgumentCaptor.forClass(SymptomIssuePayload.class);
    verify(service).createIssue(eq(USER), captor.capture(), eq(CLIENT_TIME), eq(null));
    SymptomIssuePayload p = captor.getValue();
    assertThat(p.id()).isEqualTo(ID);
    assertThat(p.title()).isEqualTo("Knee rehab");
    assertThat(p.bodyRegion()).isEqualTo("KNEE_LEFT");
    assertThat(p.openedOn()).isEqualTo(openedOn);
    assertThat(p.resolvedOn()).isEqualTo(resolvedOn);
    assertThat(p.version()).isNull();
    assertThat(p.updatedAt()).isNull();
    assertThat(p.deletedAt()).isNull();
  }

  @Test
  void should_returnTheMappedServerCopy_when_anOwnedIssueAlreadyExistsWithoutABaseVersion() {
    // Given
    SymptomIssue row = row(3, null);
    when(repository.ownerMatches(USER, ID)).thenReturn(Optional.of(true));
    when(repository.findByIdAndUserId(ID, USER)).thenReturn(Optional.of(row));

    // When
    MutationOutcome outcome = handler.apply(USER, upsert(null, null));

    // Then
    assertThat(outcome.reason()).isEqualTo(ConflictReason.VERSION_MISMATCH);
    assertThat(outcome.serverVersion()).isEqualTo(3);
    assertThat(outcome.serverPayload())
        .isEqualTo(
            new SymptomIssuePayload(
                ID,
                "Knee rehab",
                "KNEE_LEFT",
                LocalDate.of(2026, 9, 20),
                null,
                3,
                UPDATED_AT,
                null,
                null));
    verify(service, never()).createIssue(any(), any(), any(), any());
  }

  @Test
  void should_answerDeletedWithTheServerCopy_when_aCreateTargetsTheCallersOwnTombstone() {
    // Given
    SymptomIssue row = row(2, UPDATED_AT);
    when(repository.ownerMatches(USER, ID)).thenReturn(Optional.of(true));
    when(repository.findByIdAndUserId(ID, USER)).thenReturn(Optional.of(row));

    // When
    MutationOutcome outcome = handler.apply(USER, upsert(null, null));

    // Then
    assertThat(outcome.reason()).isEqualTo(ConflictReason.DELETED);
    assertThat(outcome.serverVersion()).isEqualTo(2);
    assertThat(outcome.serverPayload())
        .isEqualTo(
            new SymptomIssuePayload(
                ID,
                "Knee rehab",
                "KNEE_LEFT",
                LocalDate.of(2026, 9, 20),
                null,
                2,
                UPDATED_AT,
                UPDATED_AT,
                null));
    verify(service, never()).createIssue(any(), any(), any(), any());
  }

  @Test
  void should_refuseDeleteBeforeWriting_when_targetIsAbsentForeignOrDeleted() {
    // Given/When/Then: absence.
    when(repository.ownerMatches(USER, ID)).thenReturn(Optional.empty());
    assertThat(handler.apply(USER, delete(0)).reason()).isEqualTo(ConflictReason.NOT_FOUND);

    // Given/When/Then: another owner.
    when(repository.ownerMatches(USER, ID)).thenReturn(Optional.of(false));
    assertThat(handler.apply(USER, delete(0)).reason()).isEqualTo(ConflictReason.FORBIDDEN);

    // Given/When/Then: an owned tombstone carries its copy.
    SymptomIssue deleted = row(2, UPDATED_AT);
    when(repository.ownerMatches(USER, ID)).thenReturn(Optional.of(true));
    when(repository.findByIdAndUserId(ID, USER)).thenReturn(Optional.of(deleted));
    MutationOutcome outcome = handler.apply(USER, delete(2));
    assertThat(outcome.reason()).isEqualTo(ConflictReason.DELETED);
    assertThat(outcome.serverVersion()).isEqualTo(2);
    assertThat(outcome.serverPayload()).isInstanceOf(SymptomIssuePayload.class);
    verify(service, never()).deleteIssue(any(), any(), anyInt(), any(), any());
  }

  @Test
  void should_reportNotFound_when_aDeleteWithoutABaseVersionNamesNoIssue() {
    // Given: the create it followed never reached the server
    when(repository.ownerMatches(USER, ID)).thenReturn(Optional.empty());

    // When / Then: the client drops it
    assertThat(handler.apply(USER, delete(null)).reason()).isEqualTo(ConflictReason.NOT_FOUND);
  }

  @Test
  void should_reportVersionMismatch_when_aDeleteWithoutABaseVersionMeetsTheOwnedIssue() {
    // Given: a delete queued while the issue's create was in flight, so it never learned a version
    SymptomIssue row = row(0, null);
    when(repository.ownerMatches(USER, ID)).thenReturn(Optional.of(true));
    when(repository.findByIdAndUserId(ID, USER)).thenReturn(Optional.of(row));

    // When
    MutationOutcome outcome = handler.apply(USER, delete(null));

    // Then
    assertThat(outcome.reason()).isEqualTo(ConflictReason.VERSION_MISMATCH);
    assertThat(outcome.serverVersion()).isZero();
    assertThat(outcome.serverPayload()).isEqualTo(SYMPTOM_MAPPER.issue(row));
    verify(service, never()).deleteIssue(any(), any(), anyInt(), any(), any());
  }

  @Test
  void should_reportMalformed_when_createValidationFails() {
    // Given
    when(repository.ownerMatches(USER, ID)).thenReturn(Optional.empty());
    doThrow(new FieldViolationException(List.of(new FieldViolation("title", "is required"))))
        .when(service)
        .validateIssue(any());

    // When
    MutationOutcome outcome = handler.apply(USER, upsert(null, null));

    // Then
    assertThat(outcome.reason()).isEqualTo(ConflictReason.MALFORMED);
    verify(service, never()).createIssue(any(), any(), any(), any());
  }

  @Test
  void should_reportMalformed_when_updatePayloadIsInvalid() {
    // Given
    when(repository.ownerMatches(USER, ID)).thenReturn(Optional.of(true));
    when(repository.findByIdAndUserId(ID, USER)).thenReturn(Optional.of(row(1, null)));
    doThrow(new FieldViolationException(List.of(new FieldViolation("title", "is required"))))
        .when(service)
        .validateIssue(any());

    // When
    MutationOutcome outcome = handler.apply(USER, upsert(1, null));

    // Then
    assertThat(outcome.reason()).isEqualTo(ConflictReason.MALFORMED);
    verify(service, never()).updateIssue(any(), any(), anyInt(), any(), any(), any());
  }

  @Test
  void should_mapServiceWriteRefusalAndUnresolvedReferenceWithoutServerDetails() {
    // Given
    when(repository.ownerMatches(USER, ID)).thenReturn(Optional.of(true));
    when(repository.findByIdAndUserId(ID, USER)).thenReturn(Optional.of(row(1, null)));
    doThrow(new SymptomWriteRefusalException(ConflictReason.DELETED, 1))
        .when(service)
        .updateIssue(eq(USER), eq(ID), eq(1), any(), eq(CLIENT_TIME), eq(null));

    // When/Then
    MutationOutcome refusal = handler.apply(USER, upsert(1, null));
    assertThat(refusal.reason()).isEqualTo(ConflictReason.DELETED);

    // Given
    when(repository.ownerMatches(USER, ID)).thenReturn(Optional.empty());
    doThrow(new UnresolvedSymptomReferenceException())
        .when(service)
        .createIssue(eq(USER), any(), eq(CLIENT_TIME), eq(null));

    // When
    MutationOutcome unresolved = handler.apply(USER, upsert(null, null));

    // Then
    assertThat(unresolved)
        .isEqualTo(MutationOutcome.conflict(ConflictReason.UNRESOLVED_REFERENCE, null, null));
  }

  @Test
  void should_returnTheMappedLiveCopy_when_theServiceReportsAVersionConflict() {
    // Given
    SymptomIssue row = row(5, null);
    when(repository.ownerMatches(USER, ID)).thenReturn(Optional.of(true));
    when(repository.findByIdAndUserId(ID, USER)).thenReturn(Optional.of(row));
    doThrow(new VersionConflictException("stale", 5))
        .when(service)
        .updateIssue(eq(USER), eq(ID), eq(1), any(), eq(CLIENT_TIME), eq(null));

    // When
    MutationOutcome outcome = handler.apply(USER, upsert(1, null));

    // Then
    assertThat(outcome.reason()).isEqualTo(ConflictReason.VERSION_MISMATCH);
    assertThat(outcome.serverVersion()).isEqualTo(5);
    assertThat(outcome.serverPayload()).isInstanceOf(SymptomIssuePayload.class);
  }

  @Test
  void should_preserveTheKeysetOrderAndTombstones_when_pulling() {
    // Given
    UUID second = UuidV7.generate();
    SymptomIssue live = row(1, null);
    SymptomIssue tombstone = row(second, 2, UPDATED_AT);
    when(repository.findChangedIdsForUser(eq(USER), eq(Instant.EPOCH), any(UUID.class), any()))
        .thenReturn(List.of(second, ID));
    when(repository.findAllByUserIdAndIdIn(USER, List.of(second, ID)))
        .thenReturn(List.of(live, tombstone));

    // When
    List<SyncRecord> records = handler.pull(USER, null, 10);

    // Then
    assertThat(records)
        .extracting(SyncRecord::entityId, SyncRecord::payload)
        .containsExactly(tuple(second, null), tuple(ID, SYMPTOM_MAPPER.issue(live)));
  }

  private static SymptomIssue row(int version, Instant deletedAt) {
    return row(ID, version, deletedAt);
  }

  private static SymptomIssue row(UUID id, int version, Instant deletedAt) {
    SymptomIssue row = new SymptomIssue();
    row.setId(id);
    row.setTitle("Knee rehab");
    row.setBodyRegion("KNEE_LEFT");
    row.setOpenedOn(LocalDate.of(2026, 9, 20));
    ReflectionTestUtils.setField(row, "version", version);
    row.setUpdatedAt(UPDATED_AT);
    row.setDeletedAt(deletedAt);
    return row;
  }

  private static Mutation upsert(Integer version, UUID payloadId) {
    Map<String, Object> payload =
        payloadId == null
            ? Map.of("title", "Knee rehab", "openedOn", "2026-09-20", "bodyRegion", "KNEE_LEFT")
            : Map.of(
                "id",
                payloadId.toString(),
                "title",
                "Knee rehab",
                "openedOn",
                "2026-09-20",
                "bodyRegion",
                "KNEE_LEFT");
    return new Mutation(
        SyncEntityType.SYMPTOM_ISSUE,
        SyncOperation.UPSERT,
        ID,
        version,
        CLIENT_TIME,
        MAPPER.valueToTree(payload),
        null);
  }

  private static Mutation delete(Integer version) {
    return new Mutation(
        SyncEntityType.SYMPTOM_ISSUE, SyncOperation.DELETE, ID, version, CLIENT_TIME, null, null);
  }
}
