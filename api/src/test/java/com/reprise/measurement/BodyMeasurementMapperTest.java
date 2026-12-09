package com.reprise.measurement;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;

import com.reprise.measurement.dto.request.SaveBodyMeasurementRequest;

/**
 * CLAUDE.md says not to test generated mappers; {@code update} is the exception because its
 * contract is a configuration choice, not mapping logic: a PUT replaces, so a null in the request
 * must clear the column (MapStruct's {@code IGNORE} strategy would silently keep it), and identity,
 * ownership and tombstone are never the request's to write.
 */
class BodyMeasurementMapperTest {

  private static final UUID ID = UUID.fromString("0199a1b2-c3d4-7000-8000-000000000001");
  private static final UUID OWNER = UUID.fromString("018f2c00-0000-7000-8000-0000000000aa");
  private static final Instant DELETED_AT = Instant.parse("2026-09-20T08:00:00Z");

  private final BodyMeasurementMapper mapper = Mappers.getMapper(BodyMeasurementMapper.class);

  @Test
  void should_clearEveryNullableField_when_theRequestLeavesItNull() {
    // Given: a row holding a value in every column
    BodyMeasurement measurement = filled();
    SaveBodyMeasurementRequest request =
        new SaveBodyMeasurementRequest(
            null, LocalDate.of(2026, 9, 22), null, null, null, null, null, null, null, null, null);

    // When
    mapper.update(request, measurement);

    // Then: null is "clear", never "leave unchanged"
    assertThat(measurement.getMeasuredOn()).isEqualTo(LocalDate.of(2026, 9, 22));
    assertThat(measurement.getWeightKg()).isNull();
    assertThat(measurement.getBodyFatPercent()).isNull();
    assertThat(measurement.getWaistCm()).isNull();
    assertThat(measurement.getChestCm()).isNull();
    assertThat(measurement.getHipCm()).isNull();
    assertThat(measurement.getArmCm()).isNull();
    assertThat(measurement.getThighCm()).isNull();
    assertThat(measurement.getNeckCm()).isNull();
    assertThat(measurement.getNote()).isNull();
  }

  @Test
  void should_copyEveryFieldToItsOwnProperty_when_everyValueIsDistinct() {
    // Given
    BodyMeasurement measurement = new BodyMeasurement();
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
    mapper.update(request, measurement);

    // Then
    assertThat(measurement.getWeightKg()).isEqualTo(new BigDecimal("70.01"));
    assertThat(measurement.getBodyFatPercent()).isEqualTo(new BigDecimal("20.1"));
    assertThat(measurement.getWaistCm()).isEqualTo(new BigDecimal("81.2"));
    assertThat(measurement.getChestCm()).isEqualTo(new BigDecimal("92.3"));
    assertThat(measurement.getHipCm()).isEqualTo(new BigDecimal("95.4"));
    assertThat(measurement.getArmCm()).isEqualTo(new BigDecimal("35.5"));
    assertThat(measurement.getThighCm()).isEqualTo(new BigDecimal("55.6"));
    assertThat(measurement.getNeckCm()).isEqualTo(new BigDecimal("40.7"));
    assertThat(measurement.getNote()).isEqualTo("every field distinct");
  }

  @Test
  void should_leaveIdentityOwnershipAndTombstoneAlone_when_theRequestCarriesAnotherId() {
    // Given: a request id that differs from the row's, as a create body carries one
    BodyMeasurement measurement = filled();
    SaveBodyMeasurementRequest request =
        new SaveBodyMeasurementRequest(
            UUID.randomUUID(),
            LocalDate.of(2026, 9, 22),
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);

    // When
    mapper.update(request, measurement);

    // Then
    assertThat(measurement.getId()).isEqualTo(ID);
    assertThat(measurement.getUserId()).isEqualTo(OWNER);
    assertThat(measurement.getDeletedAt()).isEqualTo(DELETED_AT);
    assertThat(measurement.getUpdatedAt()).isNull();
    assertThat(measurement.getVersion()).isNull();
  }

  private static BodyMeasurement filled() {
    BodyMeasurement measurement = new BodyMeasurement();
    measurement.setId(ID);
    measurement.setUserId(OWNER);
    measurement.setDeletedAt(DELETED_AT);
    measurement.setMeasuredOn(LocalDate.of(2026, 9, 1));
    measurement.setWeightKg(new BigDecimal("70.00"));
    measurement.setBodyFatPercent(new BigDecimal("18.0"));
    measurement.setWaistCm(new BigDecimal("80.0"));
    measurement.setChestCm(new BigDecimal("90.0"));
    measurement.setHipCm(new BigDecimal("95.0"));
    measurement.setArmCm(new BigDecimal("35.0"));
    measurement.setThighCm(new BigDecimal("55.0"));
    measurement.setNeckCm(new BigDecimal("40.0"));
    measurement.setNote("before");
    return measurement;
  }
}
