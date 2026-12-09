package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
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
import com.reprise.exception.FieldViolationException;
import com.reprise.exercise.Exercise;
import com.reprise.exercise.ExerciseKind;
import com.reprise.exercise.ExerciseVisibility;
import com.reprise.session.dto.request.ExerciseSetFields;
import com.reprise.session.dto.request.SessionExerciseFields;

@ExtendWith(MockitoExtension.class)
class SessionExerciseResolverTest {

  @Mock private ExerciseVisibility exerciseVisibility;
  @InjectMocks private SessionExerciseResolver resolver;

  private static SessionExerciseFields kindEntry(
      UUID exerciseId, String customName, SessionExerciseKind kind) {
    return new SessionExerciseFields(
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
        List.of());
  }

  @Test
  void should_seedKindFromExercise_when_entryOmitsKind() {
    // Given
    UUID exerciseId = UuidV7.generate();
    when(exerciseVisibility.defaultKinds(exerciseId, Set.of(exerciseId)))
        .thenReturn(Map.of(exerciseId, ExerciseKind.HOLD));

    // When
    SessionExerciseFields seeded =
        resolver.withSeededKind(exerciseId, List.of(kindEntry(exerciseId, null, null))).get(0);

    // Then
    assertThat(seeded.kind()).isEqualTo(SessionExerciseKind.HOLD);
  }

  @Test
  void should_keepKind_when_entryStatesIt() {
    // Given
    UUID userId = UuidV7.generate();

    // When
    SessionExerciseFields seeded =
        resolver
            .withSeededKind(
                userId, List.of(kindEntry(UuidV7.generate(), null, SessionExerciseKind.STRENGTH)))
            .get(0);

    // Then
    assertThat(seeded.kind()).isEqualTo(SessionExerciseKind.STRENGTH);
    verifyNoInteractions(exerciseVisibility);
  }

  @Test
  void should_leaveKindAbsent_when_entryHasOnlyACustomName() {
    // Given
    UUID userId = UuidV7.generate();

    // When
    SessionExerciseFields seeded =
        resolver.withSeededKind(userId, List.of(kindEntry(null, "Custom stretch", null))).get(0);

    // Then
    assertThat(seeded.kind()).isNull();
    verifyNoInteractions(exerciseVisibility);
  }

  @Test
  void should_askOnceForTheWholeList_when_severalEntriesOmitKind() {
    // Given
    UUID userId = UuidV7.generate();
    UUID first = UuidV7.generate();
    UUID second = UuidV7.generate();
    when(exerciseVisibility.defaultKinds(userId, Set.of(first, second)))
        .thenReturn(Map.of(first, ExerciseKind.CARDIO, second, ExerciseKind.HOLD));

    // When
    List<SessionExerciseFields> seeded =
        resolver.withSeededKind(
            userId,
            List.of(
                kindEntry(first, null, null),
                kindEntry(first, null, null),
                kindEntry(second, null, null)));

    // Then
    assertThat(seeded)
        .extracting(SessionExerciseFields::kind)
        .containsExactly(
            SessionExerciseKind.CARDIO, SessionExerciseKind.CARDIO, SessionExerciseKind.HOLD);
    verify(exerciseVisibility, times(1)).defaultKinds(eq(userId), eq(Set.of(first, second)));
  }

  private static SessionExerciseFields entry(UUID exerciseId, String customName) {
    return new SessionExerciseFields(
        UuidV7.generate(),
        exerciseId,
        customName,
        (short) 0,
        SessionExerciseKind.STRENGTH,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        List.of());
  }

  private static SessionExerciseFields entryAt(UUID id, Short orderIndex) {
    return new SessionExerciseFields(
        id,
        null,
        "Entry",
        orderIndex,
        SessionExerciseKind.STRENGTH,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        List.of());
  }

  private static ExerciseSetFields setAt(UUID id, Short setIndex) {
    return new ExerciseSetFields(
        id,
        setIndex,
        SetType.WORKING,
        null,
        null,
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
  void should_pass_when_theEntryNamesAVisibleExercise() {
    // given
    UUID userId = UuidV7.generate();
    UUID exerciseId = UuidV7.generate();
    when(exerciseVisibility.visibleExercises(eq(userId), any()))
        .thenReturn(Map.of(exerciseId, new Exercise()));

    // when / then
    assertThatCode(() -> resolver.resolveVisible(userId, List.of(entry(exerciseId, null)), true))
        .doesNotThrowAnyException();
  }

  @Test
  void should_refuseWithTheOffendingFieldPath_when_anEntryReferencesAnExerciseTheCallerCannotSee() {
    // given — the second entry's exercise is not returned as visible
    UUID userId = UuidV7.generate();
    UUID visible = UuidV7.generate();
    UUID stranger = UuidV7.generate();
    when(exerciseVisibility.visibleExercises(eq(userId), any()))
        .thenReturn(Map.of(visible, new Exercise()));

    // when
    Throwable thrown =
        catchThrowable(
            () ->
                resolver.resolveVisible(
                    userId, List.of(entry(visible, null), entry(stranger, null)), true));

    // then — the index names the second entry, so the client can find the bad one
    assertThat(thrown).isInstanceOf(FieldViolationException.class);
    assertThat(((FieldViolationException) thrown).errors())
        .extracting(violation -> violation.get("field"))
        .containsExactly("exercises[1].exerciseId");
  }

  /**
   * The assertion that carries this test is {@code verifyNoInteractions}, not the absence of
   * stubbing. Mockito's strict-stub check reports <em>unused</em> stubbings and an argument
   * mismatch against an existing one; an unstubbed call on a mock with no stubbings at all simply
   * returns the default — an empty {@code Map} for a {@code Map} return type — and the resolver
   * would then find nothing to refuse and pass anyway. Without the verify, deleting the early
   * return leaves this green.
   */
  @Test
  void should_notQueryVisibility_when_theEntryNamesOnlyACustomName() {
    // given
    UUID userId = UuidV7.generate();

    // when
    assertThatCode(
            () ->
                resolver.resolveVisible(userId, List.of(entry(null, "Standing Wall March")), true))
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
    when(exerciseVisibility.visibleExercises(eq(userId), any()))
        .thenReturn(Map.of(visible, new Exercise()));

    // when
    Throwable thrown =
        catchThrowable(
            () ->
                resolver.resolveVisible(
                    userId,
                    List.of(
                        entry(strangerOne, null), entry(visible, null), entry(strangerTwo, null)),
                    true));

    // then — both, in one refusal
    assertThat(thrown).isInstanceOf(FieldViolationException.class);
    assertThat(((FieldViolationException) thrown).errors())
        .extracting(violation -> violation.get("field"))
        .containsExactly("exercises[0].exerciseId", "exercises[2].exerciseId");
  }

  @Test
  void should_renumberFromZero_when_theExercisesAreOutOfOrder() {
    // given
    UUID low = UuidV7.generate();
    UUID mid = UuidV7.generate();
    List<SessionExerciseFields> entries =
        List.of(entryAt(mid, (short) 40), entryAt(low, (short) 5));

    // when
    List<SessionExerciseFields> ordered = resolver.inDenseOrder(entries);

    // then
    assertThat(ordered)
        .extracting(SessionExerciseFields::orderIndex)
        .containsExactly((short) 0, (short) 1);
    assertThat(ordered).extracting(SessionExerciseFields::id).containsExactly(low, mid);
  }

  @Test
  void should_renumberFromZero_when_theSetsAreOutOfOrder() {
    // given
    UUID first = UuidV7.generate();
    UUID second = UuidV7.generate();
    List<ExerciseSetFields> sets = List.of(setAt(second, (short) 9), setAt(first, (short) 1));

    // when
    List<ExerciseSetFields> ordered = resolver.setsInDenseOrder(sets);

    // then
    assertThat(ordered)
        .extracting(ExerciseSetFields::setIndex)
        .containsExactly((short) 0, (short) 1);
    assertThat(ordered).extracting(ExerciseSetFields::id).containsExactly(first, second);
  }

  /**
   * {@code inDenseOrderWithSets} joins {@link
   * #should_renumberFromZero_when_theExercisesAreOutOfOrder} and {@link
   * #should_renumberFromZero_when_theSetsAreOutOfOrder} into one call: the exercise list
   * renumbered, and every surviving entry's own set list renumbered with it — formerly proved only
   * indirectly, through {@code WorkoutSessionServiceCreateTest}'s mocked resolver, before this
   * method existed on the resolver itself.
   */
  @Test
  void should_renumberBothTheExercisesAndEachEntrysOwnSets_when_joiningTheDenseOrders() {
    // given: two exercises out of order, each carrying one set out of order
    UUID lowExercise = UuidV7.generate();
    UUID midExercise = UuidV7.generate();
    UUID lowSet = UuidV7.generate();
    UUID highSet = UuidV7.generate();
    SessionExerciseFields mid =
        new SessionExerciseFields(
            midExercise,
            null,
            "Mid",
            (short) 40,
            SessionExerciseKind.STRENGTH,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            List.of(setAt(highSet, (short) 9)));
    SessionExerciseFields low =
        new SessionExerciseFields(
            lowExercise,
            null,
            "Low",
            (short) 5,
            SessionExerciseKind.STRENGTH,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            List.of(setAt(lowSet, (short) 1)));

    // when
    List<SessionExerciseFields> ordered = resolver.inDenseOrderWithSets(List.of(mid, low));

    // then: the exercise list is renumbered from zero, low first
    assertThat(ordered)
        .extracting(SessionExerciseFields::orderIndex)
        .containsExactly((short) 0, (short) 1);
    assertThat(ordered)
        .extracting(SessionExerciseFields::id)
        .containsExactly(lowExercise, midExercise);

    // and: each surviving entry's own set list is renumbered too, joined onto the same result
    assertThat(ordered.get(0).sets())
        .extracting(ExerciseSetFields::id, ExerciseSetFields::setIndex)
        .containsExactly(tuple(lowSet, (short) 0));
    assertThat(ordered.get(1).sets())
        .extracting(ExerciseSetFields::id, ExerciseSetFields::setIndex)
        .containsExactly(tuple(highSet, (short) 0));
  }

  /**
   * The eight training-model components — {@code supersetGroup}, {@code bodyweight} and the five
   * {@code target*} fields on the entry, plus {@code rpe} on the nested set — are the exact ones
   * every other fixture in this class passes {@code null} for. That gap is not academic: {@code
   * inDenseOrderWithSets} once hardcoded {@code supersetGroup}/{@code bodyweight} to {@code null}
   * here, on this rebuild, and only the Testcontainers integration tests (not this fast, mock-only
   * class) caught it. Distinct values on every one of the eight, asserted individually, so a future
   * edit that drops or transposes any single field turns exactly this test red rather than silently
   * building a session missing a pairing, a load, or a rating a client already typed in.
   */
  @Test
  void should_carryEveryNewFieldThrough_when_joiningTheDenseOrders() {
    // given: one entry, one set, every new component carrying a distinct, non-null value. The
    // first component is the ENTRY's own id, not a catalogue exercise id — this fixture names no
    // catalogue exercise at all, only a customName.
    UUID sessionExerciseId = UuidV7.generate();
    UUID setId = UuidV7.generate();
    UUID supersetGroup = UuidV7.generate();
    SessionExerciseFields entry =
        new SessionExerciseFields(
            sessionExerciseId,
            null,
            "Bench Press",
            (short) 3,
            SessionExerciseKind.STRENGTH,
            supersetGroup,
            Boolean.TRUE,
            (short) 4,
            (short) 8,
            null,
            new BigDecimal("62.50"),
            45,
            (short) 90,
            "Ramp to a top set",
            List.of(
                new ExerciseSetFields(
                    setId,
                    (short) 2,
                    SetType.WORKING,
                    (short) 8,
                    null,
                    new BigDecimal("60.00"),
                    false,
                    null,
                    null,
                    null,
                    null,
                    new BigDecimal("7.5"),
                    (short) 90,
                    true,
                    null)));

    // when
    List<SessionExerciseFields> ordered = resolver.inDenseOrderWithSets(List.of(entry));

    // then: the entry's own eight new-field values all survive the rebuild
    SessionExerciseFields result = ordered.getFirst();
    assertThat(result.supersetGroup()).isEqualTo(supersetGroup);
    assertThat(result.bodyweight()).isEqualTo(Boolean.TRUE);
    assertThat(result.targetSets()).isEqualTo((short) 4);
    assertThat(result.targetReps()).isEqualTo((short) 8);
    assertThat(result.targetWeightKg()).isEqualByComparingTo("62.50");
    assertThat(result.targetDurationSeconds()).isEqualTo(45);
    assertThat(result.targetRestSeconds()).isEqualTo((short) 90);

    // and: the nested set's own new field survives the same rebuild
    ExerciseSetFields resultSet = result.sets().getFirst();
    assertThat(resultSet.rpe()).isEqualByComparingTo("7.5");
  }

  /**
   * {@link SessionExerciseFields#sets()} may arrive {@code null} — a payload that omits the list
   * carries no sets, not a malformed one — and {@code inDenseOrderWithSets} has to treat that the
   * same as an empty list rather than fail dereferencing it.
   */
  @Test
  void should_treatANullSetList_asEmpty_when_joiningTheDenseOrders() {
    // given
    SessionExerciseFields entry =
        new SessionExerciseFields(
            UuidV7.generate(),
            null,
            "No sets",
            (short) 0,
            SessionExerciseKind.STRENGTH,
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

    // when
    List<SessionExerciseFields> ordered = resolver.inDenseOrderWithSets(List.of(entry));

    // then
    assertThat(ordered).hasSize(1);
    assertThat(ordered.getFirst().sets()).isEmpty();
  }
}
