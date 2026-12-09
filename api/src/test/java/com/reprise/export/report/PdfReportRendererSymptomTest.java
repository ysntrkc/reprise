package com.reprise.export.report;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.spring6.dialect.SpringStandardDialect;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import com.reprise.export.SymptomExportRow;
import com.reprise.export.report.SymptomReportModel.EntryLine;
import com.reprise.export.report.SymptomReportModel.Header;
import com.reprise.export.report.SymptomReportModel.IssueSection;
import com.reprise.export.report.SymptomReportModel.RegionChart;

class PdfReportRendererSymptomTest {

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
  void should_renderAllSectionsInOrder_when_reportHasIssuesAndStandaloneEntries()
      throws IOException {
    // Given
    SymptomReportModel model = reportModel();

    // When
    byte[] bytes = renderer.render(model);
    String text = extractText(bytes);

    // Then
    assertThat(new String(bytes, 0, 5, StandardCharsets.ISO_8859_1)).isEqualTo("%PDF-");
    assertThat(text)
        .contains(
            "Symptom report",
            "2026-09-01 to 2026-09-30",
            "Severity by region",
            "Issues",
            "Standalone symptoms",
            "Knee <b> & rehab",
            "Leg extension",
            "40 kg",
            "10");
    assertThat(text.indexOf("Severity by region")).isLessThan(text.indexOf("Issues"));
    assertThat(text.indexOf("Issues")).isLessThan(text.indexOf("Standalone symptoms"));
  }

  @Test
  void should_escapeADecryptedTitle_when_itContainsMarkup() throws IOException {
    // Given: an issue title containing markup and ampersand
    SymptomReportModel model =
        new SymptomReportModel(
            new Header(
                LocalDate.of(2026, 9, 1),
                LocalDate.of(2026, 9, 30),
                Instant.parse("2026-09-27T06:00:00Z")),
            List.of(),
            List.of(
                new IssueSection(
                    "Knee <b> & rehab",
                    "Left knee",
                    LocalDate.of(2026, 9, 1),
                    null,
                    List.of(
                        new EntryLine(
                            LocalDate.of(2026, 9, 5),
                            (short) 3,
                            "Left knee",
                            "Tender <i> & sore",
                            "Leg extension — 40 kg \u00d7 10")))),
            List.of());

    // When
    byte[] bytes = renderer.render(model);
    String text = extractText(bytes);

    // Then: decrypted strings with markup must be escaped by th:text and preserved in plain text
    assertThat(text).contains("Knee <b> & rehab", "Tender <i> & sore");
  }

  @Test
  void should_keepTurkishLetters_when_titleAndDescriptionUseThem() throws IOException {
    // Given: a bold issue title and a description in Turkish, as the users write them
    SymptomReportModel model =
        new SymptomReportModel(
            new Header(null, null, Instant.parse("2026-09-27T06:00:00Z")),
            List.of(),
            List.of(
                new IssueSection(
                    "Şişlik ve İğne batması",
                    "Left knee",
                    LocalDate.of(2026, 9, 1),
                    null,
                    List.of(
                        new EntryLine(
                            LocalDate.of(2026, 9, 5),
                            (short) 4,
                            "Left knee",
                            "Sağ dizde ağrı, ığdır çşöü",
                            "")))),
            List.of());

    // When
    String text = extractText(renderer.render(model));

    // Then: no letter falls back to a placeholder glyph
    assertThat(text).contains("Şişlik ve İğne batması", "Sağ dizde ağrı, ığdır çşöü");
  }

  @Test
  void should_embedRegularAndBoldFaces_when_renderingHeadingsAndBody() throws IOException {
    // Given
    byte[] bytes = renderer.render(reportModel());

    // When: collect the embedded fonts, whose subset names carry a random prefix
    List<String> fonts = new ArrayList<>();
    try (PDDocument document = Loader.loadPDF(bytes)) {
      for (PDPage page : document.getPages()) {
        PDResources resources = page.getResources();
        for (COSName name : resources.getFontNames()) {
          fonts.add(resources.getFont(name).getName().replaceFirst("^[A-Z]{6}\\+", ""));
        }
      }
    }

    // Then: headings use the real bold face rather than a synthesised one
    assertThat(fonts).contains("DejaVuSans", "DejaVuSans-Bold");
  }

  @Test
  void should_printAllHistory_when_theReportHasNoBounds() throws IOException {
    // Given
    SymptomReportModel model =
        new SymptomReportModel(
            new Header(null, null, Instant.parse("2026-09-27T06:00:00Z")),
            List.of(),
            List.of(),
            List.of());

    // When
    String text = extractText(renderer.render(model));

    // Then
    assertThat(text).contains("All history").doesNotContain("null");
  }

  @Test
  void should_nameTheOpenSide_when_onlyOneBoundIsGiven() throws IOException {
    // Given: only from bound
    SymptomReportModel modelFrom =
        new SymptomReportModel(
            new Header(LocalDate.of(2026, 9, 1), null, Instant.parse("2026-09-27T06:00:00Z")),
            List.of(),
            List.of(),
            List.of());

    // When / Then
    assertThat(extractText(renderer.render(modelFrom))).contains("2026-09-01 onwards");

    // Given: only to bound
    SymptomReportModel modelTo =
        new SymptomReportModel(
            new Header(null, LocalDate.of(2026, 9, 30), Instant.parse("2026-09-27T06:00:00Z")),
            List.of(),
            List.of(),
            List.of());

    // When / Then
    assertThat(extractText(renderer.render(modelTo))).contains("up to 2026-09-30");
  }

  private static SymptomReportModel reportModel() {
    Header header =
        new Header(
            LocalDate.of(2026, 9, 1),
            LocalDate.of(2026, 9, 30),
            Instant.parse("2026-09-27T06:00:00Z"));

    List<SymptomExportRow> kneeRows =
        List.of(
            new SymptomExportRow(
                LocalDate.of(2026, 9, 5),
                "KNEE_LEFT",
                (short) 4,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null),
            new SymptomExportRow(
                LocalDate.of(2026, 9, 15),
                "KNEE_LEFT",
                (short) 2,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null));

    List<SymptomExportRow> shoulderRows =
        List.of(
            new SymptomExportRow(
                LocalDate.of(2026, 9, 10),
                "SHOULDER_RIGHT",
                (short) 5,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null));

    List<RegionChart> charts =
        List.of(
            new RegionChart("Left knee", 2, SeverityChartGeometry.of(kneeRows)),
            new RegionChart("Right shoulder", 1, SeverityChartGeometry.of(shoulderRows)));

    List<IssueSection> issues =
        List.of(
            new IssueSection(
                "Knee <b> & rehab",
                "Left knee",
                LocalDate.of(2026, 9, 1),
                null,
                List.of(
                    new EntryLine(
                        LocalDate.of(2026, 9, 5),
                        (short) 4,
                        "Left knee",
                        "Pain under patella",
                        "Leg extension — 40 kg \u00d7 10"),
                    new EntryLine(
                        LocalDate.of(2026, 9, 15), (short) 2, "Left knee", "Mild clicking", ""))),
            new IssueSection(
                "Shoulder impingement",
                "Right shoulder",
                LocalDate.of(2026, 9, 2),
                LocalDate.of(2026, 9, 20),
                List.of(
                    new EntryLine(
                        LocalDate.of(2026, 9, 10),
                        (short) 5,
                        "Right shoulder",
                        "Pinching on abduction",
                        "Overhead press — 30 kg \u00d7 8"))));

    List<EntryLine> standalone =
        List.of(
            new EntryLine(
                LocalDate.of(2026, 9, 22), (short) 1, "Lower back", "Morning stiffness", ""));

    return new SymptomReportModel(header, charts, issues, standalone);
  }

  private static String extractText(byte[] bytes) throws IOException {
    try (PDDocument document = Loader.loadPDF(bytes)) {
      return new PDFTextStripper().getText(document);
    }
  }
}
