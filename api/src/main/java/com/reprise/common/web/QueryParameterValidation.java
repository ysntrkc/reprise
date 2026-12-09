package com.reprise.common.web;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.reprise.common.dto.CursorRequest;
import com.reprise.exception.InvalidRequestException;

/**
 * Shared validation for routes that bind from the raw parameter map rather than letting Spring
 * silently ignore unknown query parameters, and the parsers those routes share. Every parser
 * refuses a value it cannot read rather than treating it as absent: a filter swallowed that way
 * would serve unfiltered data to a caller who believes it was filtered.
 */
public final class QueryParameterValidation {

  private QueryParameterValidation() {}

  /**
   * Rejects any parameter name outside {@code knownParameters} and any parameter sent more than
   * once, so neither an unknown filter nor an ambiguous value is silently accepted.
   */
  public static void requireKnown(Map<String, String[]> parameterMap, Set<String> knownParameters) {
    parameterMap.forEach(
        (name, values) -> {
          if (!knownParameters.contains(name)) {
            throw new InvalidRequestException("Unknown query parameter: " + name);
          }
          if (values.length > 1) {
            throw new InvalidRequestException("Parameter must not be repeated: " + name);
          }
        });
  }

  /** The parameter's first value, or null when it is absent or blank. */
  public static String single(Map<String, String[]> parameterMap, String name) {
    String[] values = parameterMap.get(name);
    return values == null || values.length == 0 || values[0].isBlank() ? null : values[0];
  }

  public static String required(String name, String raw) {
    if (raw == null) {
      throw new InvalidRequestException(name + " is required");
    }
    return raw;
  }

  public static LocalDate date(String name, String raw) {
    return date(name, raw, "a valid date");
  }

  /** {@code expected} names the form in the refusal, e.g. "an ISO date". */
  public static LocalDate date(String name, String raw, String expected) {
    if (raw == null) {
      return null;
    }
    try {
      return LocalDate.parse(raw);
    } catch (DateTimeParseException e) {
      throw new InvalidRequestException(name + " must be " + expected + " (yyyy-MM-dd)");
    }
  }

  public static void requireOrderedRange(LocalDate from, LocalDate to) {
    if (from != null && to != null && from.isAfter(to)) {
      throw new InvalidRequestException("from must not be after to");
    }
  }

  /**
   * The bound value goes through {@link CursorRequest}, which owns the maximum and refuses rather
   * than clamps — one statement of the rule, at the point the client's value arrives. Zero means
   * unspecified, and CursorRequest substitutes its default.
   */
  public static int limit(String raw) {
    if (raw == null) {
      return 0;
    }
    int parsed;
    try {
      parsed = Integer.parseInt(raw);
    } catch (NumberFormatException e) {
      throw new InvalidRequestException("limit must be a number");
    }
    // Outside the catch: CursorRequest refuses a bad page size with InvalidRequestException, and
    // wrapping that call in a NumberFormatException handler would suggest it can throw one.
    return new CursorRequest(null, parsed).limit();
  }

  /**
   * {@code true} or {@code false} in any case; absent is false. Refused rather than parsed
   * leniently: {@code Boolean.parseBoolean} answers false to everything that is not {@code "true"},
   * so a misspelt value would silently drop the filter.
   */
  public static boolean bool(String name, String raw) {
    if (raw == null || "false".equalsIgnoreCase(raw)) {
      return false;
    }
    if ("true".equalsIgnoreCase(raw)) {
      return true;
    }
    throw new InvalidRequestException(name + " must be true or false");
  }

  public static UUID uuid(String name, String raw) {
    if (raw == null) {
      return null;
    }
    try {
      return UUID.fromString(raw);
    } catch (IllegalArgumentException e) {
      throw new InvalidRequestException(name + " must be a valid UUID");
    }
  }
}
