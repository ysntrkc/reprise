package com.reprise.importer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;

import com.reprise.AbstractIntegrationTest;
import com.reprise.security.CurrentUser;
import com.reprise.user.Role;

@AutoConfigureMockMvc
class MeasurementExportRoundTripIT extends AbstractIntegrationTest {

  @Autowired private MockMvc mockMvc;

  @Test
  void should_roundTripEveryOwnedMeasurementValue_withScaleIntact() throws Exception {
    // Given: two real users on the same date; only the caller's row may leave the server.
    UUID mine = fixture.user().id();
    UUID theirs = fixture.user().id();
    fixture.measurement(
        mine,
        LocalDate.of(2026, 9, 22),
        new BigDecimal("62.50"),
        new BigDecimal("18.5"),
        new BigDecimal("81.1"),
        new BigDecimal("92.2"),
        new BigDecimal("94.3"),
        new BigDecimal("31.4"),
        new BigDecimal("52.5"),
        new BigDecimal("34.6"),
        "morning, before breakfast");
    fixture.measurement(
        theirs,
        LocalDate.of(2026, 9, 22),
        new BigDecimal("99.99"),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        "must not leave");

    // When
    String csv =
        mockMvc
            .perform(
                get("/api/v1/export/measurements")
                    .param("format", "CSV")
                    .with(authentication(token(mine))))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();

    // Then: parse emitted RFC 4180 records and compare each named cell.
    List<CsvReader.CsvRecord> records = CsvReader.read(csv);
    assertThat(records).hasSize(2);
    Map<String, String> cells = cells(records.get(0).fields(), records.get(1).fields());
    assertThat(cells)
        .containsEntry("measured_on", "2026-09-22")
        .containsEntry("weight_kg", "62.50")
        .containsEntry("body_fat_percent", "18.5")
        .containsEntry("waist_cm", "81.1")
        .containsEntry("chest_cm", "92.2")
        .containsEntry("hip_cm", "94.3")
        .containsEntry("arm_cm", "31.4")
        .containsEntry("thigh_cm", "52.5")
        .containsEntry("neck_cm", "34.6")
        .containsEntry("note", "morning, before breakfast");
    assertThat(csv).doesNotContain("99.99", "must not leave");
  }

  private static Map<String, String> cells(List<String> headers, List<String> values) {
    Map<String, String> cells = new LinkedHashMap<>();
    for (int i = 0; i < headers.size(); i++) {
      cells.put(headers.get(i), values.get(i));
    }
    return cells;
  }

  private static UsernamePasswordAuthenticationToken token(UUID userId) {
    return new UsernamePasswordAuthenticationToken(
        new CurrentUser(userId, "measurement-export@example.com", Role.USER), null, List.of());
  }
}
