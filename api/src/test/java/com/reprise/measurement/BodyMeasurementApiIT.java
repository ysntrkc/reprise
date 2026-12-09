package com.reprise.measurement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.measurement.dto.request.SaveBodyMeasurementRequest;
import com.reprise.security.CurrentUser;
import com.reprise.user.Role;

@AutoConfigureMockMvc
@Import(BodyMeasurementApiIT.ForeignKeyProbeController.class)
class BodyMeasurementApiIT extends AbstractIntegrationTest {

  private static final String COLLECTION = "/api/v1/body-measurements";
  private static final String EXPORT = "/api/v1/export/measurements";
  private static final LocalDate SHARED_DATE = LocalDate.of(2026, 9, 20);

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcTemplate jdbc;

  private UUID userA;
  private UUID userB;
  private UUID measurementA;
  private UUID measurementB;

  @BeforeEach
  void createTwoRealUsersWithMeasurementsOnTheSameDate() {
    userA = fixture.user().id();
    userB = fixture.user().id();
    measurementA = insertMeasurement(userA, SHARED_DATE, "80.00", "A unchanged");
    measurementB = insertMeasurement(userB, SHARED_DATE, "99.00", "B unchanged");
  }

  @Test
  void should_neverExposeOrMutateAnotherUsersMeasurement_when_everyEndpointIsCalled()
      throws Exception {
    // Given: two real users have rows on the same date.

    // When/Then: A's list contains A and not B.
    String list =
        mockMvc
            .perform(get(COLLECTION).with(as(userA)))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertThat(list).contains(measurementA.toString());
    assertThat(list).doesNotContain(measurementB.toString());

    // And: A cannot read B's row directly.
    mockMvc
        .perform(get(COLLECTION + "/{id}", measurementB).with(as(userA)))
        .andExpect(status().isNotFound());

    // And: A cannot update B's row, even with B's current version.
    mockMvc
        .perform(
            put(COLLECTION + "/{id}", measurementB)
                .with(as(userA))
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"measuredOn\":\"2026-09-20\",\"weightKg\":88.00,"
                        + "\"note\":\"A tried to change B\"}"))
        .andExpect(status().isNotFound());

    // And: A cannot delete B's row.
    mockMvc
        .perform(delete(COLLECTION + "/{id}", measurementB).header("If-Match", "0").with(as(userA)))
        .andExpect(status().isNotFound());

    // And: A's series contains only A's point.
    mockMvc
        .perform(get(COLLECTION + "/series").param("field", "weightKg").with(as(userA)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.points.length()").value(1))
        .andExpect(jsonPath("$.points[0].value").value(80.00));

    // And: A's export contains A's value and never B's.
    String export =
        mockMvc
            .perform(get(EXPORT).param("format", "CSV").with(as(userA)))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertThat(export).contains("80.00");
    assertThat(export).doesNotContain("99.00");

    // Then: B's row is unchanged after every attempted operation.
    Map<String, Object> b =
        jdbc.queryForMap(
            """
            SELECT user_id, measured_on, weight_kg, note, version, deleted_at
            FROM body_measurements
            WHERE id = ?
            """,
            measurementB);
    assertThat(b.get("user_id").toString()).isEqualTo(userB.toString());
    assertThat(((java.sql.Date) b.get("measured_on")).toLocalDate()).isEqualTo(SHARED_DATE);
    assertThat(b.get("weight_kg")).isEqualTo(new BigDecimal("99.00"));
    assertThat(b.get("note")).isEqualTo("B unchanged");
    // 0, not V5's DEFAULT 1: V9 reset every version default to 0 so a hand-inserted row does
    // not start one version ahead of an application-created one.
    assertThat(b.get("version")).isEqualTo(0);
    assertThat(b.get("deleted_at")).isNull();
  }

  @Test
  void should_freeTheDate_when_theExistingMeasurementIsSoftDeleted() throws Exception {
    // Given
    LocalDate date = LocalDate.of(2026, 9, 21);
    UUID first = UuidV7.generate();
    UUID second = UuidV7.generate();
    UUID replacement = UuidV7.generate();

    mockMvc
        .perform(
            post(COLLECTION)
                .with(as(userA))
                .contentType(MediaType.APPLICATION_JSON)
                .content(createBody(first, date, "81.00")))
        .andExpect(status().isCreated());

    // When: the real partial unique index sees a second live row for the same user and date.
    mockMvc
        .perform(
            post(COLLECTION)
                .with(as(userA))
                .contentType(MediaType.APPLICATION_JSON)
                .content(createBody(second, date, "82.00")))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.type").value("https://reprise.io/errors/duplicate-resource"));

    // And: the first row is tombstoned.
    mockMvc
        .perform(delete(COLLECTION + "/{id}", first).header("If-Match", "0").with(as(userA)))
        .andExpect(status().isNoContent());

    // Then: deleted_at IS NULL no longer includes the first row, so the date is accepted again.
    mockMvc
        .perform(
            post(COLLECTION)
                .with(as(userA))
                .contentType(MediaType.APPLICATION_JSON)
                .content(createBody(replacement, date, "83.00")))
        .andExpect(status().isCreated());

    assertThat(
            jdbc.queryForObject(
                """
                SELECT count(*) FROM body_measurements
                WHERE user_id = ? AND measured_on = ? AND deleted_at IS NULL
                """,
                Long.class,
                userA,
                date))
        .isEqualTo(1L);
  }

  @Test
  void should_notReportDuplicateResource_when_sameTableViolatesItsForeignKey() throws Exception {
    // Given/When: the probe invokes the real service and body_measurements table with a user id
    // that does not exist, so fk_body_measurements_user—not the unique index—refuses the flush.
    mockMvc
        .perform(post("/test/body-measurements/foreign-key").with(as(userA)))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
        .andExpect(jsonPath("$.type").value("https://reprise.io/errors/internal-error"));
  }

  private UUID insertMeasurement(UUID userId, LocalDate date, String weight, String note) {
    UUID id = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO body_measurements
          (id, user_id, measured_on, weight_kg, note)
        VALUES (?, ?, ?, ?::numeric, ?)
        """,
        id,
        userId,
        date,
        weight,
        note);
    return id;
  }

  private static String createBody(UUID id, LocalDate date, String weight) {
    return "{\"id\":\"" + id + "\",\"measuredOn\":\"" + date + "\",\"weightKg\":" + weight + "}";
  }

  private static RequestPostProcessor as(UUID userId) {
    CurrentUser principal = new CurrentUser(userId, userId + "@example.com", Role.USER);
    return authentication(
        new UsernamePasswordAuthenticationToken(principal, null, java.util.List.of()));
  }

  @RestController
  static class ForeignKeyProbeController {

    private static final UUID MISSING_USER =
        UUID.fromString("0199a1b2-c3d4-7000-8000-ffffffffffff");

    private final BodyMeasurementService service;

    ForeignKeyProbeController(BodyMeasurementService service) {
      this.service = service;
    }

    @PostMapping("/test/body-measurements/foreign-key")
    void violateForeignKey() {
      service.create(
          MISSING_USER,
          new SaveBodyMeasurementRequest(
              UuidV7.generate(),
              LocalDate.of(2026, 9, 19),
              new BigDecimal("70.00"),
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              null));
    }
  }
}
