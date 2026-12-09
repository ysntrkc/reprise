package com.reprise.exercise;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ExerciseVisibilityServiceTest {

  @Mock private ExerciseRepository exerciseRepository;
  @Mock private ExerciseHistoricalVisibilityRepository historicalRepository;
  @Mock private ExerciseEquipmentRepository equipmentRepository;
  @Mock private ExerciseNameRepository nameRepository;
  @Mock private ExerciseKindRepository kindRepository;
  @InjectMocks private ExerciseVisibilityService visibility;

  @Test
  void should_returnEmptyMapWithoutQuery_when_noIdsGiven() {
    // Given
    UUID user = UUID.randomUUID();

    // When
    Map<UUID, ExerciseMuscles> muscles = visibility.muscles(user, List.of());

    // Then
    assertThat(muscles).isEmpty();
    verifyNoInteractions(
        exerciseRepository,
        historicalRepository,
        equipmentRepository,
        nameRepository,
        kindRepository);
  }

  @Test
  void should_copyStoredMusclesWithoutNormalizing_when_visibleExercisesReturned() {
    // Given
    UUID user = UUID.randomUUID();
    UUID id = UUID.randomUUID();
    List<UUID> ids = List.of(id);
    Exercise exercise = new Exercise();
    exercise.setId(id);
    exercise.setPrimaryMuscles(new ArrayList<>(List.of("Chest", " chest ", "")));
    exercise.setSecondaryMuscles(new ArrayList<>(List.of("Triceps", "Chest", " ")));
    when(nameRepository.findVisible(user, ids)).thenReturn(List.of(exercise));

    // When
    Map<UUID, ExerciseMuscles> muscles = visibility.muscles(user, ids);
    exercise.getPrimaryMuscles().clear();
    exercise.getSecondaryMuscles().clear();

    // Then
    assertThat(muscles)
        .containsExactlyInAnyOrderEntriesOf(
            Map.of(
                id,
                new ExerciseMuscles(
                    List.of("Chest", " chest ", ""), List.of("Triceps", "Chest", " "))));
    assertThatThrownBy(() -> muscles.get(id).primary().add("lats"))
        .isInstanceOf(UnsupportedOperationException.class);
    assertThatThrownBy(() -> muscles.get(id).secondary().add("lats"))
        .isInstanceOf(UnsupportedOperationException.class);
    verify(nameRepository).findVisible(user, ids);
  }

  @Test
  void should_returnEmptyMuscles_when_storedMuscleListContainsNullElement() {
    // Given
    UUID user = UUID.randomUUID();
    UUID id = UUID.randomUUID();
    List<UUID> ids = List.of(id);
    Exercise exercise = new Exercise();
    exercise.setId(id);
    var primary = new ArrayList<String>();
    primary.add("chest");
    primary.add(null);
    exercise.setPrimaryMuscles(primary);
    exercise.setSecondaryMuscles(List.of("triceps"));
    when(nameRepository.findVisible(user, ids)).thenReturn(List.of(exercise));

    // When
    Map<UUID, ExerciseMuscles> muscles = visibility.muscles(user, ids);

    // Then
    assertThat(muscles)
        .containsExactlyInAnyOrderEntriesOf(Map.of(id, new ExerciseMuscles(List.of(), List.of())));
    verify(nameRepository).findVisible(user, ids);
  }

  @Test
  void should_returnEmptyMuscles_when_storedMuscleListIsNull() {
    // Given
    UUID user = UUID.randomUUID();
    UUID id = UUID.randomUUID();
    List<UUID> ids = List.of(id);
    Exercise exercise = new Exercise();
    exercise.setId(id);
    exercise.setPrimaryMuscles(null);
    exercise.setSecondaryMuscles(List.of("triceps"));
    when(nameRepository.findVisible(user, ids)).thenReturn(List.of(exercise));

    // When
    Map<UUID, ExerciseMuscles> muscles = visibility.muscles(user, ids);

    // Then
    assertThat(muscles)
        .containsExactlyInAnyOrderEntriesOf(Map.of(id, new ExerciseMuscles(List.of(), List.of())));
    verify(nameRepository).findVisible(user, ids);
  }
}
