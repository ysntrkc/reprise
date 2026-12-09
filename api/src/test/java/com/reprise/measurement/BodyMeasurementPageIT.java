package com.reprise.measurement;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.dto.CursorPage;
import com.reprise.common.util.UuidV7;
import com.reprise.measurement.dto.response.BodyMeasurementResponse;

class BodyMeasurementPageIT extends AbstractIntegrationTest {

  @Autowired private BodyMeasurementService service;
  @Autowired private JdbcTemplate jdbc;

  @Test
  void should_listAnUnboundedFirstPageInDescendingDateOrder() {
    // Given
    UUID userId = fixture.user().id();
    insert(userId, LocalDate.of(2026, 9, 20), "70.00");
    insert(userId, LocalDate.of(2026, 9, 22), "72.00");
    insert(userId, LocalDate.of(2026, 9, 21), "71.00");

    // When: a first page has neither date bounds nor a cursor position.
    CursorPage<BodyMeasurementResponse> page = service.list(userId, null, null, null, 50);

    // Then
    assertThat(page.items())
        .extracting(BodyMeasurementResponse::measuredOn)
        .containsExactly(
            LocalDate.of(2026, 9, 22), LocalDate.of(2026, 9, 21), LocalDate.of(2026, 9, 20));
  }

  private void insert(UUID userId, LocalDate measuredOn, String weightKg) {
    jdbc.update(
        "INSERT INTO body_measurements (id, user_id, measured_on, weight_kg) VALUES (?, ?, ?, ?)",
        UuidV7.generate(),
        userId,
        measuredOn,
        new BigDecimal(weightKg));
  }
}
