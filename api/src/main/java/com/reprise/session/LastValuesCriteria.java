package com.reprise.session;

import static com.reprise.common.web.QueryParameterValidation.requireKnown;
import static com.reprise.common.web.QueryParameterValidation.required;
import static com.reprise.common.web.QueryParameterValidation.single;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.reprise.exception.InvalidRequestException;
import com.reprise.session.dto.request.SessionExerciseFields;

/**
 * The one parameter {@code GET /workout-sessions/last-values} takes: which exercises to answer
 * about.
 *
 * <p><b>One parameter carrying many values, rather than a repeated parameter.</b> The conventional
 * batch idiom is {@code ?exerciseId=a&exerciseId=b}, and this aggregate answers 400 to a repeated
 * parameter on {@code GET /workout-sessions} — {@link SessionSearchCriteria#from} — because Spring
 * drops an unrecognised {@code @RequestParam} silently and a client that misspelt a filter would be
 * shown unfiltered history as though it had been filtered. Admitting a repeat on one route of this
 * aggregate and refusing it on its neighbour would make that rule a per-route accident.
 *
 * <p>Bound from the raw parameter map for the same reason {@link SessionSearchCriteria} is: a
 * {@code @RequestParam} cannot see the parameter it was not declared for.
 *
 * <p>The bound is {@link SessionExerciseFields#MAX_EXERCISES_PER_SESSION} rather than a number of
 * its own: the caller this endpoint exists for is a client holding one session's exercise list, and
 * a session cannot hold more than that many entries.
 */
record LastValuesCriteria(List<UUID> exerciseIds) {

  private static final Set<String> KNOWN_PARAMETERS = Set.of("exerciseIds");

  /** The parameter as the OpenAPI document publishes it. */
  static final String EXERCISE_IDS_DESCRIPTION =
      "Required. Comma-separated exercise UUIDs, at most "
          + SessionExerciseFields.MAX_EXERCISES_PER_SESSION
          + ", none repeated or empty. One parameter carrying a list: repeating exerciseIds is"
          + " refused with 400.";

  private static final int MAX_IDS = SessionExerciseFields.MAX_EXERCISES_PER_SESSION;

  static LastValuesCriteria from(Map<String, String[]> parameterMap) {
    requireKnown(parameterMap, KNOWN_PARAMETERS);
    return new LastValuesCriteria(
        parseIds(required("exerciseIds", single(parameterMap, "exerciseIds"))));
  }

  /**
   * A repeated id is refused rather than deduplicated, following {@link
   * SessionPayloadRules#requireDistinctIds} — this aggregate's own guard, which answers 400 to a
   * repeated child id at either level of a write payload. A caller that asked about one exercise
   * twice has a bug, and deduplicating silently would also make the response's own size disagree
   * with the caller's count for a reason it cannot see.
   */
  private static List<UUID> parseIds(String raw) {
    String[] parts = raw.split(",", -1);
    if (parts.length > MAX_IDS) {
      throw new InvalidRequestException("exerciseIds must not name more than " + MAX_IDS + " ids");
    }
    Set<UUID> distinct = new LinkedHashSet<>();
    List<UUID> parsed = new ArrayList<>(parts.length);
    for (String part : parts) {
      UUID id = parseUuid(part.trim());
      if (!distinct.add(id)) {
        throw new InvalidRequestException("exerciseIds must not be repeated: " + id);
      }
      parsed.add(id);
    }
    return List.copyOf(parsed);
  }

  private static UUID parseUuid(String raw) {
    if (raw.isEmpty()) {
      throw new InvalidRequestException("exerciseIds must not contain an empty entry");
    }
    try {
      return UUID.fromString(raw);
    } catch (IllegalArgumentException e) {
      throw new InvalidRequestException("exerciseIds must contain only valid UUIDs");
    }
  }
}
