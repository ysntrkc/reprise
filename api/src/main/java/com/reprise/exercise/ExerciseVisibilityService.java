package com.reprise.exercise;

import static java.util.stream.Collectors.toMap;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

/**
 * The catalogue's answer to "may this user reference these exercises?", and the only thing about an
 * exercise that leaves this package as data rather than a DTO.
 *
 * <p>Its own class rather than a method on {@code ExerciseCatalogService}, and public where that
 * one is package-private, for the reason {@link ExerciseFilterService} is public: it has a caller
 * in another package. Exposing it as {@link ExerciseVisibility} rather than widening {@code
 * ExerciseRepository} keeps that caller to one question — a widened repository would let {@code
 * com.reprise.routine} read rows directly and decide visibility for itself, which is how two
 * disagreeing copies of this rule come into being.
 */
@Service
@RequiredArgsConstructor
public class ExerciseVisibilityService implements ExerciseVisibility {

  private final ExerciseRepository exerciseRepository;
  private final ExerciseHistoricalVisibilityRepository exerciseHistoricalVisibilityRepository;
  private final ExerciseEquipmentRepository exerciseEquipmentRepository;
  private final ExerciseNameRepository exerciseNameRepository;
  private final ExerciseKindRepository exerciseKindRepository;

  /**
   * One query for the whole list.
   *
   * <p>The empty case returns early to save a round trip, and for no stronger reason than that.
   * Sending it down is <em>safe</em>: Hibernate renders an empty list as a constant-false predicate
   * rather than an empty {@code IN ()}, and the statement it emitted when this guard was removed to
   * check was {@code select e1_0.id from exercises e1_0 where 1=0 and e1_0.deleted_at is null and
   * (...)}, which runs and returns nothing. So this is an optimisation, not a correctness guard,
   * and deleting it changes only the number of statements issued.
   */
  @Override
  @Transactional(readOnly = true)
  public Set<UUID> visibleIds(UUID userId, Collection<UUID> exerciseIds) {
    if (exerciseIds.isEmpty()) {
      return Set.of();
    }
    return exerciseRepository.findVisibleIds(userId, exerciseIds);
  }

  @Override
  @Transactional(readOnly = true)
  public Map<UUID, Exercise> visibleExercises(UUID userId, Collection<UUID> exerciseIds) {
    if (exerciseIds.isEmpty()) {
      return Map.of();
    }
    return exerciseNameRepository.findVisible(userId, exerciseIds).stream()
        .collect(toMap(Exercise::getId, exercise -> exercise));
  }

  @Override
  @Transactional(readOnly = true)
  public boolean isVisibleIncludingDeleted(UUID userId, UUID exerciseId) {
    return exerciseHistoricalVisibilityRepository.existsVisibleIncludingDeleted(userId, exerciseId);
  }

  /**
   * One query for the whole list, and the empty case returns early for {@link #visibleIds}'s reason
   * — a saved round trip, not a correctness guard.
   */
  @Override
  @Transactional(readOnly = true)
  public Set<UUID> bodyweightIds(UUID userId, Collection<UUID> exerciseIds) {
    if (exerciseIds.isEmpty()) {
      return Set.of();
    }
    return exerciseEquipmentRepository.findBodyweightIds(userId, exerciseIds);
  }

  @Override
  @Transactional(readOnly = true)
  public Map<UUID, ExerciseKind> defaultKinds(UUID userId, Collection<UUID> exerciseIds) {
    if (exerciseIds.isEmpty()) {
      return Map.of();
    }
    return exerciseKindRepository.findVisibleDefaultKinds(userId, exerciseIds).stream()
        .collect(toMap(row -> (UUID) row[0], row -> (ExerciseKind) row[1]));
  }

  @Override
  @Transactional(readOnly = true)
  public Map<UUID, String> visibleNames(UUID userId, Collection<UUID> exerciseIds) {
    if (exerciseIds.isEmpty()) {
      return Map.of();
    }
    return exerciseNameRepository.findVisibleNames(userId, exerciseIds).stream()
        .collect(toMap(row -> (UUID) row[0], row -> (String) row[1]));
  }

  @Override
  @Transactional(readOnly = true)
  public Map<UUID, ExerciseMuscles> muscles(UUID userId, Collection<UUID> exerciseIds) {
    if (exerciseIds.isEmpty()) {
      return Map.of();
    }
    return exerciseNameRepository.findVisible(userId, exerciseIds).stream()
        .collect(toMap(Exercise::getId, ExerciseVisibilityService::toExerciseMuscles));
  }

  private static ExerciseMuscles toExerciseMuscles(Exercise e) {
    List<String> primary = e.getPrimaryMuscles();
    List<String> secondary = e.getSecondaryMuscles();
    if (containsNullOrIsNull(primary) || containsNullOrIsNull(secondary)) {
      return new ExerciseMuscles(List.of(), List.of());
    }
    return new ExerciseMuscles(List.copyOf(primary), List.copyOf(secondary));
  }

  private static boolean containsNullOrIsNull(List<String> list) {
    return list == null || list.stream().anyMatch(Objects::isNull);
  }

  @Override
  @Transactional(readOnly = true)
  public Map<UUID, String> namesIncludingDeleted(UUID userId, Set<UUID> ids) {
    if (ids.isEmpty()) {
      return Map.of();
    }
    return exerciseHistoricalVisibilityRepository.findNamesIncludingDeleted(userId, ids).stream()
        .collect(toMap(row -> (UUID) row[0], row -> (String) row[1]));
  }
}
