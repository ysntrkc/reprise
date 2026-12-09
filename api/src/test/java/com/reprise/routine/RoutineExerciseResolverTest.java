package com.reprise.routine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.reprise.common.util.UuidV7;
import com.reprise.exercise.ExerciseKind;
import com.reprise.exercise.ExerciseVisibility;
import com.reprise.routine.dto.request.RoutineExerciseFields;

@ExtendWith(MockitoExtension.class)
class RoutineExerciseResolverTest {

  private static final UUID USER = UuidV7.generate();

  @Mock private ExerciseVisibility visibility;
  @InjectMocks private RoutineExerciseResolver resolver;

  private static RoutineExerciseFields entry(
      UUID exerciseId, String customName, RoutineExerciseKind kind) {
    return new RoutineExerciseFields(
        UuidV7.generate(),
        exerciseId,
        customName,
        (short) 0,
        kind,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null);
  }

  @Test
  void should_seedKindFromExercise_when_entryOmitsKind() {
    // Given
    UUID exerciseId = UuidV7.generate();
    when(visibility.defaultKinds(USER, Set.of(exerciseId)))
        .thenReturn(Map.of(exerciseId, ExerciseKind.HOLD));

    // When
    RoutineExerciseFields seeded =
        resolver.withSeededKind(USER, List.of(entry(exerciseId, null, null))).get(0);

    // Then
    assertThat(seeded.kind()).isEqualTo(RoutineExerciseKind.HOLD);
  }

  @Test
  void should_keepKind_when_entryStatesIt() {
    // Given
    UUID exerciseId = UuidV7.generate();

    // When
    RoutineExerciseFields seeded =
        resolver
            .withSeededKind(USER, List.of(entry(exerciseId, null, RoutineExerciseKind.STRENGTH)))
            .get(0);

    // Then
    assertThat(seeded.kind()).isEqualTo(RoutineExerciseKind.STRENGTH);
    verifyNoInteractions(visibility);
  }

  @Test
  void should_leaveKindAbsent_when_entryHasOnlyACustomName() {
    // Given
    RoutineExerciseFields entry = entry(null, "Custom stretch", null);

    // When
    RoutineExerciseFields seeded = resolver.withSeededKind(USER, List.of(entry)).get(0);

    // Then
    assertThat(seeded.kind()).isNull();
    verifyNoInteractions(visibility);
  }

  @Test
  void should_askOnceForTheWholeList_when_severalEntriesOmitKind() {
    // Given
    UUID first = UuidV7.generate();
    UUID second = UuidV7.generate();
    when(visibility.defaultKinds(USER, Set.of(first, second)))
        .thenReturn(Map.of(first, ExerciseKind.CARDIO, second, ExerciseKind.HOLD));

    // When
    List<RoutineExerciseFields> seeded =
        resolver.withSeededKind(
            USER,
            List.of(entry(first, null, null), entry(first, null, null), entry(second, null, null)));

    // Then
    assertThat(seeded)
        .extracting(RoutineExerciseFields::kind)
        .containsExactly(
            RoutineExerciseKind.CARDIO, RoutineExerciseKind.CARDIO, RoutineExerciseKind.HOLD);
    verify(visibility, times(1)).defaultKinds(eq(USER), eq(Set.of(first, second)));
  }
}
