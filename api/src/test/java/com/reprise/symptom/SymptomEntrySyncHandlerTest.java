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
import java.util.HashMap;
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
import com.reprise.exception.InvalidRequestException;
import com.reprise.exception.VersionConflictException;
import com.reprise.sync.ConflictReason;
import com.reprise.sync.Mutation;
import com.reprise.sync.MutationOutcome;
import com.reprise.sync.SyncEntityType;
import com.reprise.sync.SyncOperation;
import com.reprise.sync.SyncRecord;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class SymptomEntrySyncHandlerTest {

  private static final UUID USER = UuidV7.generate();
  private static final UUID ID = UuidV7.generate();
  private static final UUID LINK = UuidV7.generate();
  private static final Instant CLIENT_TIME = Instant.parse("2026-09-20T09:00:00Z");
  private static final Instant UPDATED_AT = Instant.parse("2026-09-21T09:00:00Z");
  private static final ObjectMapper MAPPER = JsonMapper.builder().findAndAddModules().build();
  private static final SymptomMapper SYMPTOM_MAPPER = Mappers.getMapper(SymptomMapper.class);

  private final SymptomEntryRepository repository = mock(SymptomEntryRepository.class);
  private final SymptomService service = mock(SymptomService.class);
  private final SymptomEntrySyncHandler handler =
      new SymptomEntrySyncHandler(repository, service, MAPPER, SYMPTOM_MAPPER);

  @Test
  void should_declareItsType_when_asked() {
    assertThat(handler.type()).isEqualTo(SyncEntityType.SYMPTOM_ENTRY);
  }

  @Test
  void should_createEntryWithEnvelopeValues_when_baseVersionIsAbsentAndIdIsUnused() {
    when(repository.ownerMatches(USER, ID)).thenReturn(Optional.empty());
    UUID payloadId = UuidV7.generate();

    MutationOutcome outcome = handler.apply(USER, upsert(null, payloadId, LINK));

    assertThat(outcome).isEqualTo(MutationOutcome.applied());
    verify(service).validateEntry(argThat(p -> ID.equals(p.id()) && p.version() == null));
    verify(service)
        .createEntry(eq(USER), argThat(p -> ID.equals(p.id())), eq(CLIENT_TIME), eq(null));
  }

  @Test
  void should_bindEveryPayloadField_when_creatingEntry() {
    // Given
    when(repository.ownerMatches(USER, ID)).thenReturn(Optional.empty());
    UUID sessionId = UuidV7.generate();
    UUID exerciseId = UuidV7.generate();
    UUID issueId = UuidV7.generate();
    Map<String, Object> map =
        Map.of(
            "id",
            UuidV7.generate().toString(),
            "occurredOn",
            "2026-09-20",
            "bodyRegion",
            "KNEE_LEFT",
            "severity",
            4,
            "description",
            "Sharp pain",
            "relatedSessionId",
            sessionId.toString(),
            "relatedExerciseId",
            exerciseId.toString(),
            "customExerciseName",
            "Bulgarian Split Squat",
            "issueId",
            issueId.toString());
    Mutation mutation =
        new Mutation(
            SyncEntityType.SYMPTOM_ENTRY,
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
    ArgumentCaptor<SymptomEntryPayload> captor = ArgumentCaptor.forClass(SymptomEntryPayload.class);
    verify(service).createEntry(eq(USER), captor.capture(), eq(CLIENT_TIME), eq(null));
    SymptomEntryPayload p = captor.getValue();
    assertThat(p.id()).isEqualTo(ID);
    assertThat(p.occurredOn()).isEqualTo(LocalDate.of(2026, 9, 20));
    assertThat(p.bodyRegion()).isEqualTo("KNEE_LEFT");
    assertThat(p.severity()).isEqualTo((short) 4);
    assertThat(p.description()).isEqualTo("Sharp pain");
    assertThat(p.relatedSessionId()).isEqualTo(sessionId);
    assertThat(p.relatedExerciseId()).isEqualTo(exerciseId);
    assertThat(p.customExerciseName()).isEqualTo("Bulgarian Split Squat");
    assertThat(p.issueId()).isEqualTo(issueId);
    assertThat(p.version()).isNull();
    assertThat(p.updatedAt()).isNull();
    assertThat(p.deletedAt()).isNull();
  }

  @Test
  void should_returnTheMappedServerCopy_when_anOwnedEntryAlreadyExistsWithoutABaseVersion() {
    SymptomEntry row = row(3, null);
    when(repository.ownerMatches(USER, ID)).thenReturn(Optional.of(true));
    when(repository.findByIdAndUserId(ID, USER)).thenReturn(Optional.of(row));

    MutationOutcome outcome = handler.apply(USER, upsert(null, null, LINK));
    assertThat(outcome.reason()).isEqualTo(ConflictReason.VERSION_MISMATCH);
    assertThat(outcome.serverVersion()).isEqualTo(3);
    assertThat(outcome.serverPayload()).isEqualTo(SYMPTOM_MAPPER.entry(row));
    verify(service, never()).createEntry(any(), any(), any(), any());
  }

  @Test
  void should_answerDeletedWithTheServerCopy_when_aCreateTargetsTheCallersOwnTombstone() {
    SymptomEntry row = row(2, UPDATED_AT);
    when(repository.ownerMatches(USER, ID)).thenReturn(Optional.of(true));
    when(repository.findByIdAndUserId(ID, USER)).thenReturn(Optional.of(row));

    MutationOutcome outcome = handler.apply(USER, upsert(null, null, LINK));
    assertThat(outcome.reason()).isEqualTo(ConflictReason.DELETED);
    assertThat(outcome.serverVersion()).isEqualTo(2);
    assertThat(outcome.serverPayload()).isEqualTo(SYMPTOM_MAPPER.entry(row));
    verify(service, never()).createEntry(any(), any(), any(), any());
  }

  @Test
  void should_refuseDeleteBeforeWriting_when_targetIsAbsentForeignOrDeleted() {
    when(repository.ownerMatches(USER, ID)).thenReturn(Optional.empty());
    assertThat(handler.apply(USER, delete(0)).reason()).isEqualTo(ConflictReason.NOT_FOUND);

    when(repository.ownerMatches(USER, ID)).thenReturn(Optional.of(false));
    assertThat(handler.apply(USER, delete(0)).reason()).isEqualTo(ConflictReason.FORBIDDEN);

    SymptomEntry deleted = row(2, UPDATED_AT);
    when(repository.ownerMatches(USER, ID)).thenReturn(Optional.of(true));
    when(repository.findByIdAndUserId(ID, USER)).thenReturn(Optional.of(deleted));
    MutationOutcome outcome = handler.apply(USER, delete(2));
    assertThat(outcome.reason()).isEqualTo(ConflictReason.DELETED);
    assertThat(outcome.serverVersion()).isEqualTo(2);
    assertThat(outcome.serverPayload()).isInstanceOf(SymptomEntryPayload.class);
    verify(service, never()).deleteEntry(any(), any(), anyInt(), any(), any());
  }

  @Test
  void should_reportNotFound_when_aDeleteWithoutABaseVersionNamesNoEntry() {
    // Given: the create it followed never reached the server
    when(repository.ownerMatches(USER, ID)).thenReturn(Optional.empty());

    // When / Then: the client drops it
    assertThat(handler.apply(USER, delete(null)).reason()).isEqualTo(ConflictReason.NOT_FOUND);
  }

  @Test
  void should_reportVersionMismatch_when_aDeleteWithoutABaseVersionMeetsTheOwnedEntry() {
    // Given: a delete queued while the entry's create was in flight, so it never learned a version
    SymptomEntry row = row(0, null);
    when(repository.ownerMatches(USER, ID)).thenReturn(Optional.of(true));
    when(repository.findByIdAndUserId(ID, USER)).thenReturn(Optional.of(row));

    // When
    MutationOutcome outcome = handler.apply(USER, delete(null));

    // Then
    assertThat(outcome.reason()).isEqualTo(ConflictReason.VERSION_MISMATCH);
    assertThat(outcome.serverVersion()).isZero();
    assertThat(outcome.serverPayload()).isEqualTo(SYMPTOM_MAPPER.entry(row));
    verify(service, never()).deleteEntry(any(), any(), anyInt(), any(), any());
  }

  @Test
  void should_reportMalformed_when_updatePayloadIsInvalid() {
    // Given
    when(repository.ownerMatches(USER, ID)).thenReturn(Optional.of(true));
    when(repository.findByIdAndUserId(ID, USER)).thenReturn(Optional.of(row(1, null)));
    doThrow(new FieldViolationException(List.of(new FieldViolation("severity", "is required"))))
        .when(service)
        .validateEntry(any());

    // When
    MutationOutcome outcome = handler.apply(USER, upsert(1, null, LINK));

    // Then
    assertThat(outcome.reason()).isEqualTo(ConflictReason.MALFORMED);
    verify(service, never()).updateEntry(any(), any(), anyInt(), any(), any(), any());
  }

  @Test
  void should_retryWithoutWriting_when_aValidReferenceDoesNotResolve() {
    when(repository.ownerMatches(USER, ID)).thenReturn(Optional.empty());
    doThrow(new UnresolvedSymptomReferenceException())
        .when(service)
        .createEntry(eq(USER), any(SymptomEntryPayload.class), eq(CLIENT_TIME), eq(null));

    MutationOutcome outcome = handler.apply(USER, upsert(null, null, LINK));
    assertThat(outcome.reason()).isEqualTo(ConflictReason.UNRESOLVED_REFERENCE);
    assertThat(outcome.serverVersion()).isNull();
    assertThat(outcome.serverPayload()).isNull();
    verify(service).validateEntry(any(SymptomEntryPayload.class));
    verify(service)
        .createEntry(eq(USER), any(SymptomEntryPayload.class), eq(CLIENT_TIME), eq(null));
  }

  @Test
  void should_reportMalformedBeforeCheckingLinks_when_thePayloadIsInvalid() {
    when(repository.ownerMatches(USER, ID)).thenReturn(Optional.empty());
    doThrow(new InvalidRequestException("severity is invalid")).when(service).validateEntry(any());

    MutationOutcome outcome = handler.apply(USER, upsert(null, null, LINK));
    assertThat(outcome.reason()).isEqualTo(ConflictReason.MALFORMED);
    verify(service, never()).createEntry(any(), any(), any(), any());
  }

  @Test
  void should_mapServiceWriteRefusalWithoutServerDetails() {
    when(repository.ownerMatches(USER, ID)).thenReturn(Optional.of(true));
    when(repository.findByIdAndUserId(ID, USER)).thenReturn(Optional.of(row(1, null)));
    doThrow(new SymptomWriteRefusalException(ConflictReason.DELETED, 1))
        .when(service)
        .updateEntry(eq(USER), eq(ID), eq(1), any(), eq(CLIENT_TIME), eq(null));

    MutationOutcome refusal = handler.apply(USER, upsert(1, null, LINK));
    assertThat(refusal.reason()).isEqualTo(ConflictReason.DELETED);
    assertThat(refusal.serverVersion()).isEqualTo(1);
    assertThat(refusal.serverPayload()).isNull();
  }

  @Test
  void should_returnTheMappedLiveCopy_when_theServiceReportsAVersionConflict() {
    SymptomEntry row = row(5, null);
    when(repository.ownerMatches(USER, ID)).thenReturn(Optional.of(true));
    when(repository.findByIdAndUserId(ID, USER)).thenReturn(Optional.of(row));
    doThrow(new VersionConflictException("stale", 5))
        .when(service)
        .updateEntry(eq(USER), eq(ID), eq(1), any(), eq(CLIENT_TIME), eq(null));

    MutationOutcome outcome = handler.apply(USER, upsert(1, null, LINK));
    assertThat(outcome.reason()).isEqualTo(ConflictReason.VERSION_MISMATCH);
    assertThat(outcome.serverVersion()).isEqualTo(5);
    assertThat(outcome.serverPayload()).isInstanceOf(SymptomEntryPayload.class);
  }

  @Test
  void should_preserveTheKeysetOrderAndTombstones_when_pulling() {
    UUID second = UuidV7.generate();
    SymptomEntry live = row(1, null);
    SymptomEntry tombstone = row(second, 2, UPDATED_AT);
    when(repository.findChangedIdsForUser(eq(USER), eq(Instant.EPOCH), any(UUID.class), any()))
        .thenReturn(List.of(second, ID));
    when(repository.findAllByUserIdAndIdIn(USER, List.of(second, ID)))
        .thenReturn(List.of(live, tombstone));

    List<SyncRecord> records = handler.pull(USER, null, 10);
    assertThat(records)
        .extracting(SyncRecord::entityId, SyncRecord::payload)
        .containsExactly(tuple(second, null), tuple(ID, SYMPTOM_MAPPER.entry(live)));
  }

  @Test
  void should_delegateOldestTombstoneAndLatestChange() {
    when(repository.findOldestTombstone(USER)).thenReturn(Optional.of(UPDATED_AT));
    assertThat(handler.oldestTombstone(USER)).contains(UPDATED_AT);
    when(repository.findLatestChange(USER)).thenReturn(Optional.of(UPDATED_AT));
    assertThat(handler.latestChange(USER)).contains(UPDATED_AT);
  }

  @Test
  void should_reportMalformed_when_upsertPayloadIsMissingOrMalformed() {
    Mutation missing =
        new Mutation(
            SyncEntityType.SYMPTOM_ENTRY, SyncOperation.UPSERT, ID, null, CLIENT_TIME, null, null);
    assertThat(handler.apply(USER, missing).reason()).isEqualTo(ConflictReason.MALFORMED);

    Mutation bad =
        new Mutation(
            SyncEntityType.SYMPTOM_ENTRY,
            SyncOperation.UPSERT,
            ID,
            null,
            CLIENT_TIME,
            MAPPER.valueToTree("not-an-object"),
            null);
    assertThat(handler.apply(USER, bad).reason()).isEqualTo(ConflictReason.MALFORMED);
  }

  private static SymptomEntry row(int version, Instant deletedAt) {
    return row(ID, version, deletedAt);
  }

  private static SymptomEntry row(UUID id, int version, Instant deletedAt) {
    SymptomEntry row = new SymptomEntry();
    row.setId(id);
    row.setUserId(USER);
    row.setOccurredOn(LocalDate.of(2026, 9, 20));
    row.setBodyRegion("KNEE_LEFT");
    row.setSeverity((short) 4);
    row.setDescription("Mild pain");
    row.setRelatedSessionId(LINK);
    ReflectionTestUtils.setField(row, "version", version);
    row.setUpdatedAt(UPDATED_AT);
    row.setDeletedAt(deletedAt);
    return row;
  }

  private static Mutation upsert(Integer version, UUID payloadId, UUID sessionId) {
    Map<String, Object> map = new HashMap<>();
    if (payloadId != null) map.put("id", payloadId.toString());
    map.put("occurredOn", "2026-09-20");
    map.put("bodyRegion", "KNEE_LEFT");
    map.put("severity", 4);
    if (sessionId != null) map.put("relatedSessionId", sessionId.toString());
    return new Mutation(
        SyncEntityType.SYMPTOM_ENTRY,
        SyncOperation.UPSERT,
        ID,
        version,
        CLIENT_TIME,
        MAPPER.valueToTree(map),
        null);
  }

  private static Mutation delete(Integer version) {
    return new Mutation(
        SyncEntityType.SYMPTOM_ENTRY, SyncOperation.DELETE, ID, version, CLIENT_TIME, null, null);
  }
}
