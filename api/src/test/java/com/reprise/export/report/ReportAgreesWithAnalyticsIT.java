package com.reprise.export.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.analytics.metric.TotalVolumeMetric;
import com.reprise.security.CurrentUser;
import com.reprise.session.SessionReader;
import com.reprise.user.Role;

/**
 * The report's one binding claim: the figure it prints is the figure the API computes.
 *
 * <p>Per-side doubling lives in {@code TotalVolumeMetric} and nowhere else, and this is the only
 * test that would catch the report growing a second copy of that rule. It replaces the testing
 * strategy's fourth critical scenario, which asserted the PDF carried no symptom content — an
 * assertion that passes today without exercising anything, because no symptom feature exists.
 */
@Transactional
@AutoConfigureMockMvc
class ReportAgreesWithAnalyticsIT extends AbstractIntegrationTest {

  private static final String ENDPOINT = "/api/v1/export/sessions";
  private static final LocalDate FROM = LocalDate.of(2026, 6, 1);
  private static final LocalDate TO = LocalDate.of(2026, 6, 30);

  @Autowired private MockMvc mockMvc;
  @Autowired private SessionReader sessions;
  @Autowired private TotalVolumeMetric totalVolume;

  private UUID userId;

  @BeforeEach
  void seedHistory() {
    userId = fixture.user().id();
    UUID press = fixture.exercise("Overhead Press");
    UUID row = fixture.exercise("Dumbbell Row");

    // A per-side set and an ordinary one, on two days, so the exercise also qualifies for a
    // progression table. Per-side is the case where counting by hand and counting through the
    // metric disagree.
    completed(LocalDate.of(2026, 6, 2), press, 5, "40.0", false);
    completed(LocalDate.of(2026, 6, 9), press, 5, "42.5", false);
    completed(LocalDate.of(2026, 6, 10), row, 8, "30.0", true);
  }

  @Test
  void should_printTheSameVolumeTheApiReports() throws Exception {
    // Given: what the API itself would answer for this range
    BigDecimal expected =
        sessions.eligibleSets(userId, null, FROM, TO).stream()
            .collect(java.util.stream.Collectors.groupingBy(set -> set.sessionId()))
            .values()
            .stream()
            .map(totalVolume::valueFor)
            .flatMap(java.util.Optional::stream)
            .reduce(BigDecimal.ZERO, BigDecimal::add);

    // When
    String text = extractText(pdf());

    // Then: the printed figure is that figure. A report that re-implemented the per-side rule
    // would differ here by exactly the doubled set.
    assertThat(expected).isGreaterThan(BigDecimal.ZERO);
    assertThat(text).contains(expected.toPlainString());
  }

  @Test
  void should_carryTheSectionsAndTheRange() throws Exception {
    // Given/When
    String text = extractText(pdf());

    // Then
    assertThat(text)
        .contains(
            "Session report",
            "2026-06-01 to 2026-06-30",
            "Session frequency by week",
            "Volume summary",
            "Per-exercise progression",
            "Overhead Press");
  }

  @Test
  void should_refuseAProfileWithPdf() throws Exception {
    // Given/When/Then: a report is not an encoding, so it takes no profile
    mockMvc
        .perform(
            get(ENDPOINT)
                .param("format", "PDF")
                .param("profile", "FULL")
                .with(authentication(token())))
        .andExpect(status().isBadRequest());
  }

  @Test
  void should_serveTheReportAsAPdfAttachment() throws Exception {
    // Given/When/Then: the content type and the filename's extension both say PDF
    mockMvc
        .perform(
            get(ENDPOINT)
                .param("format", "PDF")
                .param("from", FROM.toString())
                .param("to", TO.toString())
                .with(authentication(token())))
        .andExpect(status().isOk())
        .andExpect(
            org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                .string("Content-Type", "application/pdf"))
        .andExpect(
            org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                .string(
                    "Content-Disposition",
                    "attachment; filename=\"reprise-sessions-2026-06-01_2026-06-30.pdf\""));
  }

  private byte[] pdf() throws Exception {
    return mockMvc
        .perform(
            get(ENDPOINT)
                .param("format", "PDF")
                .param("from", FROM.toString())
                .param("to", TO.toString())
                .with(authentication(token())))
        .andExpect(status().isOk())
        .andReturn()
        .getResponse()
        .getContentAsByteArray();
  }

  private void completed(
      LocalDate day, UUID exerciseId, int reps, String weightKg, boolean perSide) {
    fixture
        .session(userId, day)
        .withStartedAt(day.atStartOfDay().toInstant(java.time.ZoneOffset.UTC))
        .withCompletedAt(day.atTime(1, 0).toInstant(java.time.ZoneOffset.UTC))
        .withStatus("COMPLETED")
        .withExercise(
            exerciseId,
            0,
            exercise -> {
              exercise.fullSet(0, reps, weightKg).withPerSide(perSide).withCompleted(true);
              return exercise;
            });
  }

  private UsernamePasswordAuthenticationToken token() {
    return new UsernamePasswordAuthenticationToken(
        new CurrentUser(userId, "report@example.com", Role.USER), null, List.of());
  }

  private static String extractText(byte[] bytes) throws IOException {
    try (PDDocument document = Loader.loadPDF(bytes)) {
      return new PDFTextStripper().getText(document);
    }
  }
}
