package com.reprise.session;

import static com.reprise.common.web.QueryParameterValidation.date;
import static com.reprise.common.web.QueryParameterValidation.requireKnown;
import static com.reprise.common.web.QueryParameterValidation.single;
import static com.reprise.common.web.QueryParameterValidation.uuid;

import java.time.LocalDate;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.reprise.common.dto.CursorRequest;
import com.reprise.common.web.QueryParameterValidation;
import com.reprise.exception.InvalidRequestException;

import lombok.Builder;

/**
 * The query parameters for the session history read, bound by {@link #from} exactly as {@code
 * ExerciseSearchCriteria.from} binds the catalogue's and {@code RoutineSearchCriteria.from} binds a
 * routine list's: an unrecognised parameter and a repeated one are both refused rather than
 * tolerated, for the same reason in every one of the three — Spring drops an unknown
 * {@code @RequestParam} silently, and a client that misspelt a filter would otherwise be shown
 * unfiltered history as though it had been filtered.
 *
 * <p>Eight optional fields is why {@code CLAUDE.md} names this type as this project's justified
 * Builder use: {@link #builder} keeps call sites readable where a positional constructor of this
 * width would not. {@code WorkoutSessionResponse} carries no builder of its own — MapStruct
 * generates its construction, so a hand-written builder would have no caller.
 *
 * <p>{@code limit} follows {@link CursorRequest}: zero means unspecified, and the default is
 * substituted there rather than restated here.
 */
@Builder
record SessionSearchCriteria(
    LocalDate from,
    LocalDate to,
    UUID placeId,
    UUID routineId,
    UUID exerciseId,
    SessionStatus status,
    String cursor,
    int limit) {

  private static final Set<String> KNOWN_PARAMETERS =
      Set.of("from", "to", "placeId", "routineId", "exerciseId", "status", "cursor", "limit");

  /** This route's own wording for a malformed date, which its tests and clients already know. */
  private static final String ISO_DATE = "an ISO date";

  /** The filters as the OpenAPI document publishes them on {@code GET /workout-sessions}. */
  static final String FROM_DESCRIPTION = "First day to include, as yyyy-MM-dd.";

  static final String TO_DESCRIPTION = "Last day to include, as yyyy-MM-dd.";

  static final String PLACE_ID_DESCRIPTION =
      "Only sessions logged at this place; a malformed id is refused with 400.";

  static final String ROUTINE_ID_DESCRIPTION =
      "Only sessions composed from this routine; a malformed id is refused with 400.";

  static final String EXERCISE_ID_DESCRIPTION =
      "Only sessions that contain this exercise; a malformed id is refused with 400.";

  static final String STATUS_DESCRIPTION =
      "Only sessions in this status; any other value is refused with 400.";

  /**
   * Binds the query string, refusing anything this endpoint does not understand and any known
   * parameter sent more than once — the same two refusals {@code ExerciseSearchCriteria.from} and
   * {@code RoutineSearchCriteria.from} make, for the identical reason.
   *
   * <p>A value that does not parse — a date, an id or a status — is refused with a 400 rather than
   * treated as "no filter": a lookup that swallowed the failure would serve the caller their whole
   * unfiltered history while they believe they filtered it.
   *
   * <p><b>The id parse is also {@code placeId}'s guard, and it is deliberately weaker than the
   * {@code place} enum's used to be.</b> {@code place=MOON} was refused because {@code
   * SessionPlace} had a closed value set the server could check a raw string against — that enum is
   * deleted, and V16 left nothing in its place with a membership test; a UUID has no such set;
   * there is no "well-formed but not a real enum constant" case, only "well-formed" or "malformed".
   * So a malformed {@code placeId} (not parseable as a UUID) is a 400, exactly as {@code
   * place=MOON} was. A well-formed but unknown {@code placeId} is <b>not</b> refused here — it is
   * not this binding's failure mode at all, because the value parsed successfully and genuinely is
   * a UUID the server can filter with. {@link SessionSpecifications#atPlace} then applies it as an
   * ordinary equality predicate; a caller's own places narrow it further, and a stranger's or a
   * nonexistent place's id both come back as an empty page. <b>This binding deliberately does not
   * look the id up</b> — checking existence, or checking ownership, here would turn the filter into
   * an oracle answering "does this place id exist" or "does it belong to someone else" for any
   * caller who can guess or enumerate ids, which is exactly the leak {@code PATCH /places/{id}} had
   * to be corrected out of earlier in this sub-project. Sessions are owner-scoped by {@link
   * SessionSpecifications#ownedBy} regardless of which place a caller names, so no lookup is needed
   * to keep one caller's filter from returning another caller's sessions.
   *
   * <p>Takes the parameter map rather than the request so that it stays a pure function.
   */
  static SessionSearchCriteria from(Map<String, String[]> parameterMap) {
    requireKnown(parameterMap, KNOWN_PARAMETERS);
    return new SessionSearchCriteria(
        date("from", single(parameterMap, "from"), ISO_DATE),
        date("to", single(parameterMap, "to"), ISO_DATE),
        uuid("placeId", single(parameterMap, "placeId")),
        uuid("routineId", single(parameterMap, "routineId")),
        uuid("exerciseId", single(parameterMap, "exerciseId")),
        parseStatus(single(parameterMap, "status")),
        single(parameterMap, "cursor"),
        QueryParameterValidation.limit(single(parameterMap, "limit")));
  }

  /**
   * Refused rather than resolved leniently, for the same reason the id filters are — {@code
   * place}'s own version of this guard now lives in {@code placeId}'s, because a UUID has no closed
   * value set for this style of guard to reject membership against, but the underlying property is
   * identical: a value the server cannot interpret must be refused, never silently dropped. This is
   * the lookup Step 3's mutation replaces with a null-on-failure version to prove the strict tests
   * discriminate: a client that sent {@code status=CANCELLED} must be told the value is invalid,
   * not served its unfiltered history.
   */
  private static SessionStatus parseStatus(String raw) {
    if (raw == null) {
      return null;
    }
    try {
      return SessionStatus.valueOf(raw);
    } catch (IllegalArgumentException e) {
      throw new InvalidRequestException("status must be one of DRAFT, COMPLETED");
    }
  }
}
