package com.reprise.export;

import java.util.Locale;

import com.reprise.exception.InvalidRequestException;

/**
 * The three export formats. CSV and JSON are encoded directly; PDF follows the session-report path
 * because it needs analytics rather than only projected rows.
 */
public enum ExportFormat {
  /**
   * The charset is part of the content type on purpose. {@code CsvEncoder} writes UTF-8 bytes, and
   * {@code text/csv} without a charset leaves the client guessing -- a spreadsheet on a Turkish
   * Windows would decode the file as cp1254 and turn every Turkish character in a note into
   * mojibake. {@code application/json} carries no charset parameter because RFC 8259 defines JSON
   * as UTF-8 already, and {@code application/pdf} is binary.
   */
  CSV("text/csv;charset=UTF-8", "csv"),
  JSON("application/json", "json"),
  PDF("application/pdf", "pdf");

  /** The {@code format} parameter as the OpenAPI document publishes it on the export routes. */
  public static final String DESCRIPTION =
      "Required. CSV, JSON or PDF, in any letter case; any other value is refused with 400.";

  /** As {@link #DESCRIPTION}, for the routes that refuse PDF. */
  public static final String DESCRIPTION_WITHOUT_PDF =
      "Required. CSV or JSON in any letter case; PDF and any other value are refused with 400.";

  private final String contentType;
  private final String extension;

  ExportFormat(String contentType, String extension) {
    this.contentType = contentType;
    this.extension = extension;
  }

  public String contentType() {
    return contentType;
  }

  public String extension() {
    return extension;
  }

  /** Rejects an unknown value rather than defaulting: a misspelt format must not silently win. */
  public static ExportFormat from(String value) {
    if (value == null || value.isBlank()) {
      throw new InvalidRequestException("format is required: CSV, JSON or PDF");
    }
    try {
      return valueOf(value.toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException e) {
      throw new InvalidRequestException("format must be one of CSV, JSON, PDF");
    }
  }
}
