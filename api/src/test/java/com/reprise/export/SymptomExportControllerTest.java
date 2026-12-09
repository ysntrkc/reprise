package com.reprise.export;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.test.context.TestSecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.reprise.export.report.SymptomReportGenerator;
import com.reprise.security.CurrentUser;
import com.reprise.user.Role;

@WebMvcTest(controllers = ExportController.class)
@AutoConfigureMockMvc(addFilters = false)
class SymptomExportControllerTest {

  private static final String ENDPOINT = "/api/v1/export/symptoms";
  private static final CurrentUser PRINCIPAL =
      new CurrentUser(
          UUID.fromString("018f2c00-0000-7000-8000-0000000000aa"), "ada@example.com", Role.USER);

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
    TestSecurityContextHolder.setAuthentication(
        new UsernamePasswordAuthenticationToken(PRINCIPAL, null, List.of()));
  }

  @AfterEach
  void forgetTheCaller() {
    TestSecurityContextHolder.clearContext();
  }

  @ParameterizedTest
  @ValueSource(strings = {"CSV", "JSON", "PDF"})
  void should_markEveryFormatNoStore_when_exportingSymptoms(String format) throws Exception {
    // Given
    ExportFormat exportFormat = ExportFormat.valueOf(format);
    byte[] sample =
        exportFormat == ExportFormat.PDF
            ? "%PDF-sample".getBytes(UTF_8)
            : "sample-bytes".getBytes(UTF_8);
    if (exportFormat == ExportFormat.PDF) {
      given(symptomReportGenerator.generate(PRINCIPAL.userId(), null, null)).willReturn(sample);
    } else {
      given(symptomExportService.generateFlat(PRINCIPAL.userId(), exportFormat, null, null))
          .willReturn(sample);
    }

    // When/Then
    mockMvc
        .perform(get(ENDPOINT).param("format", format))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(
            header()
                .string(
                    "Content-Disposition",
                    "attachment; filename=\"reprise-symptoms-all_all."
                        + exportFormat.extension()
                        + "\""))
        .andExpect(header().string("Content-Type", exportFormat.contentType()))
        .andExpect(content().bytes(sample));

    if (exportFormat == ExportFormat.PDF) {
      verify(symptomReportGenerator).generate(PRINCIPAL.userId(), null, null);
    } else {
      verify(symptomExportService).generateFlat(PRINCIPAL.userId(), exportFormat, null, null);
    }
  }

  @Test
  void should_nameFileWithDateBounds_when_fromAndToAreGiven() throws Exception {
    // Given
    LocalDate from = LocalDate.parse("2026-09-01");
    LocalDate to = LocalDate.parse("2026-09-15");
    byte[] sample = "csv-data".getBytes(UTF_8);
    given(symptomExportService.generateFlat(PRINCIPAL.userId(), ExportFormat.CSV, from, to))
        .willReturn(sample);

    // When/Then
    mockMvc
        .perform(
            get(ENDPOINT)
                .param("format", "CSV")
                .param("from", "2026-09-01")
                .param("to", "2026-09-15"))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(
            header()
                .string(
                    "Content-Disposition",
                    "attachment; filename=\"reprise-symptoms-2026-09-01_2026-09-15.csv\""))
        .andExpect(header().string("Content-Type", "text/csv;charset=UTF-8"))
        .andExpect(content().bytes(sample));

    verify(symptomExportService).generateFlat(PRINCIPAL.userId(), ExportFormat.CSV, from, to);
  }

  @Test
  void should_nameFileWithSingleBound_when_onlyFromIsGiven() throws Exception {
    // Given
    LocalDate from = LocalDate.parse("2026-09-01");
    byte[] sample = "json-data".getBytes(UTF_8);
    given(symptomExportService.generateFlat(PRINCIPAL.userId(), ExportFormat.JSON, from, null))
        .willReturn(sample);

    // When/Then
    mockMvc
        .perform(get(ENDPOINT).param("format", "JSON").param("from", "2026-09-01"))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(
            header()
                .string(
                    "Content-Disposition",
                    "attachment; filename=\"reprise-symptoms-2026-09-01_all.json\""))
        .andExpect(header().string("Content-Type", "application/json"))
        .andExpect(content().bytes(sample));
  }

  @Test
  void should_nameFileWithSingleBound_when_onlyToIsGiven() throws Exception {
    // Given
    LocalDate to = LocalDate.parse("2026-09-15");
    byte[] sample = "json-data".getBytes(UTF_8);
    given(symptomExportService.generateFlat(PRINCIPAL.userId(), ExportFormat.JSON, null, to))
        .willReturn(sample);

    // When/Then
    mockMvc
        .perform(get(ENDPOINT).param("format", "JSON").param("to", "2026-09-15"))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(
            header()
                .string(
                    "Content-Disposition",
                    "attachment; filename=\"reprise-symptoms-all_2026-09-15.json\""))
        .andExpect(header().string("Content-Type", "application/json"))
        .andExpect(content().bytes(sample));
  }

  @Test
  void should_serveThePdfReport_when_formatIsPdfAndNoProfileIsSent() throws Exception {
    // Given
    byte[] sample = "%PDF-1.4 report".getBytes(UTF_8);
    given(symptomReportGenerator.generate(PRINCIPAL.userId(), null, null)).willReturn(sample);

    // When/Then
    mockMvc
        .perform(get(ENDPOINT).param("format", "PDF"))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(header().string("Content-Type", "application/pdf"))
        .andExpect(
            header()
                .string(
                    "Content-Disposition", "attachment; filename=\"reprise-symptoms-all_all.pdf\""))
        .andExpect(content().bytes(sample));

    verify(symptomReportGenerator).generate(PRINCIPAL.userId(), null, null);
  }

  @Test
  void should_namePdfFileWithDateBounds_when_fromAndToAreGiven() throws Exception {
    // Given
    LocalDate from = LocalDate.parse("2026-09-01");
    LocalDate to = LocalDate.parse("2026-09-15");
    byte[] sample = "%PDF-1.4 report".getBytes(UTF_8);
    given(symptomReportGenerator.generate(PRINCIPAL.userId(), from, to)).willReturn(sample);

    // When/Then
    mockMvc
        .perform(
            get(ENDPOINT)
                .param("format", "PDF")
                .param("from", "2026-09-01")
                .param("to", "2026-09-15"))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(
            header()
                .string(
                    "Content-Disposition",
                    "attachment; filename=\"reprise-symptoms-2026-09-01_2026-09-15.pdf\""))
        .andExpect(header().string("Content-Type", "application/pdf"))
        .andExpect(content().bytes(sample));

    verify(symptomReportGenerator).generate(PRINCIPAL.userId(), from, to);
  }

  @Test
  void should_rejectProfile_when_theFormatIsPdf() throws Exception {
    // Given/When/Then
    mockMvc
        .perform(get(ENDPOINT).param("format", "PDF").param("profile", "FULL"))
        .andExpect(status().isBadRequest())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

    verifyNoInteractions(symptomExportService, symptomReportGenerator);
  }

  @Test
  void should_rejectProfile_when_symptomExportHasNoProfiles() throws Exception {
    // Given/When/Then
    mockMvc
        .perform(get(ENDPOINT).param("format", "CSV").param("profile", "FULL"))
        .andExpect(status().isBadRequest())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

    verifyNoInteractions(symptomExportService);
  }

  @Test
  void should_rejectUnknownParameter_when_unexpectedParamIsProvided() throws Exception {
    // Given/When/Then
    mockMvc
        .perform(get(ENDPOINT).param("format", "CSV").param("unknown", "value"))
        .andExpect(status().isBadRequest())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

    verifyNoInteractions(symptomExportService);
  }

  @Test
  void should_rejectInvertedDates_when_fromIsAfterTo() throws Exception {
    // Given/When/Then
    mockMvc
        .perform(
            get(ENDPOINT)
                .param("format", "CSV")
                .param("from", "2026-09-20")
                .param("to", "2026-09-10"))
        .andExpect(status().isBadRequest())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.detail").value("from must not be after to"));

    verifyNoInteractions(symptomExportService);
  }

  @Test
  void should_rejectMissingFormat_when_noFormatIsProvided() throws Exception {
    // Given/When/Then
    mockMvc
        .perform(get(ENDPOINT))
        .andExpect(status().isBadRequest())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

    verifyNoInteractions(symptomExportService);
  }

  @Test
  void should_rejectInvalidFormat_when_formatIsUnknown() throws Exception {
    // Given/When/Then
    mockMvc
        .perform(get(ENDPOINT).param("format", "XML"))
        .andExpect(status().isBadRequest())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

    verifyNoInteractions(symptomExportService);
  }

  @Test
  void should_refuseCaller_when_principalIsMissing() throws Exception {
    // Given
    TestSecurityContextHolder.clearContext();

    // When/Then
    mockMvc
        .perform(get(ENDPOINT).param("format", "CSV"))
        .andExpect(status().isForbidden())
        .andExpect(header().string("Cache-Control", "no-store"));

    verifyNoInteractions(symptomExportService);
  }
}
