package com.reprise.export.report;

import static com.reprise.analytics.MetricType.EST_ONE_REP_MAX;
import static com.reprise.analytics.MetricType.TOP_SET_WEIGHT;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.spring6.dialect.SpringStandardDialect;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import com.reprise.analytics.dto.response.ProgressionPoint;
import com.reprise.analytics.dto.response.Trend;
import com.reprise.export.report.SessionReportModel.ExerciseTable;
import com.reprise.export.report.SessionReportModel.Header;
import com.reprise.export.report.SessionReportModel.VolumeSummary;
import com.reprise.export.report.SessionReportModel.WeekCount;

class PdfReportRendererSessionTest {

  private PdfReportRenderer renderer;

  @BeforeEach
  void setUp() {
    ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
    resolver.setPrefix("templates/");
    resolver.setSuffix(".html");
    resolver.setCharacterEncoding(StandardCharsets.UTF_8.name());
    resolver.setTemplateMode(TemplateMode.HTML);
    resolver.setCacheable(false);

    SpringTemplateEngine templateEngine = new SpringTemplateEngine();
    templateEngine.setDialect(new SpringStandardDialect());
    templateEngine.setTemplateResolver(resolver);
    renderer = new PdfReportRenderer(templateEngine);
  }

  @Test
  void should_renderAllSectionsInModelOrder_when_reportIsTruncated() throws IOException {
    // Given
    SessionReportModel model = reportModel();

    // When
    byte[] bytes = renderer.render(model);
    String text = extractText(bytes);

    // Then
    assertThat(new String(bytes, 0, 5, StandardCharsets.ISO_8859_1)).isEqualTo("%PDF-");
    assertThat(text)
        .contains(
            "2026-06-01 to 2026-06-21",
            "Session report",
            "Session frequency by week",
            "Volume summary",
            "Per-exercise progression",
            // the sentence counts what was rendered; hardcoding 20 would repeat the service's cap
            "showing the 2 most trained of 25",
            // the model's trend is printed rather than carried and dropped
            "UP 5.0 kg over the range (6.25%)");
    assertThat(text.indexOf("Bench Press")).isLessThan(text.indexOf("Pull <b> & Carry"));
    assertThat(text).contains("Pull <b> & Carry");
  }

  @Test
  void should_nameTheAccountAndSayAllHistory_when_theReportHasNoBounds() throws IOException {
    // Given: the ordinary request -- GET /export/sessions?format=PDF, no dates
    SessionReportModel model =
        new SessionReportModel(
            new Header(
                null, null, Instant.parse("2026-06-22T08:15:30Z"), "lifter@example.com", 9, null),
            List.of(new WeekCount(LocalDate.of(2026, 6, 1), 2)),
            new VolumeSummary(new BigDecimal("100.00"), 1),
            List.of());

    // When
    String text = extractText(renderer.render(model));

    // Then: a report forwarded to a physiotherapist says whose it is, and an unbounded range reads
    // as a range rather than as two nulls
    assertThat(text).contains("All history", "lifter@example.com");
    assertThat(text).doesNotContain("null");
  }

  @Test
  void should_nameTheOpenSide_when_onlyOneBoundIsGiven() throws IOException {
    // Given
    SessionReportModel model =
        new SessionReportModel(
            new Header(
                LocalDate.of(2026, 6, 1),
                null,
                Instant.parse("2026-06-22T08:15:30Z"),
                "lifter@example.com",
                9,
                null),
            List.of(),
            new VolumeSummary(BigDecimal.ZERO, 0),
            List.of());

    // When / Then
    assertThat(extractText(renderer.render(model))).contains("2026-06-01 onwards");
  }

  private static SessionReportModel reportModel() {
    return new SessionReportModel(
        new Header(
            LocalDate.of(2026, 6, 1),
            LocalDate.of(2026, 6, 21),
            Instant.parse("2026-06-22T08:15:30Z"),
            "lifter@example.com",
            9,
            25),
        List.of(
            new WeekCount(LocalDate.of(2026, 6, 1), 2),
            new WeekCount(LocalDate.of(2026, 6, 8), 3),
            new WeekCount(LocalDate.of(2026, 6, 15), 4)),
        new VolumeSummary(new BigDecimal("12345.50"), 8),
        List.of(
            exercise(
                1,
                "Bench Press",
                TOP_SET_WEIGHT,
                "kg",
                point("2026-06-02", "80.0", 101, null),
                point("2026-06-16", "85.0", 102, "6.25")),
            exercise(
                2,
                "Pull <b> & Carry",
                EST_ONE_REP_MAX,
                "kg",
                point("2026-06-03", "100.0", 201, null),
                point("2026-06-17", "104.5", 202, "4.50"))));
  }

  private static ExerciseTable exercise(
      long id,
      String name,
      com.reprise.analytics.MetricType metric,
      String unit,
      ProgressionPoint... points) {
    return new ExerciseTable(
        uuid(id),
        name,
        4,
        metric,
        unit,
        List.of(points),
        new Trend("UP", new BigDecimal("5.0"), new BigDecimal("6.25")));
  }

  private static ProgressionPoint point(
      String date, String value, long sessionId, String changePercent) {
    return new ProgressionPoint(
        LocalDate.parse(date),
        new BigDecimal(value),
        uuid(sessionId),
        changePercent == null ? null : new BigDecimal(changePercent));
  }

  private static UUID uuid(long suffix) {
    return UUID.fromString("00000000-0000-7000-8000-%012d".formatted(suffix));
  }

  private static String extractText(byte[] bytes) throws IOException {
    try (PDDocument document = Loader.loadPDF(bytes)) {
      return new PDFTextStripper().getText(document);
    }
  }
}
