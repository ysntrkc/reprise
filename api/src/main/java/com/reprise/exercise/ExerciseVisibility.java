package com.reprise.exercise;

import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Resolves exercises and catalogue metadata the given user may reference.
 *
 * <p>A port rather than a widened {@code ExerciseRepository}: that repository stays
 * package-private, so no other feature can reach past this rule into the catalogue's rows. {@code
 * routine_exercises} is the first caller and {@code session_exercises} will be the second — both
 * need the same answer, and one interface is what keeps it one answer.
 *
 * <p>Whole-list on purpose. A routine may carry twenty entries, and a call per entry is twenty
 * round trips for a question one {@code IN} answers.
 */
public interface ExerciseVisibility {

  /**
   * The subset of {@code exerciseIds} that {@code userId} may reference: rows that exist, are not
   * tombstoned, and are either global catalogue rows or the caller's own.
   *
   * <p>Ids that name no row are simply absent from the result — the caller cannot distinguish "does
   * not exist" from "belongs to someone else", which is the point. An empty input yields an empty
   * result.
   */
  Set<UUID> visibleIds(UUID userId, Collection<UUID> exerciseIds);

  /** Live, visible exercises keyed by id, for session defaults that use their equipment. */
  Map<UUID, Exercise> visibleExercises(UUID userId, Collection<UUID> exerciseIds);

  /**
   * Whether {@code exerciseId} is a global catalogue row or is owned by {@code userId}, including a
   * tombstoned row.
   *
   * <p>This answers whether a historical exercise reference may be read; {@link #visibleIds}
   * remains the live-only answer for callers that show an exercise.
   */
  boolean isVisibleIncludingDeleted(UUID userId, UUID exerciseId);

  /**
   * The subset of {@code exerciseIds} that {@code userId} may reference <b>and</b> that the
   * catalogue records as bodyweight movements — {@code equipment = 'body only'}, the value the
   * {@code free-exercise-db} feed uses and {@code CatalogImportService} stores verbatim.
   *
   * <p>Answers the seed behind {@code routine_exercises.is_bodyweight}: a client that says nothing
   * about a pull-up should not have to, while one that says {@code false} — an assisted machine —
   * must still win. Only the default lives here; whether to apply it is the caller's.
   *
   * <p>Visibility-filtered for {@link #visibleIds}'s reason and not merely for symmetry: an
   * unfiltered answer would tell a caller that a stranger's private exercise exists and what
   * equipment it uses. An id that names no visible row is simply absent, exactly as there.
   *
   * <p>Whole-list on purpose, for the same reason: a routine may carry twenty entries, and a call
   * per entry is twenty round trips for a question one {@code IN} answers.
   */
  Set<UUID> bodyweightIds(UUID userId, Collection<UUID> exerciseIds);

  /**
   * Live, visible exercises mapped to their default entry kind. Empty input yields an empty map.
   */
  Map<UUID, ExerciseKind> defaultKinds(UUID userId, Collection<UUID> exerciseIds);

  /**
   * The visible subset of {@code exerciseIds}, each mapped to its name.
   *
   * <p>An id that names no visible row is <b>absent from the map</b>, exactly as in {@link
   * #visibleIds} and for the same reason: the caller must not be able to tell "does not exist" from
   * "belongs to someone else". An empty input yields an empty map.
   *
   * <p>Added for {@code com.reprise.analytics}, which needs the same two facts at once — whether
   * the caller may ask about an exercise, and what to call it in the response.
   */
  Map<UUID, String> visibleNames(UUID userId, Collection<UUID> exerciseIds);

  /**
   * Live, visible exercises mapped to their stored primary and secondary muscle names.
   *
   * <p>This is the training summary's muscle source; a tombstoned exercise is absent, as in the
   * PWA's mirror. Foreign and missing exercises are also absent. Empty input yields an empty map
   * without a query. An exercise whose primary or secondary muscle list is null or contains a null
   * element maps to empty lists so it remains unattributed.
   */
  Map<UUID, ExerciseMuscles> muscles(UUID userId, Collection<UUID> exerciseIds);

  /**
   * The subset of {@code ids} that {@code userId} may reference historically, each mapped to its
   * name. Includes tombstoned exercises.
   *
   * <p>An id that names no visible row or a foreign private exercise is absent from the map. An
   * empty input yields an empty map.
   */
  Map<UUID, String> namesIncludingDeleted(UUID userId, Set<UUID> ids);
}
