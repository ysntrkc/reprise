package com.reprise.routine;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.reprise.routine.dto.request.RoutineExerciseFields;

class RoutineExerciseResolverOrderTest {

  private final RoutineExerciseResolver resolver = new RoutineExerciseResolver(null);

  private static RoutineExerciseFields at(UUID id, Short orderIndex) {
    return new RoutineExerciseFields(
        id,
        null,
        "Entry",
        orderIndex,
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

  private static final UUID LOW = UUID.fromString("018f0000-0000-7000-8000-000000000001");
  private static final UUID MID = UUID.fromString("018f0000-0000-7000-8000-000000000002");
  private static final UUID HIGH = UUID.fromString("018f0000-0000-7000-8000-000000000003");

  @Test
  void should_closeTheGaps_when_theClientLeavesThem() {
    // given
    List<RoutineExerciseFields> entries =
        List.of(at(LOW, (short) 5), at(MID, (short) 40), at(HIGH, (short) 200));

    // when
    List<RoutineExerciseFields> ordered = resolver.inDenseOrder(entries);

    // then
    assertThat(ordered)
        .extracting(RoutineExerciseFields::orderIndex)
        .containsExactly((short) 0, (short) 1, (short) 2);
    assertThat(ordered).extracting(RoutineExerciseFields::id).containsExactly(LOW, MID, HIGH);
  }

  /**
   * Distinct ids at one index, given in reverse. {@code Stream.sorted()} is stable, so without the
   * id tie-break the client's arbitrary input order leaks straight into storage: two clients
   * sending the same set in different orders would store two different orders.
   */
  @Test
  void should_breakTiesById_when_twoEntriesShareAnOrderIndex() {
    // given
    List<RoutineExerciseFields> entries = List.of(at(HIGH, (short) 7), at(LOW, (short) 7));

    // when
    List<RoutineExerciseFields> ordered = resolver.inDenseOrder(entries);

    // then
    assertThat(ordered).extracting(RoutineExerciseFields::id).containsExactly(LOW, HIGH);
    assertThat(ordered)
        .extracting(RoutineExerciseFields::orderIndex)
        .containsExactly((short) 0, (short) 1);
  }

  @Test
  void should_sortAMissingIndexLast_when_theClientOmitsIt() {
    // given
    List<RoutineExerciseFields> entries = List.of(at(LOW, null), at(MID, (short) 3));

    // when
    List<RoutineExerciseFields> ordered = resolver.inDenseOrder(entries);

    // then
    assertThat(ordered).extracting(RoutineExerciseFields::id).containsExactly(MID, LOW);
  }

  /**
   * Two entries with no id and no order index. Both are legal on their own — {@code customName}
   * alone satisfies BR-01, and an absent {@code orderIndex} is what a client appending to the end
   * of a list sends — and the two together are the ordinary shape of "add these two exercises".
   *
   * <p>They tie <em>by construction</em>: a null {@code orderIndex} maps to {@code
   * Integer.MAX_VALUE}, so the first comparator returns 0 and the id tie-break is reached with
   * nothing to compare. That made a well-formed payload a 500.
   */
  @Test
  void should_keepBothEntries_when_neitherCarriesAnIdOrAnOrderIndex() {
    // given
    List<RoutineExerciseFields> entries = List.of(at(null, null), at(null, null));

    // when
    List<RoutineExerciseFields> ordered = resolver.inDenseOrder(entries);

    // then: numbered densely, and neither entry lost
    assertThat(ordered)
        .extracting(RoutineExerciseFields::orderIndex)
        .containsExactly((short) 0, (short) 1);
  }

  /**
   * An entry with an id and one without, tied on order index. The one with an id sorts first, so
   * the order is decided by something rather than by chance — the alternative is the input-order
   * leak {@link #should_breakTiesById_when_twoEntriesShareAnOrderIndex} exists to prevent.
   */
  @Test
  void should_sortAnEntryWithNoIdLast_when_itTiesWithOneThatHasOne() {
    // given
    List<RoutineExerciseFields> entries = List.of(at(null, (short) 7), at(HIGH, (short) 7));

    // when
    List<RoutineExerciseFields> ordered = resolver.inDenseOrder(entries);

    // then
    assertThat(ordered).extracting(RoutineExerciseFields::id).containsExactly(HIGH, null);
  }

  @Test
  void should_returnAnEmptyList_when_thereAreNoEntries() {
    // when / then
    assertThat(resolver.inDenseOrder(List.of())).isEmpty();
  }

  /**
   * {@code Short.MAX_VALUE} (32767) is a legal {@code orderIndex} in its own right, so it must not
   * double as the null sentinel: an entry genuinely at 32767 has to sort before a null entry, not
   * tie with it.
   */
  @Test
  void should_sortNullAfterAGenuineMaxValue_when_bothAppear() {
    // given — HIGH's id sorts after LOW's, so an id tie-break alone would (wrongly) put the null
    // entry first
    List<RoutineExerciseFields> entries = List.of(at(HIGH, (short) 32767), at(LOW, null));

    // when
    List<RoutineExerciseFields> ordered = resolver.inDenseOrder(entries);

    // then
    assertThat(ordered).extracting(RoutineExerciseFields::id).containsExactly(HIGH, LOW);
  }
}
