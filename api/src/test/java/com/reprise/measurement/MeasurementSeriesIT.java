package com.reprise.measurement;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.measurement.dto.response.MeasurementSeriesResponse;

class MeasurementSeriesIT extends AbstractIntegrationTest {

  @Autowired private BodyMeasurementService service;
  @Autowired private JdbcTemplate jdbc;

  @Test
  void should_returnAscendingNonNullLivePoints_when_seriesIsRequested() {
    // Given
    UUID userId = fixture.user().id();
    insert(userId, LocalDate.of(2026, 9, 4), "72.00", null, false);
    insert(userId, LocalDate.of(2026, 9, 1), "70.00", null, false);
    insert(userId, LocalDate.of(2026, 9, 2), null, "80.0", false);
    insert(userId, LocalDate.of(2026, 9, 3), "999.00", null, true);

    // When
    MeasurementSeriesResponse response =
        service.series(userId, MeasurementField.WEIGHT_KG, null, null);

    // Then: no zero for the null row, no tombstone, and oldest first.
    assertThat(response.field()).isEqualTo("weightKg");
    assertThat(response.unit()).isEqualTo("kg");
    assertThat(response.points())
        .containsExactly(
            new MeasurementSeriesResponse.Point(LocalDate.of(2026, 9, 1), new BigDecimal("70.00")),
            new MeasurementSeriesResponse.Point(LocalDate.of(2026, 9, 4), new BigDecimal("72.00")));
  }

  private void insert(UUID userId, LocalDate date, String weight, String waist, boolean deleted) {
    jdbc.update(
        """
        INSERT INTO body_measurements
          (id, user_id, measured_on, weight_kg, waist_cm, deleted_at)
        VALUES (?, ?, ?, ?::numeric, ?::numeric,
                CASE WHEN ? THEN now() ELSE NULL END)
        """,
        UuidV7.generate(),
        userId,
        date,
        weight,
        waist,
        deleted);
  }
}
