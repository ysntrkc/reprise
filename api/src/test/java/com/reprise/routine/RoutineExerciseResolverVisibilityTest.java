package com.reprise.routine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.reprise.common.util.UuidV7;
import com.reprise.exception.FieldViolationException;
import com.reprise.exception.InvalidRequestException;
import com.reprise.exercise.ExerciseVisibility;
import com.reprise.routine.dto.request.RoutineExerciseFields;

@ExtendWith(MockitoExtension.class)
class RoutineExerciseResolverVisibilityTest {

  @Mock private ExerciseVisibility exerciseVisibility;
  @InjectMocks private RoutineExerciseResolver resolver;

  private static RoutineExerciseFields entry(UUID exerciseId, String customName) {
    return new RoutineExerciseFields(
        UuidV7.generate(),
        exerciseId,
        customName,
        (short) 0,
        RoutineExerciseKind.STRENGTH,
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
  void should_nameTheOffendingIndex_when_anEntryReferencesAnExerciseTheCallerCannotSee() {
    // given — the second entry's exercise is not returned as visible
    UUID userId = UuidV7.generate();
    UUID visible = UuidV7.generate();
    UUID stranger = UuidV7.generate();
    when(exerciseVisibility.visibleIds(eq(userId), any())).thenReturn(Set.of(visible));

    // when / then — the index must be in the message, or the client cannot find the bad entry
    assertThatThrownBy(
            () ->
                resolver.requireVisible(
                    userId, List.of(entry(visible, null), entry(stranger, null))))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("1");
  }

  /**
   * The assertion that carries this test is {@code verifyNoInteractions}, not the absence of
   * stubbing. Mockito's strict-stub check reports <em>unused</em> stubbings and an argument
   * mismatch against an existing one; an unstubbed call on a mock with no stubbings at all simply
   * returns the default — an empty {@code Set} for a {@code Set} return type — and the resolver
   * would then find nothing to refuse and pass anyway. Without the verify, deleting the early
   * return leaves this green.
   */
  @Test
  void should_notQueryAtAll_when_everyEntryCarriesOnlyACustomName() {
    // given — entries that reference no exercise at all
    UUID userId = UuidV7.generate();

    // when
    assertThatCode(
            () -> resolver.requireVisible(userId, List.of(entry(null, "Standing Wall March"))))
        .doesNotThrowAnyException();

    // then — no round trip for a list that references nothing
    verifyNoInteractions(exerciseVisibility);
  }

  @Test
  void should_nameEveryOffendingIndex_when_severalEntriesReferenceExercisesTheCallerCannotSee() {
    // given — the first and the last entry name exercises this caller cannot use
    UUID userId = UuidV7.generate();
    UUID visible = UuidV7.generate();
    UUID strangerOne = UuidV7.generate();
    UUID strangerTwo = UuidV7.generate();
    when(exerciseVisibility.visibleIds(eq(userId), any())).thenReturn(Set.of(visible));

    // when
    Throwable thrown =
        catchThrowable(
            () ->
                resolver.requireVisible(
                    userId,
                    List.of(
                        entry(strangerOne, null), entry(visible, null), entry(strangerTwo, null))));

    // then — both, in one refusal. The answer already knows about every entry, so stopping at the
    // first would make a client with three bad ids pay three round trips to be told three things.
    assertThat(thrown).isInstanceOf(FieldViolationException.class);
    assertThat(((FieldViolationException) thrown).errors())
        .extracting(violation -> violation.get("field"))
        .containsExactly("exercises[0].exerciseId", "exercises[2].exerciseId");
  }

  @Test
  void should_pass_when_everyReferencedExerciseIsVisible() {
    // given
    UUID userId = UuidV7.generate();
    UUID first = UuidV7.generate();
    UUID second = UuidV7.generate();
    when(exerciseVisibility.visibleIds(eq(userId), any())).thenReturn(Set.of(first, second));

    // when / then
    assertThatCode(
            () -> resolver.requireVisible(userId, List.of(entry(first, null), entry(second, null))))
        .doesNotThrowAnyException();
  }
}
