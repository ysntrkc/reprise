package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;

import org.junit.jupiter.api.Test;

import com.reprise.routine.RoutineExerciseKind;

class SessionExerciseKindTest {

  /**
   * Sub-project 2c converts {@code SessionExerciseKind} to {@code RoutineExerciseKind} and back, by
   * name, in both directions — {@code RoutineDraftFactory.composeExercise} and {@code
   * SessionDraftFactory.composeExercise}. Neither conversion is guarded by anything but {@code
   * valueOf}, so a constant added to one enum and not the other would throw {@code
   * IllegalArgumentException} at one of those two production lines rather than failing here. This
   * is the test that fails first, the whole reason duplicating the constants across the two enums
   * is safe. {@code SessionPlaceTest} was this same guard for {@code SessionPlace}/{@code
   * RoutinePlace}; both enums are gone as of the {@code place_id} cutover, so that guard is gone
   * with them rather than left pointing at a pair of deleted types.
   */
  @Test
  void should_carryTheSameConstantsAsRoutineExerciseKind_when_comparedByName() {
    // given
    var sessionNames =
        Arrays.stream(SessionExerciseKind.values()).map(Enum::name).sorted().toList();

    // when
    var routineNames =
        Arrays.stream(RoutineExerciseKind.values()).map(Enum::name).sorted().toList();

    // then
    assertThat(sessionNames).isEqualTo(routineNames);
  }
}
