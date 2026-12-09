package com.reprise.exercise;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.exercise.dto.request.CreateExerciseRequest;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
class SharedExercisesService implements SharedExercises {

  private final ExerciseNameRepository names;
  private final ExerciseCatalogService catalogService;

  @Override
  @Transactional(readOnly = true)
  public Map<UUID, SharedExercise> describe(UUID ownerId, Collection<UUID> exerciseIds) {
    if (exerciseIds.isEmpty()) return Map.of();
    return names.findOwnOrCatalogueIncludingDeleted(ownerId, exerciseIds).stream()
        .collect(Collectors.toUnmodifiableMap(Exercise::getId, SharedExercisesService::toShared));
  }

  @Override
  @Transactional
  public Optional<UUID> adopt(UUID recipientId, SharedExercise exercise) {
    if (exercise.catalogue()) {
      return exercise.live() ? Optional.of(exercise.id()) : Optional.empty();
    }
    return Optional.of(
        names
            .findLiveOwnIdByNormalizedName(recipientId, NameNormalizer.normalize(exercise.name()))
            .orElseGet(() -> catalogService.create(recipientId, copyRequest(exercise)).id()));
  }

  private static CreateExerciseRequest copyRequest(SharedExercise e) {
    return new CreateExerciseRequest(
        null,
        e.name(),
        null,
        null,
        null,
        null,
        e.equipment(),
        null,
        e.primaryMuscles(),
        e.secondaryMuscles(),
        e.instructions(),
        e.defaultKind());
  }

  private static SharedExercise toShared(Exercise e) {
    return new SharedExercise(
        e.getId(),
        e.getOwnerId() == null,
        e.getDeletedAt() == null,
        e.getName(),
        e.getDefaultKind(),
        e.getEquipment(),
        List.copyOf(e.getPrimaryMuscles()),
        List.copyOf(e.getSecondaryMuscles()),
        e.getInstructions() == null ? null : List.copyOf(e.getInstructions()));
  }
}
