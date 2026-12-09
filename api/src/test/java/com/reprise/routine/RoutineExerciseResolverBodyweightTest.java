package com.reprise.routine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.reprise.common.util.UuidV7;
import com.reprise.exercise.ExerciseVisibility;
import com.reprise.routine.dto.request.RoutineExerciseFields;

/**
 * The catalogue seed behind {@code routine_exercises.is_bodyweight}, with the port mocked.
 *
 * <p>What this class cannot prove is the {@code equipment} literal itself — a mocked port agrees
 * with whatever the production code believes the spelling to be. {@code RoutineBodyweightSeedIT}
 * puts a real row in front of it, and is the only thing that catches a wrong one.
 */
@ExtendWith(MockitoExtension.class)
class RoutineExerciseResolverBodyweightTest {

  private static final UUID USER = UuidV7.generate();

  @Mock private ExerciseVisibility exerciseVisibility;
  @InjectMocks private RoutineExerciseResolver resolver;

  @Captor private ArgumentCaptor<Collection<UUID>> askedAbout;

  private static RoutineExerciseFields entry(
      UUID exerciseId, String customName, Boolean bodyweight) {
    return new RoutineExerciseFields(
        UuidV7.generate(),
        exerciseId,
        customName,
        (short) 0,
        RoutineExerciseKind.STRENGTH,
        null,
        bodyweight,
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
  void should_seedTheFlagFromTheCatalogue_when_theEntryOmitsIt() {
    // given: one bodyweight exercise and one the catalogue does not call bodyweight
    UUID pullUp = UuidV7.generate();
    UUID benchPress = UuidV7.generate();
    when(exerciseVisibility.bodyweightIds(eq(USER), any())).thenReturn(Set.of(pullUp));

    // when
    List<RoutineExerciseFields> seeded =
        resolver.withSeededBodyweight(
            USER, List.of(entry(pullUp, null, null), entry(benchPress, null, null)));

    // then
    assertThat(seeded).extracting(RoutineExerciseFields::bodyweight).containsExactly(true, false);
  }

  /**
   * The seed is a default, not an override: {@code != null} rather than {@code
   * Boolean.TRUE.equals}, which is what lets a client say a pull-up on an assisted machine is not
   * bodyweight — and, in the other direction, that a weighted carry is.
   */
  @Test
  void should_keepTheClientsOwnValue_when_theEntryStatesTheFlag() {
    // given: the catalogue disagrees with the client about both entries
    UUID pullUp = UuidV7.generate();
    UUID benchPress = UuidV7.generate();

    // when
    List<RoutineExerciseFields> seeded =
        resolver.withSeededBodyweight(
            USER, List.of(entry(pullUp, null, false), entry(benchPress, null, true)));

    // then: the client's values survive, and the catalogue is not even consulted
    assertThat(seeded).extracting(RoutineExerciseFields::bodyweight).containsExactly(false, true);
    verifyNoInteractions(exerciseVisibility);
  }

  @Test
  void should_seedFalse_when_theEntryNamesNoExercise() {
    // given: a customName-only entry — there is no row to read equipment from
    List<RoutineExerciseFields> entries = List.of(entry(null, "Handstand hold", null));

    // when
    List<RoutineExerciseFields> seeded = resolver.withSeededBodyweight(USER, entries);

    // then
    assertThat(seeded).extracting(RoutineExerciseFields::bodyweight).containsExactly(false);
    verifyNoInteractions(exerciseVisibility);
  }

  /**
   * One call for the whole list, and one id per exercise however many entries name it — a routine
   * legitimately carries the same exercise twice, and {@link ExerciseVisibility}'s whole-list shape
   * exists precisely so neither costs a round trip of its own.
   */
  @Test
  void should_askTheCatalogueOnce_when_severalEntriesNeedSeeding() {
    // given: three entries over two exercises, one of which already states its flag
    UUID pullUp = UuidV7.generate();
    UUID dip = UuidV7.generate();
    when(exerciseVisibility.bodyweightIds(eq(USER), any())).thenReturn(Set.of(pullUp, dip));

    // when
    resolver.withSeededBodyweight(
        USER,
        List.of(
            entry(pullUp, null, null),
            entry(pullUp, null, null),
            entry(dip, null, null),
            entry(dip, null, false)));

    // then
    verify(exerciseVisibility, times(1)).bodyweightIds(eq(USER), askedAbout.capture());
    assertThat(askedAbout.getValue()).containsExactly(pullUp, dip);
  }

  @Test
  void should_returnAnEmptyList_when_thereAreNoEntries() {
    // given, when
    List<RoutineExerciseFields> seeded = resolver.withSeededBodyweight(USER, List.of());

    // then
    assertThat(seeded).isEmpty();
    verifyNoInteractions(exerciseVisibility);
  }
}
