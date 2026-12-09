package com.reprise.routine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.reprise.common.util.UuidV7;
import com.reprise.exception.FieldViolationException;
import com.reprise.exception.InvalidRequestException;
import com.reprise.routine.dto.request.RoutineExerciseFields;

/**
 * The four-way reconciliation of a routine's exercise list, and the payload rule that has to run
 * before it.
 *
 * <p>The repository is mocked, so what is under test is the decision made about each id — which row
 * is touched, which is tombstoned, which is created — and not the SQL. {@code RoutineReplaceIT}
 * carries the half no mock can prove: that a tombstoned row is still a row.
 *
 * <p>Assertions on identity ({@code isSameAs}) rather than equality are load-bearing throughout.
 * {@link com.reprise.common.entity.BaseEntity} defines equality as same class and same id, so a
 * freshly built instance carrying a stored row's id is {@code equals} to it — which is exactly the
 * mistake these tests exist to catch. Only {@code isSameAs} tells an update from an insert.
 */
@ExtendWith(MockitoExtension.class)
class RoutineExerciseReconcilerTest {

  private static final UUID ROUTINE = UUID.fromString("018f2c00-0000-7000-8000-0000000000d1");
  private static final UUID SQUAT = UUID.fromString("018f2c00-0000-7000-8000-0000000000b1");
  private static final UUID BENCH = UUID.fromString("018f2c00-0000-7000-8000-0000000000b2");

  /** Child ids in ascending order, so an assertion on stored order is unambiguous. */
  private static final UUID FIRST = UUID.fromString("018f2c00-0000-7000-8000-0000000000c1");

  private static final UUID SECOND = UUID.fromString("018f2c00-0000-7000-8000-0000000000c2");
  private static final UUID THIRD = UUID.fromString("018f2c00-0000-7000-8000-0000000000c3");

  /** What the injected clock reports, and therefore the only instant a new tombstone may carry. */
  private static final Instant NOW = Instant.parse("2026-08-14T10:15:00Z");

  /** When an already-tombstoned row was tombstoned. Distinct from {@link #NOW} on purpose. */
  private static final Instant EARLIER = Instant.parse("2026-08-01T00:00:00Z");

  /**
   * The instant a whole-routine delete hands in. Distinct from {@link #NOW} deliberately: the
   * routine and its children have to carry one timestamp, so the service reads the clock once and
   * passes what it read — a reconciler that asked its own clock instead would look right under a
   * fixed one and drift by microseconds under a real one.
   */
  private static final Instant DELETED_AT = Instant.parse("2026-08-20T08:00:00Z");

  @Mock private RoutineExerciseRepository routineExerciseRepository;

  @Captor private ArgumentCaptor<List<RoutineExercise>> savedCaptor;

  private RoutineExerciseReconciler reconciler;

  @BeforeEach
  void setUp() {
    reconciler =
        new RoutineExerciseReconciler(routineExerciseRepository, Clock.fixed(NOW, ZoneOffset.UTC));
  }

  // ------------------------------------------------- present in both: updated in place

  @Test
  void should_updateTheStoredRowInPlace_when_thePayloadCarriesItsId() {
    // given: a live row, and an entry naming its id with every field changed
    RoutineExercise stored = row(FIRST, SQUAT, (short) 0, null);
    storedRows(stored);

    // when
    List<RoutineExercise> survivors =
        reconciler.reconcile(
            ROUTINE,
            List.of(
                new RoutineExerciseFields(
                    FIRST,
                    BENCH,
                    "Incline",
                    (short) 3,
                    RoutineExerciseKind.HOLD,
                    null,
                    null,
                    (short) 5,
                    "6-8",
                    (short) 120,
                    600,
                    null,
                    null,
                    null,
                    "paused")));

    // then: the stored instance itself, carrying the payload's fields. A second instance with the
    // same id would be an insert whose persist() collides with this one's identity in the
    // session — NonUniqueObjectException, not the primary key, and not at a flush.
    assertThat(survivors).singleElement().isSameAs(stored);
    assertThat(stored.getExerciseId()).isEqualTo(BENCH);
    assertThat(stored.getCustomName()).isEqualTo("Incline");
    assertThat(stored.getOrderIndex()).isEqualTo((short) 3);
    assertThat(stored.getKind()).isEqualTo(RoutineExerciseKind.HOLD);
    assertThat(stored.getTargetSets()).isEqualTo((short) 5);
    assertThat(stored.getTargetReps()).isEqualTo("6-8");
    assertThat(stored.getTargetRestSeconds()).isEqualTo((short) 120);
    assertThat(stored.getTargetDurationSeconds()).isEqualTo(600);
    assertThat(stored.getNote()).isEqualTo("paused");
    assertThat(saved()).singleElement().isSameAs(stored);
  }

  // ----------------------------------------------- absent from the payload: tombstoned

  @Test
  void should_tombstoneTheStoredRow_when_thePayloadDropsIt() {
    // given: two live rows, and a payload naming only one of them
    RoutineExercise kept = row(FIRST, SQUAT, (short) 0, null);
    RoutineExercise dropped = row(SECOND, BENCH, (short) 1, null);
    storedRows(kept, dropped);

    // when
    List<RoutineExercise> survivors = reconciler.reconcile(ROUTINE, List.of(entry(FIRST, SQUAT)));

    // then: tombstoned at the injected clock's instant, never removed — BR-08 needs a row the sync
    // feed can propagate, and a hard delete would be resurrected by the next sync from a device
    // that still holds it
    assertThat(dropped.getDeletedAt()).isEqualTo(NOW);
    assertThat(kept.getDeletedAt()).isNull();
    assertThat(survivors).singleElement().isSameAs(kept);
    assertThat(saved()).extracting(RoutineExercise::getId).containsExactlyInAnyOrder(FIRST, SECOND);
    verify(routineExerciseRepository, never()).delete(any());
    verify(routineExerciseRepository, never()).deleteAll(any());
  }

  @Test
  void should_clearTargetDuration_when_aReplacementOmitsIt() {
    // given: PUT replaces every entry field, including a previous duration prescription
    RoutineExercise stored = row(FIRST, SQUAT, (short) 0, null);
    stored.setTargetDurationSeconds(600);
    storedRows(stored);

    // when
    reconciler.reconcile(ROUTINE, List.of(entry(FIRST, SQUAT)));

    // then: an omitted nullable value clears the existing prescription
    assertThat(stored.getTargetDurationSeconds()).isNull();
  }

  @Test
  void should_tombstoneEveryChild_when_thePayloadCarriesNoneAtAll() {
    // given: emptying the list is a legitimate replacement, not a no-op
    RoutineExercise one = row(FIRST, SQUAT, (short) 0, null);
    RoutineExercise two = row(SECOND, BENCH, (short) 1, null);
    storedRows(one, two);

    // when
    assertThat(reconciler.reconcile(ROUTINE, List.of())).isEmpty();

    // then
    assertThat(one.getDeletedAt()).isEqualTo(NOW);
    assertThat(two.getDeletedAt()).isEqualTo(NOW);
  }

  @Test
  void should_leaveTheOriginalTimestamp_when_anAlreadyTombstonedRowStaysAbsent() {
    // given: a row tombstoned by an earlier write, which this payload also leaves out. Stamping it
    // again would move a retention clock BR-08 measures in days from the tombstone.
    RoutineExercise kept = row(FIRST, SQUAT, (short) 0, null);
    RoutineExercise longGone = row(SECOND, BENCH, (short) 1, EARLIER);
    storedRows(kept, longGone);

    // when
    reconciler.reconcile(ROUTINE, List.of(entry(FIRST, SQUAT)));

    // then: untouched, and not written again either
    assertThat(longGone.getDeletedAt()).isEqualTo(EARLIER);
    assertThat(saved()).extracting(RoutineExercise::getId).containsExactly(FIRST);
  }

  // -------------------------------------------------- absent from the database: inserted

  @Test
  void should_insertANewRow_when_thePayloadNamesAnIdNobodyHasStored() {
    // given: nothing stored under this routine at all
    storedRows();

    // when
    List<RoutineExercise> survivors = reconciler.reconcile(ROUTINE, List.of(entry(FIRST, SQUAT)));

    // then: the client's id survives the boundary and the row is attached to this routine
    assertThat(survivors)
        .singleElement()
        .satisfies(
            child -> {
              assertThat(child.getId()).isEqualTo(FIRST);
              assertThat(child.getRoutineId()).isEqualTo(ROUTINE);
              assertThat(child.getExerciseId()).isEqualTo(SQUAT);
              assertThat(child.getDeletedAt()).isNull();
            });
    assertThat(saved()).extracting(RoutineExercise::getId).containsExactly(FIRST);
  }

  @Test
  void should_mintAnId_when_theEntryCarriesNone() {
    // given: an entry with no id of its own cannot match anything, so it is always an insert. The
    // row needs an id either way, and the server mints one exactly as create does.
    storedRows();

    // when
    List<RoutineExercise> survivors = reconciler.reconcile(ROUTINE, List.of(entry(null, SQUAT)));

    // then
    assertThat(survivors)
        .singleElement()
        .satisfies(
            child -> {
              assertThat(child.getId()).isNotNull();
              assertThat(child.getExerciseId()).isEqualTo(SQUAT);
            });
  }

  // ------------------------------------------------ tombstoned in the database: revived

  @Test
  void should_reviveTheStoredRow_when_thePayloadNamesATombstonedId() {
    // given: a row this client tombstoned earlier, whose id is back in the payload
    RoutineExercise tombstoned = row(FIRST, SQUAT, (short) 4, EARLIER);
    storedRows(tombstoned);

    // when
    List<RoutineExercise> survivors = reconciler.reconcile(ROUTINE, List.of(entry(FIRST, BENCH)));

    // then: that row comes back rather than a second one being inserted beside it. Two rows under
    // one client id would leave the sync feed unable to say which one the client means — and the
    // primary key would refuse the insert anyway.
    assertThat(survivors).singleElement().isSameAs(tombstoned);
    assertThat(tombstoned.getDeletedAt()).isNull();
    assertThat(tombstoned.getExerciseId()).isEqualTo(BENCH);
    assertThat(saved()).singleElement().isSameAs(tombstoned);
  }

  // ------------------------------------------------------------------------- ordering

  @Test
  void should_returnTheSurvivorsInTheOrderTheEntriesArrived() {
    // given: a mix of all three surviving kinds — an update, a revival and an insert — handed over
    // in the dense order the resolver produced. The response is built from this list, so its order
    // is the order the client is told to trust.
    RoutineExercise live = row(THIRD, SQUAT, (short) 9, null);
    RoutineExercise tombstoned = row(FIRST, BENCH, (short) 0, EARLIER);
    storedRows(live, tombstoned);

    // when
    List<RoutineExercise> survivors =
        reconciler.reconcile(
            ROUTINE, List.of(entry(SECOND, SQUAT), entry(THIRD, SQUAT), entry(FIRST, BENCH)));

    // then
    assertThat(survivors).extracting(RoutineExercise::getId).containsExactly(SECOND, THIRD, FIRST);
  }

  // -------------------------------------------------------------- duplicate ids in one payload

  @Test
  void should_refuseThePayload_when_twoEntriesShareAnId() {
    // given: without this check the second entry does not overwrite the first — it takes the
    // insert path instead, producing a second, freshly built instance under the same id. Its
    // persist() collides with the identity map entry the first (already matched) instance holds:
    // NonUniqueObjectException, thrown inside persist() before any SQL runs
    List<RoutineExerciseFields> entries =
        List.of(entry(FIRST, SQUAT), entry(SECOND, BENCH), entry(FIRST, BENCH));

    // when
    Throwable thrown = catchThrowable(() -> RoutineExerciseReconciler.requireDistinctIds(entries));

    // then: a 400 naming the repeat, not the first occurrence — the first is a legitimate entry
    assertThat(thrown).isInstanceOf(InvalidRequestException.class);
    assertThat(fieldsOf(thrown)).containsExactly("exercises[2].id");
  }

  @Test
  void should_reportEveryRepeat_when_severalIdsCollide() {
    // given: the API convention is one document carrying an errors array, so a client sending five
    // entries with two collisions learns both from one refusal
    List<RoutineExerciseFields> entries =
        List.of(
            entry(FIRST, SQUAT),
            entry(SECOND, BENCH),
            entry(FIRST, BENCH),
            entry(THIRD, SQUAT),
            entry(SECOND, SQUAT));

    // when
    Throwable thrown = catchThrowable(() -> RoutineExerciseReconciler.requireDistinctIds(entries));

    // then
    assertThat(fieldsOf(thrown)).containsExactly("exercises[2].id", "exercises[4].id");
  }

  @Test
  void should_acceptThePayload_when_severalEntriesCarryNoIdAtAll() {
    // given: two entries with no id are two new rows, not one id sent twice. Each is minted its
    // own, so they cannot collide and refusing them would refuse a legitimate payload.
    List<RoutineExerciseFields> entries = List.of(entry(null, SQUAT), entry(null, BENCH));

    // when / then
    assertThat(catchThrowable(() -> RoutineExerciseReconciler.requireDistinctIds(entries)))
        .isNull();
  }

  // ----------------------------------------------- the whole routine goes: every child with it

  @Test
  void should_tombstoneEveryLiveChildAtTheInstantItIsGiven_when_theRoutineIsDeleted() {
    // given: two live children of a routine that is being deleted
    RoutineExercise first = row(FIRST, SQUAT, (short) 0, null);
    RoutineExercise second = row(SECOND, BENCH, (short) 1, null);
    liveRows(first, second);

    // when
    reconciler.tombstoneAll(ROUTINE, DELETED_AT);

    // then: the instant handed in, not the one this class's own clock would have produced
    assertThat(first.getDeletedAt()).isEqualTo(DELETED_AT);
    assertThat(second.getDeletedAt()).isEqualTo(DELETED_AT);
    assertThat(saved()).extracting(RoutineExercise::getId).containsExactlyInAnyOrder(FIRST, SECOND);
    verify(routineExerciseRepository, never()).delete(any());
    verify(routineExerciseRepository, never()).deleteAll(any());
  }

  @Test
  void should_useTheLiveOnlyLookup_when_tombstoningAWholeRoutine() {
    // given: one live row, and the assertion is which lookup was asked — the mechanism, not the
    // outcome. What it protects is that a row tombstoned by an earlier replacement keeps its
    // original timestamp, since BR-08 measures retention in days from the tombstone and
    // re-stamping on the parent's delete would restart that clock. The outcome itself needs a
    // stored tombstone and a real query, so it is asserted in
    // RoutineDeleteIT.should_keepTheOriginalTombstone_when_aChildWasAlreadyDeleted.
    liveRows(row(FIRST, SQUAT, (short) 0, null));

    // when
    reconciler.tombstoneAll(ROUTINE, DELETED_AT);

    // then
    verify(routineExerciseRepository)
        .findByRoutineIdAndDeletedAtIsNullOrderByOrderIndexAsc(ROUTINE);
    verify(routineExerciseRepository, never()).findByRoutineId(any());
    assertThat(saved()).extracting(RoutineExercise::getId).containsExactly(FIRST);
  }

  // --------------------------------------------------------------------- copying a child

  /**
   * A guard against a field silently dropped from a copy, rather than an assertion about today's
   * eight. {@code copyChild} hand-maintains its own list of fields to carry over — unlike {@link
   * #apply}, which the insert and update paths share so a field forgotten on one shows up as a
   * defect on the other, nothing forces a field added later to {@link RoutineExercise} into {@code
   * copyChild} too.
   *
   * <p>Both the source's population and the comparison run over {@link
   * RoutineExercise#getDeclaredFields()}, not a list of today's eight field names written down by
   * hand. <b>That is load-bearing, not incidental</b> — an earlier version of this test set each
   * field by name (({@code source.setCustomName(...)}} and so on) and then compared only those same
   * names; a field {@code copyChild} forgot and this test had never heard of stayed {@code null} on
   * <em>both sides</em> and the comparison passed on nothing. Reflective population is what makes a
   * field this test does not know about still get a non-null value on the source, so a copy that
   * left it at its default actually disagrees.
   *
   * <p>{@code routineId} is the one declared field excluded from the comparison — it must differ
   * from the source, since the copy is attached to a new parent.
   *
   * <p>Proved, not assumed: a temporary field added to {@code RoutineExercise} with no matching
   * line in {@code copyChild} turned this test red — see the commit that added this test for what
   * was observed, both from the first, silently-passing version and from this one.
   */
  @Test
  void should_copyEveryDeclaredFieldExceptRoutineId_when_copyingAChild() throws Exception {
    // given: every declared field, whatever RoutineExercise declares today, set to a non-null
    // probe value distinct from that field's zero value
    RoutineExercise source = new RoutineExercise();
    for (Field field : RoutineExercise.class.getDeclaredFields()) {
      field.setAccessible(true);
      field.set(source, probeValueFor(field));
    }

    // when
    RoutineExercise copy =
        RoutineExerciseReconciler.copyChildren(SECOND, List.of(source)).getFirst();

    // then
    for (Field field : RoutineExercise.class.getDeclaredFields()) {
      if (field.getName().equals("routineId")) {
        continue;
      }
      field.setAccessible(true);
      assertThat(field.get(copy)).as("field '%s'", field.getName()).isEqualTo(field.get(source));
    }
  }

  /**
   * One non-null value per field type this entity declares today. Deliberately not exhaustive over
   * every Java type — a field of a type not listed here fails this method loudly (an {@code
   * IllegalStateException} naming the field and type), which is the point: silence is exactly what
   * the guard above exists to refuse, including silence in its own fixture.
   */
  private static Object probeValueFor(Field field) {
    Class<?> type = field.getType();
    if (type == UUID.class) {
      return UuidV7.generate();
    }
    if (type == Short.class) {
      return (short) 42;
    }
    if (type == Integer.class) {
      return 420;
    }
    if (type == String.class) {
      return "probe-" + field.getName();
    }
    if (type.isEnum()) {
      return type.getEnumConstants()[0];
    }
    if (type == boolean.class) {
      return true;
    }
    if (type == BigDecimal.class) {
      return new BigDecimal("42.50");
    }
    if (type == List.class && field.getName().equals("targetSetReps")) {
      return List.of("12", "8");
    }
    if (type == List.class && field.getName().equals("targetSetWeightsKg")) {
      return Arrays.asList(new BigDecimal("42.50"), null);
    }
    throw new IllegalStateException(
        "no probe value known for field '"
            + field.getName()
            + "' of type "
            + type
            + " — teach probeValueFor about it");
  }

  // ------------------------------------------------------------------------- fixtures

  /**
   * What the unfiltered lookup returns. Mutable, because the reconciliation indexes and drains it.
   */
  private void storedRows(RoutineExercise... rows) {
    when(routineExerciseRepository.findByRoutineId(ROUTINE))
        .thenReturn(new ArrayList<>(List.of(rows)));
  }

  /** What the live-only lookup returns. Mutable, for the same reason the unfiltered one is. */
  private void liveRows(RoutineExercise... rows) {
    when(routineExerciseRepository.findByRoutineIdAndDeletedAtIsNullOrderByOrderIndexAsc(ROUTINE))
        .thenReturn(new ArrayList<>(List.of(rows)));
  }

  private List<RoutineExercise> saved() {
    verify(routineExerciseRepository).saveAll(savedCaptor.capture());
    return savedCaptor.getValue();
  }

  private static RoutineExercise row(UUID id, UUID exerciseId, short orderIndex, Instant deleted) {
    RoutineExercise child = new RoutineExercise();
    child.setId(id);
    child.setRoutineId(ROUTINE);
    child.setExerciseId(exerciseId);
    child.setOrderIndex(orderIndex);
    child.setKind(RoutineExerciseKind.STRENGTH);
    child.setDeletedAt(deleted);
    return child;
  }

  /**
   * The routine side of the adjacency rule. A key survives only while a neighbour shares it, so an
   * entry left alone by a reorder or an unpairing is stored with none — otherwise a later reorder
   * could move an unrelated exercise beside it and recreate a pairing nobody asked for.
   *
   * <p>Mirrored from {@code com.reprise.session}'s rule rather than shared with it: the two
   * aggregates have no supertype, and a generic helper over both would be the first thing to couple
   * them.
   */
  @Test
  void should_clearTheSupersetKey_when_noAdjacentEntrySharesIt() {
    // given: a pair sharing one key, and a third entry between them holding it alone
    UUID group = UUID.fromString("018f2c00-0000-7000-8000-0000000000f1");
    storedRows();

    // when: the pair is separated by an unpaired entry
    List<RoutineExercise> survivors =
        reconciler.reconcile(
            ROUTINE,
            List.of(
                paired(FIRST, (short) 0, group),
                paired(SECOND, (short) 1, null),
                paired(THIRD, (short) 2, group)));

    // then: neither outer entry keeps a key it shares with nobody adjacent
    assertThat(survivors)
        .extracting(RoutineExercise::getSupersetGroup)
        .containsExactly(null, null, null);
  }

  /**
   * The create path's own version of the test above. {@link RoutineExerciseReconciler#children} is
   * what {@code RoutineService.create} calls, never {@link RoutineExerciseReconciler#reconcile} — a
   * routine created with a dangling key must not store it, exactly like one replaced with the same
   * key.
   */
  @Test
  void should_clearTheSupersetKey_when_noAdjacentEntrySharesIt_onCreate() {
    // given: a pair sharing one key, and a third entry between them holding it alone
    UUID group = UUID.fromString("018f2c00-0000-7000-8000-0000000000f3");

    // when: a routine is created (not replaced) from these entries
    List<RoutineExercise> children =
        RoutineExerciseReconciler.children(
            ROUTINE,
            List.of(
                paired(FIRST, (short) 0, group),
                paired(SECOND, (short) 1, null),
                paired(THIRD, (short) 2, group)));

    // then: neither outer entry keeps a key it shares with nobody adjacent
    assertThat(children)
        .extracting(RoutineExercise::getSupersetGroup)
        .containsExactly(null, null, null);
  }

  @Test
  void should_keepTheSupersetKey_when_anAdjacentEntrySharesIt() {
    // given / when: two adjacent entries carrying the same key — a genuine superset
    UUID group = UUID.fromString("018f2c00-0000-7000-8000-0000000000f2");
    storedRows();
    List<RoutineExercise> survivors =
        reconciler.reconcile(
            ROUTINE, List.of(paired(FIRST, (short) 0, group), paired(SECOND, (short) 1, group)));

    // then: the pairing is stored, not cleared — the rule refuses the wrong keys, not every key
    assertThat(survivors)
        .extracting(RoutineExercise::getSupersetGroup)
        .containsExactly(group, group);
  }

  /** One entry, with its place in the list and its pairing stated. */
  private static RoutineExerciseFields paired(UUID id, short orderIndex, UUID group) {
    return new RoutineExerciseFields(
        id,
        SQUAT,
        null,
        orderIndex,
        RoutineExerciseKind.STRENGTH,
        group,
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

  private static RoutineExerciseFields entry(UUID id, UUID exerciseId) {
    return new RoutineExerciseFields(
        id,
        exerciseId,
        null,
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

  /** The {@code errors} array the advice serialises, read back as its field names. */
  private static List<String> fieldsOf(Throwable thrown) {
    assertThat(thrown).isInstanceOf(FieldViolationException.class);
    return ((FieldViolationException) thrown)
        .errors().stream().map(violation -> violation.get("field")).toList();
  }
}
