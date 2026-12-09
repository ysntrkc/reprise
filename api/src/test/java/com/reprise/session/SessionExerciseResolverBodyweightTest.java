package com.reprise.session;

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
import com.reprise.session.dto.request.SessionExerciseFields;

/**
 * The catalogue seed behind {@code session_exercises.is_bodyweight}, with the port mocked — the
 * session-side twin of {@code RoutineExerciseResolverBodyweightTest}, asserting the same rules
 * because a client must not get two answers for the same movement depending on which route wrote
 * it.
 *
 * <p>What this class cannot prove is the {@code equipment} literal itself — a mocked port agrees
 * with whatever the production code believes the spelling to be. {@code SessionBodyweightSeedIT}
 * puts a real row in front of it, and is the only thing that catches a wrong one.
 */
@ExtendWith(MockitoExtension.class)
class SessionExerciseResolverBodyweightTest {

  private static final UUID USER = UuidV7.generate();

  @Mock private ExerciseVisibility exerciseVisibility;
  @InjectMocks private SessionExerciseResolver resolver;

  @Captor private ArgumentCaptor<Collection<UUID>> askedAbout;

  private static SessionExerciseFields entry(
      UUID exerciseId, String customName, Boolean bodyweight) {
    return new SessionExerciseFields(
        UuidV7.generate(),
        exerciseId,
        customName,
        (short) 0,
        SessionExerciseKind.STRENGTH,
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
  void should_seedTheFlagTrue_when_theEntryOmitsItAndTheCatalogueSaysBodyweight() {
    // given: an entry naming a bodyweight movement and saying nothing about the flag
    UUID pullUp = UuidV7.generate();
    when(exerciseVisibility.bodyweightIds(eq(USER), any())).thenReturn(Set.of(pullUp));

    // when
    List<SessionExerciseFields> seeded =
        resolver.withSeededBodyweight(USER, List.of(entry(pullUp, null, null)));

    // then
    assertThat(seeded).extracting(SessionExerciseFields::bodyweight).containsExactly(true);
  }

  @Test
  void should_seedTheFlagFalse_when_theCatalogueExerciseNamesEquipment() {
    // given: a barbell movement — visible, but not bodyweight
    UUID benchPress = UuidV7.generate();
    when(exerciseVisibility.bodyweightIds(eq(USER), any())).thenReturn(Set.of());

    // when
    List<SessionExerciseFields> seeded =
        resolver.withSeededBodyweight(USER, List.of(entry(benchPress, null, null)));

    // then
    assertThat(seeded).extracting(SessionExerciseFields::bodyweight).containsExactly(false);
  }

  /**
   * The seed is a default, not an override — {@code != null}, not {@code Boolean.TRUE.equals}. A
   * client that has decided this pull-up is done on an assisted machine sends {@code false}, and
   * only a null test can tell that from a field the client never filled in.
   */
  @Test
  void should_keepTheClientsOwnFalse_when_theEntryStatesItExplicitly() {
    // given: an exercise the catalogue would seed true, with the client saying false
    UUID pullUp = UuidV7.generate();

    // when
    List<SessionExerciseFields> seeded =
        resolver.withSeededBodyweight(USER, List.of(entry(pullUp, null, false)));

    // then: the client wins, and the catalogue is not even asked
    assertThat(seeded).extracting(SessionExerciseFields::bodyweight).containsExactly(false);
    verifyNoInteractions(exerciseVisibility);
  }

  @Test
  void should_seedTheFlagFalse_when_theEntryNamesNoCatalogueExercise() {
    // given: a customName-only entry — there is no row to read equipment from
    // when
    List<SessionExerciseFields> seeded =
        resolver.withSeededBodyweight(USER, List.of(entry(null, "Handstand hold", null)));

    // then
    assertThat(seeded).extracting(SessionExerciseFields::bodyweight).containsExactly(false);
    verifyNoInteractions(exerciseVisibility);
  }

  /**
   * One call for the whole list, and one id per exercise however many entries name it — a session
   * legitimately carries the same exercise twice, and {@link ExerciseVisibility}'s whole-list shape
   * exists precisely so neither costs a round trip of its own.
   */
  @Test
  void should_askTheCatalogueOnce_when_severalEntriesNeedSeeding() {
    // given: four entries over two exercises, one of which already states its flag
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

  /**
   * Every other field survives the copy. {@code withBodyweight} rebuilds the record by hand, so a
   * component threaded through in the wrong position — or forgotten when the next one is added —
   * compiles and silently drops what the client sent, the same bug shape {@code
   * inDenseOrderWithSets} once had.
   */
  @Test
  void should_carryEveryOtherFieldThrough_when_anEntryIsSeeded() {
    // given: an entry with every component distinct from its neighbours
    UUID exerciseId = UuidV7.generate();
    UUID entryId = UuidV7.generate();
    UUID group = UuidV7.generate();
    when(exerciseVisibility.bodyweightIds(eq(USER), any())).thenReturn(Set.of(exerciseId));
    SessionExerciseFields entry =
        new SessionExerciseFields(
            entryId,
            exerciseId,
            "Weighted Pullups",
            (short) 3,
            SessionExerciseKind.CARDIO,
            group,
            null,
            (short) 4,
            (short) 6,
            null,
            new java.math.BigDecimal("80.00"),
            600,
            (short) 120,
            "felt heavy",
            List.of());

    // when
    SessionExerciseFields seeded = resolver.withSeededBodyweight(USER, List.of(entry)).get(0);

    // then
    assertThat(seeded)
        .isEqualTo(
            new SessionExerciseFields(
                entryId,
                exerciseId,
                "Weighted Pullups",
                (short) 3,
                SessionExerciseKind.CARDIO,
                group,
                true,
                (short) 4,
                (short) 6,
                null,
                new java.math.BigDecimal("80.00"),
                600,
                (short) 120,
                "felt heavy",
                List.of()));
  }

  @Test
  void should_returnAnEmptyList_when_thereAreNoEntries() {
    // given, when
    List<SessionExerciseFields> seeded = resolver.withSeededBodyweight(USER, List.of());

    // then
    assertThat(seeded).isEmpty();
    verifyNoInteractions(exerciseVisibility);
  }
}
