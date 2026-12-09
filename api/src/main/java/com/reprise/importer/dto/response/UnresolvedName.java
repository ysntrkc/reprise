package com.reprise.importer.dto.response;

import java.util.List;

import com.reprise.exercise.dto.response.ExerciseSuggestion;

/**
 * An exercise name in the upload that names no exercise this user may reference, with what the
 * catalogue thinks it might mean.
 *
 * <p>An empty {@code suggestions} list is an answer rather than a failure: nothing cleared the
 * matching threshold, and the confirm step offers to create the exercise or skip its rows.
 */
public record UnresolvedName(String name, List<ExerciseSuggestion> suggestions) {

  public UnresolvedName {
    suggestions = List.copyOf(suggestions);
  }
}
