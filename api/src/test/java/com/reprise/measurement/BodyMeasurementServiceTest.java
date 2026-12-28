package com.reprise.measurement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Pageable;

import com.reprise.common.dto.CursorPage;
import com.reprise.common.util.CursorCodec;
import com.reprise.common.util.CursorCodec.Position;
import com.reprise.exception.DuplicateResourceException;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.exception.VersionConflictException;
import com.reprise.measurement.dto.request.SaveBodyMeasurementRequest;
import com.reprise.measurement.dto.response.BodyMeasurementResponse;

@ExtendWith(MockitoExtension.class)
class BodyMeasurementServiceTest {

  private static final UUID USER = UUID.fromString("018f2c00-0000-7000-8000-0000000000aa");
  private static final UUID ID = UUID.fromString("0199a1b2-c3d4-7000-8000-000000000001");
  private static final Instant NOW = Instant.parse("2026-09-22T12:00:00Z");

  @Mock private BodyMeasurementRepository repository;

  /** The real mapper, spied: PUT's replace-and-clear semantics live in its {@code update}. */
  @Spy private BodyMeasurementMapper mapper = Mappers.getMapper(BodyMeasurementMapper.class);

  @Mock private Clock clock;

  @InjectMocks private BodyMeasurementService service;

  @Test
  void should_scopeSingleReadByUser_when_gettingAMeasurement() {
    // Given
    BodyMeasurement measurement = measurement(ID, USER, LocalDate.of(2026, 9, 20));
    BodyMeasurementResponse response = response(ID, LocalDate.of(2026, 9, 20), 0);
    when(repository.findByIdAndUserId(ID, USER)).thenReturn(Optional.of(measurement));
    when(mapper.toResponse(measurement)).thenReturn(response);

    // When
    BodyMeasurementResponse found = service.get(USER, ID);

    // Then
    assertThat(found).isSameAs(response);
    verify(repository).findByIdAndUserId(ID, USER);
  }

  @Test
  void should_returnNotFound_when_scopedReadFindsNothing() {
    // Given
    when(repository.findByIdAndUserId(ID, USER)).thenReturn(Optional.empty());

    // When/Then
    assertThatThrownBy(() -> service.get(USER, ID)).isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void should_overFetchAndEncodeTheLastReturnedDate_when_listing() {
    // Given
    BodyMeasurement first = measurement(ID, USER, LocalDate.of(2026, 9, 22));
    BodyMeasurement second =
        measurement(
            UUID.fromString("0199a1b2-c3d4-7000-8000-000000000002"),
            USER,
            LocalDate.of(2026, 9, 21));
    BodyMeasurement overFetched =
        measurement(
            UUID.fromString("0199a1b2-c3d4-7000-8000-000000000003"),
            USER,
            LocalDate.of(2026, 9, 20));
    when(repository.findPage(any(), any(), any(), anyBoolean(), any(), any(), any()))
        .thenReturn(List.of(first, second, overFetched));
    when(mapper.toResponse(first)).thenReturn(response(first.getId(), first.getMeasuredOn(), 0));
    when(mapper.toResponse(second)).thenReturn(response(second.getId(), second.getMeasuredOn(), 0));

    // When
    CursorPage<BodyMeasurementResponse> page = service.list(USER, null, null, null, 2);

    // Then
    assertThat(page.items()).hasSize(2);
    assertThat(page.hasMore()).isTrue();
    assertThat(CursorCodec.decode(page.nextCursor()))
        .isEqualTo(new Position(second.getMeasuredOn(), second.getId()));
    ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
    verify(repository)
        .findPage(eq(USER), isNull(), isNull(), eq(false), isNull(), isNull(), pageable.capture());
    assertThat(pageable.getValue().getPageSize()).isEqualTo(3);
    verify(mapper, never()).toResponse(overFetched);
  }

  @Test
  void should_persistTheClientIdAndCallerAsOwner_when_creating() {
    // Given
    SaveBodyMeasurementRequest request = request(ID, LocalDate.of(2026, 9, 22), "70.25");
    when(repository.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
    when(mapper.toResponse(any())).thenReturn(response(ID, request.measuredOn(), 0));
    ArgumentCaptor<BodyMeasurement> saved = ArgumentCaptor.forClass(BodyMeasurement.class);

    // When
    service.create(USER, request);

    // Then
    verify(repository).saveAndFlush(saved.capture());
    assertThat(saved.getValue().getId()).isEqualTo(ID);
    assertThat(saved.getValue().getUserId()).isEqualTo(USER);
    assertThat(saved.getValue().getWeightKg()).isEqualByComparingTo("70.25");
  }

  @Test
  void should_translateOnlyTheMeasurementDateIndex_when_insertCollides() {
    // Given
    DataIntegrityViolationException collision = violation("idx_measurements_user_date", "23505");
    when(repository.saveAndFlush(any())).thenThrow(collision);

    // When/Then
    assertThatThrownBy(() -> service.create(USER, request(ID, LocalDate.of(2026, 9, 22), "70.25")))
        .isInstanceOf(DuplicateResourceException.class)
        .hasMessage("A measurement already exists for that date");
  }

  @Test
  void should_rethrowIntegrityFailure_when_constraintIsNotTheDateIndex() {
    // Given
    DataIntegrityViolationException foreignKey = violation("fk_body_measurements_user", "23503");
    when(repository.saveAndFlush(any())).thenThrow(foreignKey);

    // When/Then
    assertThatThrownBy(() -> service.create(USER, request(ID, LocalDate.of(2026, 9, 22), "70.25")))
        .isSameAs(foreignKey);
  }

  @Test
  void should_returnVersionConflict_when_ifMatchIsStale() {
    // Given
    BodyMeasurement measurement = mock(BodyMeasurement.class);
    when(measurement.getVersion()).thenReturn(3);
    when(repository.findByIdAndUserId(ID, USER)).thenReturn(Optional.of(measurement));

    // When/Then
    assertThatThrownBy(
            () -> service.update(USER, ID, 2, request(null, LocalDate.of(2026, 9, 22), "71.00")))
        .isInstanceOf(VersionConflictException.class);
    verify(repository, never()).saveAndFlush(any());
  }

  @Test
  void should_replaceNullableValues_when_putOmitsAFormerValue() {
    // Given
    BodyMeasurement measurement = mock(BodyMeasurement.class);
    when(measurement.getVersion()).thenReturn(2);
    when(repository.findByIdAndUserId(ID, USER)).thenReturn(Optional.of(measurement));
    when(repository.saveAndFlush(measurement)).thenReturn(measurement);
    when(mapper.toResponse(measurement)).thenReturn(response(ID, LocalDate.of(2026, 9, 22), 3));
    SaveBodyMeasurementRequest request =
        new SaveBodyMeasurementRequest(
            null,
            LocalDate.of(2026, 9, 22),
            null,
            null,
            new BigDecimal("81.0"),
            null,
            null,
            null,
            null,
            null,
            null);

    // When
    service.update(USER, ID, 2, request);

    // Then: PUT replaces every nullable field; null is not "leave unchanged".
    verify(measurement).setMeasuredOn(LocalDate.of(2026, 9, 22));
    verify(measurement).setWaistCm(new BigDecimal("81.0"));
    verify(measurement).setWeightKg(null);
    verify(measurement).setBodyFatPercent(null);
    verify(measurement).setChestCm(null);
    verify(measurement).setHipCm(null);
    verify(measurement).setArmCm(null);
    verify(measurement).setThighCm(null);
    verify(measurement).setNeckCm(null);
    verify(measurement).setNote(null);
    verify(repository).saveAndFlush(measurement);
  }

  /**
   * The clearing test above leaves nine of the ten fields null, so it cannot tell a field apart
   * from its neighbour: {@code setChestCm(request.hipCm())} would satisfy every one of its
   * assertions. This one gives all ten distinct values, which is the only way a swap between two
   * same-typed adjacent fields fails an assertion rather than passing silently — the same hazard
   * {@code MeasurementMappingIT} guards one layer down, at the column.
   */
  @Test
  void should_copyEveryFieldToItsOwnColumn_when_replacing() {
    // Given
    BodyMeasurement measurement = mock(BodyMeasurement.class);
    when(measurement.getVersion()).thenReturn(2);
    when(repository.findByIdAndUserId(ID, USER)).thenReturn(Optional.of(measurement));
    when(repository.saveAndFlush(measurement)).thenReturn(measurement);
    when(mapper.toResponse(measurement)).thenReturn(response(ID, LocalDate.of(2026, 9, 22), 3));
    SaveBodyMeasurementRequest request =
        new SaveBodyMeasurementRequest(
            null,
            LocalDate.of(2026, 9, 22),
            new BigDecimal("70.01"),
            new BigDecimal("20.1"),
            new BigDecimal("81.2"),
            new BigDecimal("92.3"),
            new BigDecimal("95.4"),
            new BigDecimal("35.5"),
            new BigDecimal("55.6"),
            new BigDecimal("40.7"),
            "every field distinct");

    // When
    service.update(USER, ID, 2, request);

    // Then
    verify(measurement).setMeasuredOn(LocalDate.of(2026, 9, 22));
    verify(measurement).setWeightKg(new BigDecimal("70.01"));
    verify(measurement).setBodyFatPercent(new BigDecimal("20.1"));
    verify(measurement).setWaistCm(new BigDecimal("81.2"));
    verify(measurement).setChestCm(new BigDecimal("92.3"));
    verify(measurement).setHipCm(new BigDecimal("95.4"));
    verify(measurement).setArmCm(new BigDecimal("35.5"));
    verify(measurement).setThighCm(new BigDecimal("55.6"));
    verify(measurement).setNeckCm(new BigDecimal("40.7"));
    verify(measurement).setNote("every field distinct");
  }

  @Test
  void should_stampSoftDeleteFromTheInjectedClock_when_deleting() {
    // Given
    BodyMeasurement measurement = spy(measurement(ID, USER, LocalDate.of(2026, 9, 22)));
    when(measurement.getVersion()).thenReturn(0);
    when(repository.findByIdAndUserId(ID, USER)).thenReturn(Optional.of(measurement));
    when(clock.instant()).thenReturn(NOW);
    when(repository.saveAndFlush(measurement)).thenReturn(measurement);

    // When
    service.delete(USER, ID, 0);

    // Then
    assertThat(measurement.getDeletedAt()).isEqualTo(NOW);
    verify(repository).saveAndFlush(measurement);
  }

  @Test
  void should_returnVersionConflict_when_deletingWithAStaleIfMatch() {
    // Given
    BodyMeasurement measurement = mock(BodyMeasurement.class);
    when(measurement.getVersion()).thenReturn(3);
    when(repository.findByIdAndUserId(ID, USER)).thenReturn(Optional.of(measurement));

    // When/Then
    assertThatThrownBy(() -> service.delete(USER, ID, 2))
        .isInstanceOf(VersionConflictException.class);
    verify(measurement, never()).setDeletedAt(any());
    verify(repository, never()).saveAndFlush(any());
  }

  @Test
  void should_recordTheClientStampAndMutationId_when_aSyncCreateCarriesThem() {
    // Given
    UUID mutationId = UUID.fromString("0199a1b2-c3d4-7000-8000-0000000000ff");
    when(repository.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
    ArgumentCaptor<BodyMeasurement> saved = ArgumentCaptor.forClass(BodyMeasurement.class);

    // When
    service.create(USER, request(ID, LocalDate.of(2026, 9, 22), "70.25"), NOW, mutationId);

    // Then: an insert has no version before it, so the stamp names the version the flush wrote.
    verify(repository).saveAndFlush(saved.capture());
    assertThat(saved.getValue().getClientUpdatedAt()).isEqualTo(NOW);
    verify(repository).recordClientStamp(saved.getValue(), null, mutationId);
    verify(repository, never()).clearClientStamp(any());
  }

  @Test
  void should_recordTheStampOnTheTombstone_when_aSyncDeleteCarriesOne() {
    // Given
    UUID mutationId = UUID.fromString("0199a1b2-c3d4-7000-8000-0000000000fe");
    BodyMeasurement measurement = spy(measurement(ID, USER, LocalDate.of(2026, 9, 22)));
    when(measurement.getVersion()).thenReturn(4);
    when(repository.findByIdAndUserId(ID, USER)).thenReturn(Optional.of(measurement));
    when(clock.instant()).thenReturn(NOW);
    when(repository.saveAndFlush(measurement)).thenReturn(measurement);

    // When
    service.delete(USER, ID, 4, NOW.minusSeconds(30), mutationId);

    // Then
    assertThat(measurement.getDeletedAt()).isEqualTo(NOW);
    assertThat(measurement.getClientUpdatedAt()).isEqualTo(NOW.minusSeconds(30));
    verify(repository).recordClientStamp(measurement, 4, mutationId);
  }

  @Test
  void should_clearAnEarlierStamp_when_aRestReplaceCarriesNone() {
    // Given: the row was last written by a sync push, which left its stamp behind.
    BodyMeasurement measurement = spy(measurement(ID, USER, LocalDate.of(2026, 9, 22)));
    measurement.setClientUpdatedAt(NOW.minusSeconds(60));
    measurement.setClientStampVersion(2);
    when(measurement.getVersion()).thenReturn(2);
    when(repository.findByIdAndUserId(ID, USER)).thenReturn(Optional.of(measurement));
    when(repository.saveAndFlush(measurement)).thenReturn(measurement);

    // When
    service.update(USER, ID, 2, request(null, LocalDate.of(2026, 9, 22), "71.00"));

    // Then: an unstamped replacement clears all three columns, as a direct session PUT does.
    assertThat(measurement.getClientUpdatedAt()).isNull();
    verify(repository).clearClientStamp(ID);
    verify(repository, never()).recordClientStamp(any(), any(), any());
  }

  private static BodyMeasurement measurement(UUID id, UUID userId, LocalDate date) {
    BodyMeasurement measurement = new BodyMeasurement();
    measurement.setId(id);
    measurement.setUserId(userId);
    measurement.setMeasuredOn(date);
    measurement.setWeightKg(new BigDecimal("70.00"));
    return measurement;
  }

  private static SaveBodyMeasurementRequest request(UUID id, LocalDate date, String weight) {
    return new SaveBodyMeasurementRequest(
        id, date, new BigDecimal(weight), null, null, null, null, null, null, null, null);
  }

  private static BodyMeasurementResponse response(UUID id, LocalDate date, int version) {
    return new BodyMeasurementResponse(
        id,
        date,
        new BigDecimal("70.00"),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        version,
        NOW);
  }

  private static DataIntegrityViolationException violation(String constraint, String sqlState) {
    ConstraintViolationException cause =
        new ConstraintViolationException(
            "could not execute statement",
            new SQLException("constraint refused the row", sqlState),
            constraint);
    return new DataIntegrityViolationException("write failed", cause);
  }
}
