package com.reprise.export;

import static com.reprise.common.web.QueryParameterValidation.requireKnown;
import static com.reprise.common.web.QueryParameterValidation.single;

import java.util.Map;
import java.util.Set;

import com.reprise.exception.InvalidRequestException;

record SessionTemplateCriteria(ExportFormat format) {

  private static final Set<String> KNOWN_PARAMETERS = Set.of("format");

  static SessionTemplateCriteria from(Map<String, String[]> parameters) {
    requireKnown(parameters, KNOWN_PARAMETERS);
    ExportFormat format = ExportFormat.from(single(parameters, "format"));
    if (format == ExportFormat.PDF) {
      throw new InvalidRequestException("PDF is not supported for session templates");
    }
    return new SessionTemplateCriteria(format);
  }
}
