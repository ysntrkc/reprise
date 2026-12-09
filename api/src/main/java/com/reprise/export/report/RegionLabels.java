package com.reprise.export.report;

import java.util.Locale;

import com.reprise.symptom.BodyRegion;

/**
 * Converts internal body region enum names (e.g. KNEE_LEFT) into human-readable labels for PDF
 * display (e.g. Left knee), matching web/src/features/symptom/regions.ts.
 */
final class RegionLabels {

  private RegionLabels() {}

  static String label(String value) {
    if (!BodyRegion.isKnown(value)) {
      return value == null ? "" : value;
    }
    if ("OTHER".equals(value)) {
      return "Other";
    }
    String side = value.endsWith("_LEFT") ? "Left " : value.endsWith("_RIGHT") ? "Right " : "";
    String base = value.replaceFirst("_(LEFT|RIGHT)$", "");
    String part = base.toLowerCase(Locale.ROOT).replace('_', ' ');
    String combined = side + part;
    return Character.toUpperCase(combined.charAt(0)) + combined.substring(1);
  }
}
