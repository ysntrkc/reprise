package com.reprise.export;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
class MeasurementExportControllerTest {

  private static final String ENDPOINT = "/api/v1/export/measurements";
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

  @Test
  void should_rejectProfile_when_measurementsHaveOneColumnSet() throws Exception {
    // Given/When/Then
    mockMvc
        .perform(get(ENDPOINT).param("format", "CSV").param("profile", "FULL"))
        .andExpect(status().isBadRequest());
    verifyNoInteractions(measurementExportService);
  }

  @Test
  void should_rejectPdf_when_noMeasurementReportExists() throws Exception {
    // Given/When/Then
    mockMvc.perform(get(ENDPOINT).param("format", "PDF")).andExpect(status().isBadRequest());
    verifyNoInteractions(measurementExportService);
  }

  @Test
  void should_nameTheCsvAfterTheMeasurementRange() throws Exception {
    // Given/When/Then
    mockMvc
        .perform(
            get(ENDPOINT)
                .param("format", "CSV")
                .param("from", "2026-09-01")
                .param("to", "2026-09-30"))
        .andExpect(status().isOk())
        .andExpect(header().string("Content-Type", "text/csv;charset=UTF-8"))
        .andExpect(
            header()
                .string(
                    "Content-Disposition",
                    "attachment; filename=\"reprise-measurements-2026-09-01_2026-09-30.csv\""));

    verify(measurementExportService)
        .export(
            eq(PRINCIPAL.userId()),
            eq(ExportFormat.CSV),
            eq(LocalDate.of(2026, 9, 1)),
            eq(LocalDate.of(2026, 9, 30)),
            any());
  }
}
