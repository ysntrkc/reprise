package com.reprise.common.web;

import java.util.Map;
import java.util.Set;

import com.reprise.exception.InvalidRequestException;

/**
 * The one parameter the two draft routes ({@code from-routine} and {@code from-session}) take:
 * whether to preview the draft rather than write it.
 *
 * <p>Bound from the raw parameter map, exactly as {@code SessionSearchCriteria#from} and {@code
 * LastValuesCriteria#from} bind their own routes' parameters: Spring drops an unrecognised
 * {@code @RequestParam} silently, so a client that misspelt this parameter's name — {@code
 * ?dryrun=true}, the realistic case, parameter names being case-sensitive — would have the row
 * written under a request it believed was a preview. That is the same irreversible failure
 * direction {@link #parseDryRun} already closes for a misspelt *value*; admitting a repeat of it at
 * the *name* level would make the value-level refusal a half-measure.
 */
public record DryRunCriteria(boolean preview) {

  private static final Set<String> KNOWN_PARAMETERS = Set.of("dryRun");

  /** The parameter as the OpenAPI document publishes it on both draft routes. */
  public static final String OPENAPI_DESCRIPTION =
      "Lowercase true previews the draft and writes nothing; false or absent writes it. Any other"
          + " value, an empty value, a repeated dryRun or any other query parameter is refused"
          + " with 400.";

  public static DryRunCriteria from(Map<String, String[]> parameterMap) {
    QueryParameterValidation.requireKnown(parameterMap, KNOWN_PARAMETERS);
    return new DryRunCriteria(parseDryRun(single(parameterMap)));
  }

  /**
   * The parameter's single value, or null when it was not sent at all. An empty value is <b>not</b>
   * folded into null: {@code ?dryRun=} reaches {@link #parseDryRun} as {@code ""} and is refused,
   * because a caller who named this parameter meant to set it, and treating their empty value as
   * absence would write the row they were asking to preview — the same irreversible direction the
   * name-level and value-level refusals both close.
   */
  private static String single(Map<String, String[]> parameterMap) {
    String[] values = parameterMap.get("dryRun");
    return values == null ? null : values[0];
  }

  /**
   * Parsed as the literal {@code true} or {@code false} and nothing else, exactly as {@code
   * includeArchived} is on {@code GET /routines}: {@code Boolean.parseBoolean} answers false to
   * everything that is not {@code "true"}, so {@code dryRun=yes} would silently write the row the
   * caller was asking to preview. Of this parameter's two failure directions, that is the
   * irreversible one.
   */
  private static boolean parseDryRun(String raw) {
    if (raw == null || "false".equals(raw)) {
      return false;
    }
    if ("true".equals(raw)) {
      return true;
    }
    throw new InvalidRequestException("dryRun must be true or false");
  }
}
