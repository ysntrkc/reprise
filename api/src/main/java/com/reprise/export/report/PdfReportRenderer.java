package com.reprise.export.report;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Map;

import org.springframework.stereotype.Component;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;

import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;

import lombok.RequiredArgsConstructor;

/**
 * Renders a report model to PDF: Thymeleaf to XHTML, openhtmltopdf to the document.
 *
 * <p>The engine is Boot's auto-configured {@link SpringTemplateEngine}, injected rather than
 * constructed. Thymeleaf 3.1 made OGNL optional, so a standalone {@code new TemplateEngine()} dies
 * with {@code NoClassDefFoundError: ognl/ClassResolver}; the Spring engine evaluates SpEL instead.
 *
 * <p>The templates compute nothing. The session chart's geometry arrives ready-placed from {@link
 * ChartBars}, and the symptom report's geometry and formatted context lines are precomputed in its
 * model -- arithmetic belongs where a test can reach it.
 */
@Component
@RequiredArgsConstructor
class PdfReportRenderer {

  private final SpringTemplateEngine templateEngine;

  byte[] render(SessionReportModel model) {
    return render(
        "session-report",
        Map.of("model", model, "bars", ChartBars.of(model.frequency())),
        "Failed to render session report");
  }

  byte[] render(SymptomReportModel model) {
    return render("symptom-report", Map.of("model", model), "Failed to render symptom report");
  }

  private byte[] render(String template, Map<String, Object> variables, String failure) {
    Context context = new Context();
    context.setVariables(variables);

    ByteArrayOutputStream out = new ByteArrayOutputStream();
    PdfRendererBuilder builder = new PdfRendererBuilder();
    builder.useFastMode();
    ReportFonts.register(builder);
    builder.withHtmlContent(templateEngine.process(template, context), null);
    builder.toStream(out);
    try {
      builder.run();
    } catch (IOException exception) {
      throw new IllegalStateException(failure, exception);
    }
    return out.toByteArray();
  }
}
