package com.reprise.measurement;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.measurement.dto.response.MeasurementExportRow;

class BodyMeasurementExportRowsIT extends AbstractIntegrationTest {

  @Autowired private BodyMeasurementRepository repository;
  @Autowired private JdbcTemplate jdbc;

  @Test
  void should_projectEveryNamedValue_when_exportingOwnedLiveMeasurements() {
    // Given
    UUID userId = fixture.user().id();
    UUID secondUserId = fixture.user().id();
    insert(
        userId,
        LocalDate.of(2026, 9, 20),
        new BigDecimal("62.50"),
        new BigDecimal("18.5"),
        new BigDecimal("81.1"),
        new BigDecimal("92.2"),
        new BigDecimal("94.3"),
        new BigDecimal("31.4"),
        new BigDecimal("52.5"),
        new BigDecimal("34.6"),
        "projection",
        null);
    insert(
        userId,
        LocalDate.of(2026, 9, 19),
        new BigDecimal("11.11"),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        "before range",
        null);
    insert(
        userId,
        LocalDate.of(2026, 9, 21),
        new BigDecimal("22.22"),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        "after range",
        null);
    insert(
        userId,
        LocalDate.of(2026, 9, 20),
        new BigDecimal("33.33"),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        "tombstone",
        Instant.parse("2026-09-22T00:00:00Z"));
    insert(
        secondUserId,
        LocalDate.of(2026, 9, 20),
        new BigDecimal("44.44"),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        "other owner",
        null);

    // When
    List<MeasurementExportRow> rows =
        repository.exportRows(userId, LocalDate.of(2026, 9, 20), LocalDate.of(2026, 9, 20));

    // Then: the range is inclusive and every same-typed projected component keeps its identity.
    assertThat(rows)
        .containsExactly(
            new MeasurementExportRow(
                LocalDate.of(2026, 9, 20),
                new BigDecimal("62.50"),
                new BigDecimal("18.5"),
                new BigDecimal("81.1"),
                new BigDecimal("92.2"),
                new BigDecimal("94.3"),
                new BigDecimal("31.4"),
                new BigDecimal("52.5"),
                new BigDecimal("34.6"),
                "projection"));
  }

  private void insert(
      UUID userId,
      LocalDate measuredOn,
      BigDecimal weightKg,
      BigDecimal bodyFatPercent,
      BigDecimal waistCm,
      BigDecimal chestCm,
      BigDecimal hipCm,
      BigDecimal armCm,
      BigDecimal thighCm,
      BigDecimal neckCm,
      String note,
      Instant deletedAt) {
    jdbc.update(
        """
        INSERT INTO body_measurements (
            id, user_id, measured_on, weight_kg, body_fat_percent,
            waist_cm, chest_cm, hip_cm, arm_cm, thigh_cm, neck_cm, note, deleted_at)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """,
        UuidV7.generate(),
        userId,
        measuredOn,
        weightKg,
        bodyFatPercent,
        waistCm,
        chestCm,
        hipCm,
        armCm,
        thighCm,
        neckCm,
        note,
        deletedAt == null ? null : Timestamp.from(deletedAt));
  }
}
