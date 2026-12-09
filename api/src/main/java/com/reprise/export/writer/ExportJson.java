package com.reprise.export.writer;

import com.fasterxml.jackson.annotation.JsonInclude;

import tools.jackson.core.StreamWriteFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectWriter;

/** The one JSON writer configuration every export and archive entry shares. */
public final class ExportJson {

  private ExportJson() {}

  /**
   * A writer that keeps every key, null or not, whatever the application mapper's own inclusion
   * says: an export's shape must not depend on which values a row happens to hold.
   *
   * <p>The stream belongs to the caller -- the servlet response or the archive's ZIP entry -- not
   * to this writer. Closing it here would close the response before the container is done with it,
   * the same reason {@link CsvEncoder} never closes its Writer. ObjectMapper's default writer
   * closes its target once writeValue returns, so AUTO_CLOSE_TARGET is disabled and the owner
   * remains the only closer.
   */
  public static ObjectWriter alwaysIncludeWriter(ObjectMapper objectMapper) {
    return objectMapper
        .rebuild()
        .changeDefaultPropertyInclusion(
            inclusion ->
                inclusion
                    .withValueInclusion(JsonInclude.Include.ALWAYS)
                    .withContentInclusion(JsonInclude.Include.ALWAYS))
        .build()
        .writer()
        .without(StreamWriteFeature.AUTO_CLOSE_TARGET);
  }
}
