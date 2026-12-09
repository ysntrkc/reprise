package com.reprise.exercise;

import java.time.Clock;
import java.util.Collection;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.exercise.dto.request.CreateExerciseRequest;

import lombok.RequiredArgsConstructor;

/**
 * Delegates to the one creation path there is, so an exercise created by an import is the same kind
 * of row as one created from the exercise editor -- same normalisation, same duplicate rule, same
 * ownership.
 */
@Service
@RequiredArgsConstructor
class CustomExerciseCreatorService implements CustomExerciseCreator {

  private final ExerciseCatalogService catalogService;
  private final ExerciseSyncFeedRepository feed;
  private final Clock clock;

  @Override
  @Transactional
  public void restamp(UUID userId, Collection<UUID> ids) {
    if (!ids.isEmpty()) {
      feed.restamp(userId, ids, clock.instant());
    }
  }

  @Override
  public UUID createCustom(UUID userId, String name) {
    return catalogService
        .create(
            userId,
            new CreateExerciseRequest(
                null, name, null, null, null, null, null, null, null, null, null, null))
        .id();
  }
}
