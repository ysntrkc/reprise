package com.reprise.export.report;

import java.io.InputStream;

import com.openhtmltopdf.outputdevice.helper.BaseRendererBuilder.FontStyle;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;

/**
 * Embeds DejaVu Sans in every report. Without a registered font openhtmltopdf falls back to the
 * standard PDF fonts, which have no glyphs for Turkish letters such as ş, ğ, ı or İ, and the user's
 * own text then prints with placeholders. Templates name the family {@link #FAMILY}.
 */
final class ReportFonts {

  static final String FAMILY = "DejaVu Sans";

  private ReportFonts() {}

  static void register(PdfRendererBuilder builder) {
    builder.useFont(() -> open("fonts/DejaVuSans.ttf"), FAMILY, 400, FontStyle.NORMAL, true);
    builder.useFont(() -> open("fonts/DejaVuSans-Bold.ttf"), FAMILY, 700, FontStyle.NORMAL, true);
  }

  private static InputStream open(String path) {
    InputStream stream = ReportFonts.class.getClassLoader().getResourceAsStream(path);
    if (stream == null) {
      throw new IllegalStateException("Report font missing from the classpath: " + path);
    }
    return stream;
  }
}
