package com.reprise.measurement;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.test.context.TestSecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.reprise.common.dto.CursorPage;
import com.reprise.exception.DuplicateResourceException;
import com.reprise.exception.VersionConflictException;
import com.reprise.measurement.dto.response.BodyMeasurementResponse;
import com.reprise.security.CurrentUser;
import com.reprise.user.Role;

@WebMvcTest(controllers = BodyMeasurementController.class)
@AutoConfigureMockMvc(addFilters = false)
class BodyMeasurementControllerTest {

  private static final UUID USER = UUID.fromString("018f2c00-0000-7000-8000-0000000000aa");
  private static final UUID ID = UUID.fromString("0199a1b2-c3d4-7000-8000-000000000001");
  private static final Instant NOW = Instant.parse("2026-09-22T12:00:00Z");
  private static final String COLLECTION = "/api/v1/body-measurements";
  private static final String ONE = "/api/v1/body-measurements/{id}";

  @Autowired private MockMvc mockMvc;
  @MockitoBean private BodyMeasurementService service;
  @MockitoBean private Clock clock;

  @BeforeEach
  void signIn() {
    given(clock.instant()).willReturn(NOW);
    given(clock.getZone()).willReturn(ZoneOffset.UTC);
    TestSecurityContextHolder.setAuthentication(
        new UsernamePasswordAuthenticationToken(
            new CurrentUser(USER, "ada@example.com", Role.USER), null, List.of()));
  }

  @AfterEach
  void forgetTheCaller() {
    TestSecurityContextHolder.clearContext();
  }

  @Test
  void should_returnNewestFirstPage_when_listing() throws Exception {
    // Given
    given(service.list(USER, null, null, null, 0))
        .willReturn(new CursorPage<>(List.of(response()), null, false));

    // When/Then
    mockMvc
        .perform(get(COLLECTION))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].id").value(ID.toString()));
  }

  @Test
  void should_return400ListingValidFields_when_seriesFieldIsUnknown() throws Exception {
    // Given/When/Then
    mockMvc
        .perform(get(COLLECTION + "/series").param("field", "weight"))
        .andExpect(status().isBadRequest())
        .andExpect(
            jsonPath("$.detail")
                .value(
                    "field must be one of weightKg, bodyFatPercent, waistCm, chestCm, "
                        + "hipCm, armCm, thighCm, neckCm"));
    verify(service, never()).series(any(), any(), any(), any());
  }

  @Test
  void should_return400_when_seriesParameterIsMisspelt() throws Exception {
    // Given/When/Then
    mockMvc
        .perform(get(COLLECTION + "/series").param("field", "weightKg").param("form", "2026-01-01"))
        .andExpect(status().isBadRequest());
    verify(service, never()).series(any(), any(), any(), any());
  }

  @Test
  void should_returnOneMeasurement_when_idIsOwned() throws Exception {
    // Given
    given(service.get(USER, ID)).willReturn(response());

    // When/Then
    mockMvc
        .perform(get(ONE, ID))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.weightKg").value(70.25));
  }

  @Test
  void should_return201WithLocation_when_measurementIsCreated() throws Exception {
    // Given
    given(service.create(eq(USER), any())).willReturn(response());

    // When/Then
    mockMvc
        .perform(
            post(COLLECTION).contentType(MediaType.APPLICATION_JSON).content(validCreateBody()))
        .andExpect(status().isCreated())
        .andExpect(header().string("Location", COLLECTION + "/" + ID));
  }

  @Test
  void should_return400_when_createOmitsClientSuppliedId() throws Exception {
    // Given/When/Then
    mockMvc
        .perform(
            post(COLLECTION)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"measuredOn\":\"2026-09-22\",\"weightKg\":70.25}"))
        .andExpect(status().isBadRequest());
    verify(service, never()).create(any(), any());
  }

  @Test
  void should_return400_when_noteIsTheOnlyRecordedValue() throws Exception {
    // Given/When/Then
    mockMvc
        .perform(
            post(COLLECTION)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"id\":\""
                        + ID
                        + "\",\"measuredOn\":\"2026-09-22\",\"note\":\"nothing measured\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("measuredValues"));
    verify(service, never()).create(any(), any());
  }

  /**
   * The only place anything proves the {@code Clock} the future-date rule reads is the application
   * bean rather than the ambient system clock. {@code SaveBodyMeasurementRequestTest} builds the
   * validator by hand through its own {@code ConstraintValidatorFactory}, so it cannot speak to how
   * Spring assembles one; here the validator is constructed by the real context, and the date
   * rejected below is in the future only according to the stubbed bean.
   *
   * <p><b>This case overrides the class-wide {@code NOW}</b>, which is the day the suite was
   * written, and re-stubs the clock in the past. With {@code NOW} left alone the posted date would
   * be in the future under the ambient clock too, and the assertion would hold whether or not the
   * bean were consulted — the first draft of this test made exactly that mistake and passed with
   * the validator mutated to {@code LocalDate.now()}. With a past instant, that mutation accepts
   * the request and this test fails, which is the whole point of it.
   */
  @Test
  void should_return400_when_measuredOnIsAfterTheClockBeansDate() throws Exception {
    // Given
    given(clock.instant()).willReturn(Instant.parse("2026-03-14T12:00:00Z"));

    // When/Then
    mockMvc
        .perform(
            post(COLLECTION)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"id\":\"" + ID + "\",\"measuredOn\":\"2026-03-16\",\"weightKg\":70.00}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("measuredOn"))
        .andExpect(jsonPath("$.errors[0].message").value("must not be in the future"));
    verify(service, never()).create(any(), any());
  }

  @Test
  void should_return400_when_scaleWouldBeTruncatedByTheColumn() throws Exception {
    // Given/When/Then
    mockMvc
        .perform(
            post(COLLECTION)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"id\":\"" + ID + "\",\"measuredOn\":\"2026-09-22\",\"weightKg\":70.123}"))
        .andExpect(status().isBadRequest());
    verify(service, never()).create(any(), any());
  }

  @Test
  void should_return200_when_measurementIsFullyReplaced() throws Exception {
    // Given
    given(service.update(eq(USER), eq(ID), eq(2), any())).willReturn(response());

    // When/Then
    mockMvc
        .perform(
            put(ONE, ID)
                .header("If-Match", "2")
                .contentType(MediaType.APPLICATION_JSON)
                .content(validPutBody()))
        .andExpect(status().isOk());
  }

  @Test
  void should_return400_when_ifMatchIsMissingOnPut() throws Exception {
    // Given/When/Then
    mockMvc
        .perform(put(ONE, ID).contentType(MediaType.APPLICATION_JSON).content(validPutBody()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("If-Match header is required"));
    verify(service, never()).update(any(), any(), any(Integer.class), any());
  }

  @Test
  void should_returnDuplicateResourceType_when_putCollidesWithAnotherDateRow() throws Exception {
    // Given
    given(service.update(eq(USER), eq(ID), eq(2), any()))
        .willThrow(new DuplicateResourceException("A measurement already exists for that date"));

    // When/Then
    mockMvc
        .perform(
            put(ONE, ID)
                .header("If-Match", "2")
                .contentType(MediaType.APPLICATION_JSON)
                .content(validPutBody()))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.type").value("https://reprise.io/errors/duplicate-resource"));
  }

  @Test
  void should_returnVersionConflictType_when_putUsesAStaleVersion() throws Exception {
    // Given
    given(service.update(eq(USER), eq(ID), eq(2), any()))
        .willThrow(new VersionConflictException("Body measurement changed", 3));

    // When/Then
    mockMvc
        .perform(
            put(ONE, ID)
                .header("If-Match", "2")
                .contentType(MediaType.APPLICATION_JSON)
                .content(validPutBody()))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.type").value("https://reprise.io/errors/version-conflict"));
  }

  @Test
  void should_return204_when_measurementIsSoftDeleted() throws Exception {
    // Given/When/Then
    mockMvc.perform(delete(ONE, ID).header("If-Match", "3")).andExpect(status().isNoContent());
    verify(service).delete(USER, ID, 3);
  }

  @Test
  void should_return400_when_deleteOmitsIfMatch() throws Exception {
    // Given/When/Then: a delete from a stale screen must not remove a row edited elsewhere
    mockMvc
        .perform(delete(ONE, ID))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("If-Match header is required"));
    verifyNoInteractions(service);
  }

  private static String validCreateBody() {
    return "{\"id\":\"" + ID + "\",\"measuredOn\":\"2026-09-22\",\"weightKg\":70.25}";
  }

  private static String validPutBody() {
    return "{\"measuredOn\":\"2026-09-22\",\"weightKg\":70.25}";
  }

  private static BodyMeasurementResponse response() {
    return new BodyMeasurementResponse(
        ID,
        LocalDate.of(2026, 9, 22),
        new BigDecimal("70.25"),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        2,
        NOW);
  }
}
