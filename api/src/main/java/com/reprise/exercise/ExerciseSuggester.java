package com.reprise.exercise;

import java.util.List;
import java.util.UUID;

import com.reprise.exercise.dto.response.ExerciseSuggestion;

/**
 * Which visible exercises an uploaded name might mean, best first.
 *
 * <p>A second port beside {@link ExerciseVisibility} rather than another method on it: that
 * interface answers "may this user reference these ids", and an importer asking "what could this
 * text mean" is a different question with a different caller. Both keep {@code ExerciseRepository}
 * package-private, which is the rule neither may break.
 */
public interface ExerciseSuggester {

  /**
   * Visible exercises whose name matches {@code name} at the catalogue's own trigram threshold,
   * ordered by confidence and then by name so ties are stable.
   *
   * <p>An empty list is an answer, not a failure: it means nothing cleared the threshold, and the
   * confirm step offers to create the exercise instead.
   */
  List<ExerciseSuggestion> suggest(UUID userId, String name, int limit);
}
