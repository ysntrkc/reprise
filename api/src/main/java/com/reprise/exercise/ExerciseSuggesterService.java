package com.reprise.exercise;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.exercise.dto.response.ExerciseSuggestion;

import lombok.RequiredArgsConstructor;

/**
 * Normalises the uploaded name the same way the stored one was normalised -- through {@link
 * NameNormalizer} and never by hand, so the value the query folds and the value the row holds agree
 * -- and hands the rest to the catalogue's own trigram matching.
 */
@Service
@RequiredArgsConstructor
class ExerciseSuggesterService implements ExerciseSuggester {

  private final ExerciseSuggestionRepository repository;

  @Override
  @Transactional(readOnly = true)
  public List<ExerciseSuggestion> suggest(UUID userId, String name, int limit) {
    if (name == null || name.isBlank() || limit <= 0) {
      return List.of();
    }
    return repository.suggest(userId, NameNormalizer.normalize(name), limit).stream()
        .map(row -> new ExerciseSuggestion(row.getExerciseId(), row.getName(), row.getConfidence()))
        .toList();
  }
}
