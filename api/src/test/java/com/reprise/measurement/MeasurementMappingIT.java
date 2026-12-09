package com.reprise.measurement;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;

class MeasurementMappingIT extends AbstractIntegrationTest {

  @Autowired private BodyMeasurementRepository repository;
  @Autowired private JdbcTemplate jdbc;

  @Test
  void should_writeEveryNumericValueToItsNamedColumn_when_aMeasurementIsSaved() {
    // Given: every numeric column receives a distinct value. Six columns share numeric(5,1), so
    // repeated values would let two @Column names be swapped without this test noticing.
    UUID userId = fixture.user().id();
    BodyMeasurement measurement = new BodyMeasurement();
    measurement.setId(UuidV7.generate());
    measurement.setUserId(userId);
    measurement.setMeasuredOn(LocalDate.of(2026, 9, 20));
    measurement.setWeightKg(new BigDecimal("123.45"));
    measurement.setBodyFatPercent(new BigDecimal("67.8"));
    measurement.setWaistCm(new BigDecimal("101.1"));
    measurement.setChestCm(new BigDecimal("102.2"));
    measurement.setHipCm(new BigDecimal("103.3"));
    measurement.setArmCm(new BigDecimal("104.4"));
    measurement.setThighCm(new BigDecimal("105.5"));
    measurement.setNeckCm(new BigDecimal("106.6"));
    measurement.setNote("mapping guard");

    // When
    repository.saveAndFlush(measurement);

    // Then: read BY NAME through JDBC. An entity round trip is insufficient because a swapped
    // setter/getter pair would write and read the same wrong column.
    Map<String, Object> row =
        jdbc.queryForMap(
            """
            SELECT weight_kg, body_fat_percent, waist_cm, chest_cm,
                   hip_cm, arm_cm, thigh_cm, neck_cm
            FROM body_measurements
            WHERE id = ?
            """,
            measurement.getId());

    assertThat(row.get("weight_kg")).isEqualTo(new BigDecimal("123.45"));
    assertThat(row.get("body_fat_percent")).isEqualTo(new BigDecimal("67.8"));
    assertThat(row.get("waist_cm")).isEqualTo(new BigDecimal("101.1"));
    assertThat(row.get("chest_cm")).isEqualTo(new BigDecimal("102.2"));
    assertThat(row.get("hip_cm")).isEqualTo(new BigDecimal("103.3"));
    assertThat(row.get("arm_cm")).isEqualTo(new BigDecimal("104.4"));
    assertThat(row.get("thigh_cm")).isEqualTo(new BigDecimal("105.5"));
    assertThat(row.get("neck_cm")).isEqualTo(new BigDecimal("106.6"));
  }
}
