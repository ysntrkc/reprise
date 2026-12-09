package com.reprise.export;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.http.HttpServletResponse;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.test.context.TestSecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.reprise.export.report.SymptomReportGenerator;
import com.reprise.security.CurrentUser;
import com.reprise.user.Role;

/** Filters are disabled as in AnalyticsControllerTest; the missing-principal guard answers 403. */
@WebMvcTest(controllers = ExportController.class)
@AutoConfigureMockMvc(addFilters = false)
class ExportControllerTest {

  private static final String ENDPOINT = "/api/v1/export/sessions";
  private static final CurrentUser PRINCIPAL =
      new CurrentUser(
          UUID.fromString("018f2c00-0000-7000-8000-0000000000aa"), "ada@example.com", Role.USER);
  private static final Instant NOW = Instant.parse("2026-09-27T10:00:00Z");

  @Autowired private MockMvc mockMvc;
  @MockitoBean private SessionExportService sessionExportService;
  @MockitoBean private MeasurementExportService measurementExportService;
  @MockitoBean private SessionTemplateService sessionTemplateService;
  @MockitoBean private SymptomExportService symptomExportService;
  @MockitoBean private SymptomReportGenerator symptomReportGenerator;
  @MockitoBean private ArchiveService archiveService;
  @MockitoBean private Clock clock;

  @BeforeEach
  void signIn() {
    given(clock.instant()).willReturn(NOW);
    TestSecurityContextHolder.setAuthentication(
        new UsernamePasswordAuthenticationToken(PRINCIPAL, null, List.of()));
  }

  @AfterEach
  void forgetTheCaller() {
    TestSecurityContextHolder.clearContext();
  }

  @ParameterizedTest
  @ValueSource(strings = {"SUMMARY", "FULL", ""})
  void should_rejectProfile_when_theFormatIsPdf(String profile) throws Exception {
    // Given/When/Then: presence matters, even when the parameter is blank.
    mockMvc
        .perform(get(ENDPOINT).param("format", "PDF").param("profile", profile))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("profile is not supported for PDF"));
    verifyNoInteractions(sessionExportService);
  }

  @Test
  void should_serveTheReport_when_theFormatIsPdfAndNoProfileIsSent() throws Exception {
    // Given/When: the refusal this test asserted until stream C landed is gone; the request now
    // reaches the service, which takes the report path rather than a writer
    mockMvc
        .perform(get(ENDPOINT).param("format", "PDF"))
        .andExpect(status().isOk())
        .andExpect(header().string("Content-Type", "application/pdf"))
        .andExpect(
            header()
                .string(
                    "Content-Disposition",
                    "attachment; filename=\"reprise-sessions-all_all.pdf\""));

    // Then: the profile handed down is null, not a default -- a report has no column list
    verify(sessionExportService)
        .export(
            eq(PRINCIPAL.userId()),
            eq(PRINCIPAL.email()),
            eq(ExportFormat.PDF),
            isNull(),
            isNull(),
            isNull(),
            any(OutputStream.class));
  }

  @Test
  void should_rejectAnUnknownParameter_when_aFilterIsMisspelt() throws Exception {
    // Given/When/Then
    mockMvc
        .perform(get(ENDPOINT).param("format", "CSV").param("form", "2026-06-01"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    verifyNoInteractions(sessionExportService);
  }

  @ParameterizedTest
  @CsvSource({"format,CSV", "profile,FULL", "from,2026-06-01", "to,2026-08-10"})
  void should_rejectRepeatedParameters_when_aKnownParameterAppearsTwice(String name, String value)
      throws Exception {
    // Given
    var request = get(ENDPOINT);
    if (!name.equals("format")) {
      request.param("format", "CSV");
    }
    // When/Then
    mockMvc.perform(request.param(name, value, value)).andExpect(status().isBadRequest());
    verifyNoInteractions(sessionExportService);
  }

  @ParameterizedTest
  @CsvSource({"format,XML", "format,''", "profile,SMALL", "from,2026-02-30", "to,not-a-date"})
  void should_rejectInvalidValues_when_aParameterCannotBeParsed(String name, String value)
      throws Exception {
    // Given
    var request = get(ENDPOINT);
    if (!name.equals("format")) {
      request.param("format", "CSV");
    }
    // When/Then
    mockMvc
        .perform(request.param(name, value))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    verifyNoInteractions(sessionExportService);
  }

  @Test
  void should_rejectMissingFormat_when_noFormatIsGiven() throws Exception {
    // Given/When/Then
    mockMvc.perform(get(ENDPOINT)).andExpect(status().isBadRequest());
    verifyNoInteractions(sessionExportService);
  }

  @Test
  void should_rejectToBeforeFrom_when_theRangeIsInverted() throws Exception {
    // Given/When/Then
    mockMvc
        .perform(
            get(ENDPOINT)
                .param("format", "CSV")
                .param("from", "2026-07-01")
                .param("to", "2026-06-01"))
        .andExpect(status().isBadRequest());
    verifyNoInteractions(sessionExportService);
  }

  @ParameterizedTest
  @CsvSource({"CSV,text/csv;charset=UTF-8,csv", "JSON,application/json,json"})
  void should_nameTheFileAfterTheRange_when_bothBoundsAreGiven(
      String format, String contentType, String extension) throws Exception {
    // Given/When/Then
    mockMvc
        .perform(
            get(ENDPOINT)
                .param("format", format)
                .param("from", "2026-06-01")
                .param("to", "2026-08-10"))
        .andExpect(status().isOk())
        .andExpect(
            header()
                .string(
                    "Content-Disposition",
                    "attachment; filename=\"reprise-sessions-2026-06-01_2026-08-10."
                        + extension
                        + "\""))
        .andExpect(header().string("Content-Type", contentType));
    verify(sessionExportService)
        .export(
            eq(PRINCIPAL.userId()),
            eq(PRINCIPAL.email()),
            eq(ExportFormat.from(format)),
            eq(ExportProfile.FULL),
            eq(LocalDate.of(2026, 6, 1)),
            eq(LocalDate.of(2026, 8, 10)),
            any());
  }

  @ParameterizedTest
  @CsvSource({"from,2026-06-01,2026-06-01_all", "to,2026-08-10,all_2026-08-10"})
  void should_nameAnOpenRange_when_oneBoundIsMissing(String bound, String date, String range)
      throws Exception {
    // Given/When/Then
    mockMvc
        .perform(get(ENDPOINT).param("format", "CSV").param(bound, date))
        .andExpect(status().isOk())
        .andExpect(
            header()
                .string(
                    "Content-Disposition",
                    "attachment; filename=\"reprise-sessions-" + range + ".csv\""));
    verify(sessionExportService)
        .export(
            eq(PRINCIPAL.userId()),
            eq(PRINCIPAL.email()),
            eq(ExportFormat.CSV),
            eq(ExportProfile.FULL),
            eq(bound.equals("from") ? LocalDate.parse(date) : null),
            eq(bound.equals("to") ? LocalDate.parse(date) : null),
            any());
  }

  @Test
  void should_defaultToFull_when_noProfileIsGiven() throws Exception {
    // Given/When/Then
    mockMvc
        .perform(get(ENDPOINT).param("format", "CSV"))
        .andExpect(status().isOk())
        .andExpect(
            header()
                .string(
                    "Content-Disposition",
                    "attachment; filename=\"reprise-sessions-all_all.csv\""));
    verify(sessionExportService)
        .export(
            eq(PRINCIPAL.userId()),
            eq(PRINCIPAL.email()),
            eq(ExportFormat.CSV),
            eq(ExportProfile.FULL),
            isNull(),
            isNull(),
            any());
  }

  @Test
  void should_streamTheBody_when_summaryAndLowercaseEnumsAreGiven() throws Exception {
    // Given
    byte[] bytes = "export bytes\n".getBytes(StandardCharsets.UTF_8);
    willAnswer(
            invocation -> {
              invocation.<OutputStream>getArgument(6).write(bytes);
              return null;
            })
        .given(sessionExportService)
        .export(
            eq(PRINCIPAL.userId()),
            eq(PRINCIPAL.email()),
            eq(ExportFormat.JSON),
            eq(ExportProfile.SUMMARY),
            isNull(),
            isNull(),
            any());
    // When/Then
    mockMvc
        .perform(get(ENDPOINT).param("format", "json").param("profile", "summary"))
        .andExpect(status().isOk())
        .andExpect(content().bytes(bytes));
  }

  @Test
  void should_acceptEqualBounds_when_theRangeIsOneDay() throws Exception {
    // Given/When/Then
    mockMvc
        .perform(
            get(ENDPOINT)
                .param("format", "CSV")
                .param("from", "2026-06-01")
                .param("to", "2026-06-01"))
        .andExpect(status().isOk());
  }

  @Test
  void should_leaveTheServletStreamOpen_when_exportCompletes() throws Exception {
    // Given: direct invocation observes close(), which MockHttpServletResponse does not enforce.
    HttpServletResponse response = mock(HttpServletResponse.class);
    ServletOutputStream out = mock(ServletOutputStream.class);
    given(response.getOutputStream()).willReturn(out);
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.setParameter("format", "CSV");
    // When
    new ExportController(
            sessionExportService,
            measurementExportService,
            sessionTemplateService,
            symptomExportService,
            symptomReportGenerator,
            archiveService,
            clock)
        .sessions(PRINCIPAL, request, response);
    // Then
    verify(sessionExportService)
        .export(
            PRINCIPAL.userId(),
            PRINCIPAL.email(),
            ExportFormat.CSV,
            ExportProfile.FULL,
            null,
            null,
            out);
    verify(out, never()).close();
  }

  @Test
  void should_refuseTheCaller_when_thePrincipalIsMissing() throws Exception {
    // Given
    TestSecurityContextHolder.clearContext();
    // When/Then
    mockMvc.perform(get(ENDPOINT).param("format", "CSV")).andExpect(status().isForbidden());
    verifyNoInteractions(sessionExportService);
  }

  @Test
  void should_nameTheGeneratedSessionTemplate_when_formatIsCsv() throws Exception {
    // Given/When/Then
    mockMvc
        .perform(get("/api/v1/export/sessions/template").param("format", "CSV"))
        .andExpect(status().isOk())
        .andExpect(header().string("Content-Type", "text/csv;charset=UTF-8"))
        .andExpect(
            header()
                .string(
                    "Content-Disposition",
                    "attachment; filename=\"reprise-session-template.csv\""));
    verify(sessionTemplateService).write(eq(ExportFormat.CSV), any(OutputStream.class));
  }

  @Test
  void should_rejectProfile_when_requestingASessionTemplate() throws Exception {
    // Given/When/Then
    mockMvc
        .perform(
            get("/api/v1/export/sessions/template")
                .param("format", "CSV")
                .param("profile", "SUMMARY"))
        .andExpect(status().isBadRequest());
    verifyNoInteractions(sessionTemplateService);
  }

  @Test
  void should_rejectPdf_when_requestingASessionTemplate() throws Exception {
    // Given/When/Then
    mockMvc
        .perform(get("/api/v1/export/sessions/template").param("format", "PDF"))
        .andExpect(status().isBadRequest());
    verifyNoInteractions(sessionTemplateService);
  }

  @Test
  void should_rejectEveryQueryParameter_when_archiveHasNone() throws Exception {
    // Given/When/Then
    mockMvc
        .perform(get("/api/v1/export/archive").param("anything", "1"))
        .andExpect(status().isBadRequest())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(header().doesNotExist("Content-Disposition"))
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    verifyNoInteractions(archiveService);
  }

  @Test
  void should_serveArchive_when_requestHasNoParameters() throws Exception {
    // Given
    byte[] zipBytes = new byte[] {0x50, 0x4b, 0x03, 0x04, 0x05};
    given(archiveService.generate(PRINCIPAL.userId())).willReturn(zipBytes);

    // When/Then
    mockMvc
        .perform(get("/api/v1/export/archive"))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(header().string("Content-Type", "application/zip"))
        .andExpect(
            header()
                .string(
                    "Content-Disposition",
                    "attachment; filename=\"reprise-archive-2026-09-27.zip\""))
        .andExpect(content().bytes(zipBytes));

    verify(archiveService).generate(PRINCIPAL.userId());
  }

  @Test
  void should_refuseArchiveCaller_when_principalIsMissing() throws Exception {
    // Given
    TestSecurityContextHolder.clearContext();

    // When/Then
    mockMvc
        .perform(get("/api/v1/export/archive"))
        .andExpect(status().isForbidden())
        .andExpect(header().string("Cache-Control", "no-store"));

    verifyNoInteractions(archiveService);
  }
}
