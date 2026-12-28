package com.reprise.measurement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import jakarta.validation.Configuration;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorFactory;
import jakarta.validation.Validation;
import jakarta.validation.Validator;

import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;
import org.springframework.data.domain.Limit;
import org.springframework.test.util.ReflectionTestUtils;

import com.reprise.common.util.CursorCodec.InstantPosition;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.DuplicateResourceException;
import com.reprise.measurement.dto.request.ValidBodyMeasurement;
import com.reprise.measurement.dto.response.BodyMeasurementResponse;
import com.reprise.sync.ConflictReason;
import com.reprise.sync.Mutation;
import com.reprise.sync.MutationOutcome;
import com.reprise.sync.SyncEntityType;
import com.reprise.sync.SyncOperation;
import com.reprise.sync.SyncRecord;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class BodyMeasurementSyncHandlerTest {

  private static final UUID USER = UuidV7.generate();
  private static final UUID STRANGER = UuidV7.generate();
  private static final UUID ID = UuidV7.generate();
  private static final UUID OTHER_ID = UuidV7.generate();
  private static final UUID MUTATION_ID = UuidV7.generate();
  private static final UUID STAMP_MUTATION_ID = UuidV7.generate();
  private static final LocalDate DAY = LocalDate.of(2026, 9, 20);
  private static final LocalDate TAKEN_DAY = LocalDate.of(2026, 9, 18);
  private static final Instant CLIENT_TIME = Instant.parse("2026-09-20T07:00:00Z");
  private static final Instant UPDATED_AT = Instant.parse("2026-09-20T07:00:01Z");
  private static final Clock CLOCK =
      Clock.fixed(Instant.parse("2026-09-22T12:00:00Z"), ZoneOffset.UTC);
  private static final ObjectMapper MAPPER = JsonMapper.builder().findAndAddModules().build();
  private static final BodyMeasurementMapper MEASUREMENT_MAPPER =
      Mappers.getMapper(BodyMeasurementMapper.class);

  private final BodyMeasurementRepository repository = mock(BodyMeasurementRepository.class);
  private final BodyMeasurementService service = mock(BodyMeasurementService.class);
  private final BodyMeasurementSyncHandler handler =
      new BodyMeasurementSyncHandler(repository, service, MEASUREMENT_MAPPER, MAPPER, validator());

  @Test
  void should_declareItsType_when_asked() {
    assertThat(handler.type()).isEqualTo(SyncEntityType.BODY_MEASUREMENT);
  }

  @Test
  void should_createWithTheEnvelopeIdAndStamp_when_theIdAndTheDateAreFree() {
    // Given: the payload repeats a different id; the envelope's must win.
    when(repository.findById(ID)).thenReturn(Optional.empty());
    when(repository.findLiveOnDate(USER, DAY)).thenReturn(Optional.empty());

    // When
    MutationOutcome outcome =
        handler.apply(USER, upsert(null, body(DAY, "80.50", UuidV7.generate())));

    // Then
    assertThat(outcome).isEqualTo(MutationOutcome.applied());
    verify(service)
        .create(
            eq(USER),
            argThat(
                request ->
                    ID.equals(request.id())
                        && DAY.equals(request.measuredOn())
                        && new BigDecimal("80.50").equals(request.weightKg())),
            eq(CLIENT_TIME),
            eq(MUTATION_ID));
  }

  @Test
  void should_answerDateTakenWithTheOtherRow_when_aCreateLandsOnAnOccupiedDate() {
    // Given: another live row of this user holds the date.
    BodyMeasurement other = row(OTHER_ID, USER, DAY, 4);
    when(repository.findById(ID)).thenReturn(Optional.empty());
    when(repository.findLiveOnDate(USER, DAY)).thenReturn(Optional.of(other));

    // When
    MutationOutcome outcome = handler.apply(USER, upsert(null, body(DAY, "80.50", null)));

    // Then: both copies reach the client, and nothing is written.
    assertThat(outcome)
        .isEqualTo(
            MutationOutcome.conflict(
                ConflictReason.DATE_TAKEN, 4, MEASUREMENT_MAPPER.toResponse(other)));
    assertThat(((BodyMeasurementResponse) outcome.serverPayload()).id()).isEqualTo(OTHER_ID);
    verifyNoInteractions(service);
  }

  @Test
  void should_answerDateTakenWithTheOtherRow_when_aReplaceMovesOntoAnOccupiedDate() {
    // Given
    BodyMeasurement other = row(OTHER_ID, USER, TAKEN_DAY, 2);
    when(repository.findById(ID)).thenReturn(Optional.of(row(ID, USER, DAY, 3)));
    when(repository.findLiveOnDate(USER, TAKEN_DAY)).thenReturn(Optional.of(other));

    // When
    MutationOutcome outcome = handler.apply(USER, upsert(3, body(TAKEN_DAY, "80.50", null)));

    // Then
    assertThat(outcome.reason()).isEqualTo(ConflictReason.DATE_TAKEN);
    assertThat(outcome.serverVersion()).isEqualTo(2);
    assertThat(outcome.serverPayload()).isEqualTo(MEASUREMENT_MAPPER.toResponse(other));
    verifyNoInteractions(service);
  }

  @Test
  void should_replaceWithTheStamp_when_theRowKeepsItsOwnDate() {
    // Given: the only live row on the date is the one being replaced.
    BodyMeasurement self = row(ID, USER, DAY, 3);
    when(repository.findById(ID)).thenReturn(Optional.of(self));
    when(repository.findLiveOnDate(USER, DAY)).thenReturn(Optional.of(self));

    // When
    MutationOutcome outcome = handler.apply(USER, upsert(3, body(DAY, "79.00", null)));

    // Then
    assertThat(outcome).isEqualTo(MutationOutcome.applied());
    verify(service)
        .update(
            eq(USER),
            eq(ID),
            eq(3),
            argThat(request -> new BigDecimal("79.00").equals(request.weightKg())),
            eq(CLIENT_TIME),
            eq(MUTATION_ID));
  }

  @Test
  void should_returnTheServerCopyAndStamp_when_anOwnedRowExistsWithoutABaseVersion() {
    // Given: a create whose answer was lost, replayed.
    BodyMeasurement self = row(ID, USER, DAY, 0);
    self.setClientStampVersion(0);
    self.setClientMutationId(STAMP_MUTATION_ID);
    when(repository.findById(ID)).thenReturn(Optional.of(self));

    // When
    MutationOutcome outcome = handler.apply(USER, upsert(null, body(DAY, "80.50", null)));

    // Then
    assertThat(outcome)
        .isEqualTo(
            MutationOutcome.conflict(
                ConflictReason.VERSION_MISMATCH,
                0,
                MEASUREMENT_MAPPER.toResponse(self),
                0,
                STAMP_MUTATION_ID));
    verifyNoInteractions(service);
  }

  @Test
  void should_reportVersionMismatchBeforeBinding_when_theBaseVersionIsStale() {
    // Given: stale and malformed at once; the stale answer carries something to resolve.
    when(repository.findById(ID)).thenReturn(Optional.of(row(ID, USER, DAY, 5)));

    // When
    MutationOutcome outcome =
        handler.apply(USER, upsert(4, MAPPER.valueToTree(Map.of("weightKg", "heavy"))));

    // Then
    assertThat(outcome.reason()).isEqualTo(ConflictReason.VERSION_MISMATCH);
    assertThat(outcome.serverVersion()).isEqualTo(5);
    verifyNoInteractions(service);
  }

  @Test
  void should_reportDeletedWithTheTombstone_when_theOwnedRowIsDeleted() {
    // Given
    BodyMeasurement tombstone = row(ID, USER, DAY, 6);
    tombstone.setDeletedAt(UPDATED_AT);
    tombstone.setClientMutationId(STAMP_MUTATION_ID);
    when(repository.findById(ID)).thenReturn(Optional.of(tombstone));

    // When
    MutationOutcome outcome = handler.apply(USER, upsert(5, body(DAY, "80.50", null)));

    // Then: never resurrected silently, and the mutation id stays with VERSION_MISMATCH alone.
    assertThat(outcome.reason()).isEqualTo(ConflictReason.DELETED);
    assertThat(outcome.serverVersion()).isEqualTo(6);
    assertThat(outcome.serverPayload()).isEqualTo(MEASUREMENT_MAPPER.toResponse(tombstone));
    assertThat(outcome.stampMutationId()).isNull();
    verifyNoInteractions(service);
  }

  @Test
  void should_refuseWithoutAPayload_when_theRowBelongsToAnotherUser() {
    // Given
    when(repository.findById(ID)).thenReturn(Optional.of(row(ID, STRANGER, DAY, 1)));

    // When / Then: FORBIDDEN for a create claim, a replace and a delete alike.
    assertThat(handler.apply(USER, upsert(null, body(DAY, "80.50", null))))
        .isEqualTo(MutationOutcome.forbidden());
    assertThat(handler.apply(USER, upsert(1, body(DAY, "80.50", null))))
        .isEqualTo(MutationOutcome.forbidden());
    assertThat(handler.apply(USER, delete(1))).isEqualTo(MutationOutcome.forbidden());
    verifyNoInteractions(service);
  }

  @Test
  void should_reportNotFound_when_aReplaceOrDeleteNamesARowThatNeverExisted() {
    // Given
    when(repository.findById(ID)).thenReturn(Optional.empty());

    // When / Then
    assertThat(handler.apply(USER, upsert(2, body(DAY, "80.50", null))))
        .isEqualTo(MutationOutcome.conflict(ConflictReason.NOT_FOUND, null, null));
    assertThat(handler.apply(USER, delete(2)))
        .isEqualTo(MutationOutcome.conflict(ConflictReason.NOT_FOUND, null, null));
    verifyNoInteractions(service);
  }

  @Test
  void should_softDeleteWithTheStamp_when_theBaseVersionMatches() {
    // Given
    when(repository.findById(ID)).thenReturn(Optional.of(row(ID, USER, DAY, 2)));

    // When
    MutationOutcome outcome = handler.apply(USER, delete(2));

    // Then
    assertThat(outcome).isEqualTo(MutationOutcome.applied());
    verify(service).delete(USER, ID, 2, CLIENT_TIME, MUTATION_ID);
  }

  @Test
  void should_returnTheLiveCopy_when_aDeleteWasQueuedWhileTheCreateWasInFlight() {
    // Given
    when(repository.findById(ID)).thenReturn(Optional.of(row(ID, USER, DAY, 0)));

    // When
    MutationOutcome outcome = handler.apply(USER, delete(null));

    // Then
    assertThat(outcome.reason()).isEqualTo(ConflictReason.VERSION_MISMATCH);
    assertThat(outcome.serverVersion()).isZero();
    verifyNoInteractions(service);
  }

  @Test
  void should_refuseAsMalformed_when_thePayloadIsMissingUnboundOrInvalid() {
    // Given
    when(repository.findById(ID)).thenReturn(Optional.empty());
    when(repository.findLiveOnDate(any(), any())).thenReturn(Optional.empty());
    JsonNode future = body(LocalDate.of(2026, 9, 24), "80.50", null);
    JsonNode noValue = MAPPER.valueToTree(Map.of("measuredOn", DAY.toString(), "note", "only"));
    JsonNode unbound = MAPPER.valueToTree(Map.of("measuredOn", DAY.toString(), "weightKg", "x"));

    // When / Then: the same rules the REST body meets, the future-date one included.
    for (JsonNode payload : new JsonNode[] {null, future, noValue, unbound}) {
      assertThat(handler.apply(USER, upsert(null, payload)))
          .isEqualTo(MutationOutcome.conflict(ConflictReason.MALFORMED, null, null));
    }
    verifyNoInteractions(service);
  }

  @Test
  void should_letTheDateIndexRaceEscape_when_anotherWriteTakesTheDateAfterTheCheck() {
    // Given: the check saw the date free; the insert then lost to a concurrent write.
    when(repository.findById(ID)).thenReturn(Optional.empty());
    when(repository.findLiveOnDate(USER, DAY)).thenReturn(Optional.empty());
    when(service.create(any(), any(), any(), any()))
        .thenThrow(new DuplicateResourceException("A measurement already exists for that date"));

    // When / Then: SyncService answers APPLY_FAILED; the retry meets the check and DATE_TAKEN.
    assertThatThrownBy(() -> handler.apply(USER, upsert(null, body(DAY, "80.50", null))))
        .isInstanceOf(DuplicateResourceException.class);
  }

  @Test
  void should_serveLiveRowsWithPayloadsAndTombstonesWithout_when_pulled() {
    // Given
    BodyMeasurement live = row(ID, USER, DAY, 1);
    BodyMeasurement tombstone = row(OTHER_ID, USER, TAKEN_DAY, 2);
    tombstone.setDeletedAt(UPDATED_AT);
    InstantPosition from = new InstantPosition(UPDATED_AT.minusSeconds(60), ID);
    when(repository.findChangedForUser(
            eq(USER), eq(from.updatedAt()), eq(from.id()), any(Limit.class)))
        .thenReturn(List.of(live, tombstone));

    // When
    List<SyncRecord> records = handler.pull(USER, from, 10);

    // Then
    assertThat(records)
        .containsExactly(
            new SyncRecord(
                SyncEntityType.BODY_MEASUREMENT,
                ID,
                UPDATED_AT,
                null,
                MEASUREMENT_MAPPER.toResponse(live)),
            new SyncRecord(
                SyncEntityType.BODY_MEASUREMENT, OTHER_ID, UPDATED_AT, UPDATED_AT, null));
    verify(repository).findChangedForUser(USER, from.updatedAt(), from.id(), Limit.of(10));
  }

  @Test
  void should_startFromTheBeginning_when_pulledWithoutAPosition() {
    // Given
    when(repository.findChangedForUser(any(), any(), any(), any())).thenReturn(List.of());

    // When
    handler.pull(USER, null, 5);

    // Then
    verify(repository)
        .findChangedForUser(
            USER, InstantPosition.START.updatedAt(), InstantPosition.START.id(), Limit.of(5));
  }

  @Test
  void should_reportTheRepositoryAnswers_when_askedForStatus() {
    // Given
    when(repository.findOldestTombstone(USER)).thenReturn(Optional.of(UPDATED_AT));
    when(repository.findLatestChange(USER)).thenReturn(Optional.of(CLIENT_TIME));

    // When / Then
    assertThat(handler.oldestTombstone(USER)).contains(UPDATED_AT);
    assertThat(handler.latestChange(USER)).contains(CLIENT_TIME);
  }

  private static Mutation upsert(Integer baseVersion, JsonNode payload) {
    return new Mutation(
        SyncEntityType.BODY_MEASUREMENT,
        SyncOperation.UPSERT,
        ID,
        baseVersion,
        CLIENT_TIME,
        payload,
        MUTATION_ID);
  }

  private static Mutation delete(Integer baseVersion) {
    return new Mutation(
        SyncEntityType.BODY_MEASUREMENT,
        SyncOperation.DELETE,
        ID,
        baseVersion,
        CLIENT_TIME,
        null,
        MUTATION_ID);
  }

  private static JsonNode body(LocalDate measuredOn, String weightKg, UUID payloadId) {
    Map<String, Object> fields =
        payloadId == null
            ? Map.of("measuredOn", measuredOn.toString(), "weightKg", weightKg)
            : Map.of(
                "id",
                payloadId.toString(),
                "measuredOn",
                measuredOn.toString(),
                "weightKg",
                weightKg);
    return MAPPER.valueToTree(fields);
  }

  private static BodyMeasurement row(UUID id, UUID owner, LocalDate measuredOn, int version) {
    BodyMeasurement row = new BodyMeasurement();
    row.setId(id);
    row.setUserId(owner);
    row.setMeasuredOn(measuredOn);
    row.setWeightKg(new BigDecimal("80.00"));
    row.setUpdatedAt(UPDATED_AT);
    ReflectionTestUtils.setField(row, "version", version);
    return row;
  }

  /** The real constraints, with the future-date rule reading this test's frozen clock. */
  private static Validator validator() {
    Configuration<?> configuration = Validation.byDefaultProvider().configure();
    ConstraintValidatorFactory delegate = configuration.getDefaultConstraintValidatorFactory();
    return configuration
        .constraintValidatorFactory(
            new ConstraintValidatorFactory() {
              @Override
              public <T extends ConstraintValidator<?, ?>> T getInstance(Class<T> key) {
                return key.equals(ValidBodyMeasurement.Validator.class)
                    ? key.cast(new ValidBodyMeasurement.Validator(CLOCK))
                    : delegate.getInstance(key);
              }

              @Override
              public void releaseInstance(ConstraintValidator<?, ?> instance) {
                delegate.releaseInstance(instance);
              }
            })
        .buildValidatorFactory()
        .getValidator();
  }
}
