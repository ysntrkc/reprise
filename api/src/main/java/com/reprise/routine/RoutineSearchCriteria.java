package com.reprise.routine;

import static com.reprise.common.web.QueryParameterValidation.bool;
import static com.reprise.common.web.QueryParameterValidation.requireKnown;
import static com.reprise.common.web.QueryParameterValidation.single;

import java.util.Map;
import java.util.Set;

import com.reprise.common.dto.CursorRequest;
import com.reprise.common.web.QueryParameterValidation;

/**
 * The query parameters for {@code GET /routines}, bound by {@link #from} exactly as {@code
 * ExerciseSearchCriteria.from} binds the catalogue's.
 *
 * <p>{@code limit} follows {@link CursorRequest}: zero means unspecified, and the default is
 * substituted there rather than restated here.
 *
 * <p>In production a value reaches this type only through {@link #from}, called by {@code
 * RoutineController}, and flows from there into {@code RoutineService.list} and, inside it, {@code
 * RoutinePageReader.list}. Test code builds it directly with the canonical constructor instead —
 * {@code RoutineControllerTest} is what covers {@link #from}'s own binding rules; {@code
 * RoutineServiceReadTest}, {@code RoutineListIT}, {@code RoutinePatchIT} and {@code
 * RoutineDeleteIT} all name this type directly to drive {@code RoutineService.list}. {@code
 * RoutinePageReader.list} is the one path with no test of its own that names this type — every test
 * still reaches it through the service's delegation.
 */
record RoutineSearchCriteria(boolean includeArchived, String cursor, int limit) {

  private static final Set<String> KNOWN_PARAMETERS = Set.of("includeArchived", "cursor", "limit");

  /** The parameter as the OpenAPI document publishes it on {@code GET /routines}. */
  static final String INCLUDE_ARCHIVED_DESCRIPTION =
      "true also lists archived routines; false or absent lists only the others. Any other value"
          + " is refused with 400.";

  /**
   * Binds the query string, refusing anything this endpoint does not understand — the same rule
   * {@code ExerciseSearchCriteria.from} enforces for the catalogue, and for the same reason: Spring
   * drops an unknown {@code @RequestParam} silently, and a client that misspelt {@code
   * includeArchived} would otherwise be shown the unfiltered list as though it had been filtered. A
   * repeated parameter is refused rather than resolved by taking the first value, which would be
   * the server guessing which of the two the client meant.
   *
   * <p>Takes the parameter map rather than the request so that it stays a pure function.
   */
  static RoutineSearchCriteria from(Map<String, String[]> parameterMap) {
    requireKnown(parameterMap, KNOWN_PARAMETERS);
    return new RoutineSearchCriteria(
        bool("includeArchived", single(parameterMap, "includeArchived")),
        single(parameterMap, "cursor"),
        QueryParameterValidation.limit(single(parameterMap, "limit")));
  }
}
