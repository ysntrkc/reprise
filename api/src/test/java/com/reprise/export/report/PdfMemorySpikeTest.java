package com.reprise.export.report;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;

/**
 * A measurement, not a test of behaviour, and tagged {@code spike} so the default gate skips it.
 *
 * <p>The api container runs under {@code mem_limit 448m}. A renderer chosen without measuring
 * against that number is a renderer chosen by hope, and the failure would land in production rather
 * than in CI: the report is built in memory, so its peak heap is the whole question.
 *
 * <p>Run it, and give the JVM the production heap while you do:
 *
 * <pre>
 * ./mvnw -pl api test -Dtest=PdfMemorySpikeTest -Dexcluded.test.groups= \
 *     -DargLine="-Xmx96m -XX:+HeapDumpOnOutOfMemoryError"
 * </pre>
 *
 * <p><b>The heap given is the measurement</b>, not the number printed. Peak used heap tracks what
 * the collector was allowed to keep, not what the render needs: the same render reported 291 MB at
 * {@code -Xmx448m}, 186 MB at 192m and 136 MB at 96m. Measured on 2026-09-19, the capped report
 * renders at {@code -Xmx96m} and dies with {@code OutOfMemoryError} inside the renderer at 64m. So
 * the floor is between the two, against a container of 448m, and {@code openhtmltopdf} stays.
 *
 * <p>The number it prints belongs in the spec's risk table with the date it was taken. A
 * measurement nobody wrote down is a measurement that gets taken again.
 *
 * <p><b>The HTML is built here rather than by Thymeleaf</b>, and not for convenience. Thymeleaf 3.1
 * made OGNL optional, so a standalone {@code new TemplateEngine()} dies on {@code
 * NoClassDefFoundError: ognl/ClassResolver}; the engine the application actually gets is Boot's
 * auto-configured {@code SpringTemplateEngine}, which evaluates SpEL and needs an {@code
 * ApplicationContext}. Measuring a third engine that production never runs would have bought
 * nothing. What is under the microscope here is the renderer: it holds the whole document in
 * memory, and the template's own contribution is one String of the size printed below.
 */
@Tag("spike")
class PdfMemorySpikeTest {

  /** The cap the report endpoint enforces: twelve weeks, four sessions a week, twenty exercises. */
  private static final int WEEKS = 12;

  private static final int SESSIONS_PER_WEEK = 4;
  private static final int EXERCISES = 20;
  private static final int SETS = 3;

  @Test
  void should_renderTheCappedReport_within_theContainersHeap() {
    // Given: the largest report the endpoint will ever produce
    List<ReportSession> sessions = history();
    List<MemoryPoolMXBean> heap =
        ManagementFactory.getMemoryPoolMXBeans().stream()
            .filter(pool -> pool.getType() == MemoryType.HEAP)
            .toList();
    heap.forEach(MemoryPoolMXBean::resetPeakUsage);

    // When
    byte[] pdf = render(sessions);

    // Then: it is a PDF. Summing the pools' peaks overstates the cost -- they do not peak at the
    // same instant, which is why the sum can exceed -Xmx -- so the printed number is context, and
    // the heap this ran under is the finding.
    long peakMb = heap.stream().mapToLong(pool -> pool.getPeakUsage().getUsed()).sum() / 1_048_576;
    System.out.printf(
        Locale.ROOT,
        "PDF spike: %d sessions, %d set rows, %d KB out, peak heap %d MB%n",
        sessions.size(),
        sessions.size() * EXERCISES * SETS,
        pdf.length / 1024,
        peakMb);
    // The assertion is that it rendered at all. Run under a constrained -Xmx, that IS the budget
    // check -- an OOM inside the renderer fails the fork before this line is ever reached.
    assertThat(new String(pdf, 0, 5, StandardCharsets.ISO_8859_1)).isEqualTo("%PDF-");
    assertThat(pdf.length).isGreaterThan(100_000);
  }

  private static byte[] render(List<ReportSession> sessions) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    PdfRendererBuilder builder = new PdfRendererBuilder();
    builder.useFastMode();
    builder.withHtmlContent(html(sessions), null);
    builder.toStream(out);
    try {
      builder.run();
    } catch (Exception e) {
      throw new IllegalStateException("the renderer failed", e);
    }
    return out.toByteArray();
  }

  /** The shape Task 14's template produces: a heading and a table of sets per session. */
  private static String html(List<ReportSession> sessions) {
    StringBuilder html =
        new StringBuilder(
            """
            <!DOCTYPE html>
            <html><head><meta charset="UTF-8"></meta><style>
            @page { size: A4; margin: 18mm 14mm; }
            body { font-family: sans-serif; font-size: 9pt; }
            table { width: 100%; border-collapse: collapse; margin-bottom: 6mm; }
            th, td { border: 0.3pt solid #999; padding: 1.2mm 1.8mm; text-align: left; }
            h2 { font-size: 11pt; margin: 4mm 0 2mm 0; }
            </style></head><body>
            """);
    for (ReportSession session : sessions) {
      html.append("<h2>")
          .append(session.performedOn())
          .append(" -- ")
          .append(session.title())
          .append("</h2><table><tr><th>Exercise</th><th>Set</th><th>Reps</th>")
          .append("<th>Weight</th><th>Note</th></tr>");
      for (ReportExercise exercise : session.exercises()) {
        for (ReportSet set : exercise.sets()) {
          html.append("<tr><td>")
              .append(exercise.name())
              .append("</td><td>")
              .append(set.index())
              .append("</td><td>")
              .append(set.reps())
              .append("</td><td>")
              .append(set.weightKg())
              .append(" kg</td><td>")
              .append(set.note())
              .append("</td></tr>");
        }
      }
      html.append("</table>");
    }
    return html.append("</body></html>").toString();
  }

  private static List<ReportSession> history() {
    List<ReportSession> sessions = new ArrayList<>();
    LocalDate day = LocalDate.of(2026, 1, 5);
    for (int week = 0; week < WEEKS; week++) {
      for (int inWeek = 0; inWeek < SESSIONS_PER_WEEK; inWeek++) {
        List<ReportExercise> exercises = new ArrayList<>();
        for (int e = 0; e < EXERCISES; e++) {
          List<ReportSet> sets = new ArrayList<>();
          for (int s = 1; s <= SETS; s++) {
            sets.add(
                new ReportSet(
                    s, 8, new BigDecimal("60.0").add(BigDecimal.valueOf(s)), "steady, felt fine"));
          }
          exercises.add(new ReportExercise("Exercise number " + e, sets));
        }
        sessions.add(new ReportSession(day.plusDays(inWeek).toString(), "Upper body A", exercises));
      }
      day = day.plusWeeks(1);
    }
    return sessions;
  }

  record ReportSession(String performedOn, String title, List<ReportExercise> exercises) {}

  record ReportExercise(String name, List<ReportSet> sets) {}

  record ReportSet(int index, int reps, BigDecimal weightKg, String note) {}
}
