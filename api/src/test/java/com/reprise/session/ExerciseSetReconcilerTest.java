package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.reprise.common.util.UuidV7;
import com.reprise.exercise.Exercise;
import com.reprise.session.dto.request.ExerciseSetFields;

/**
 * The four-way reconciliation of one session exercise's sets against what a replacement sent.
 *
 * <p>The repository is mocked, so what is under test is the decision made about each id — which row
 * is touched, which is tombstoned, which is created — and not the SQL. {@code SessionRepositoryIT}
 * already carries the filtered/unfiltered pair's own proof against real rows; the empty-collection
 * behaviour {@link ExerciseSetRepository}'s javadoc documents is proved there too, not here.
 *
 * <p>Assertions on identity ({@code isSameAs}) rather than equality are load-bearing throughout, as
 * in {@code RoutineExerciseReconcilerTest}: {@link com.reprise.common.entity.BaseEntity} defines
 * equality as same class and same id, so a freshly built instance carrying a stored row's id is
 * {@code equals} to it — exactly the mistake these tests exist to catch. Only {@code isSameAs}
 * tells an update from an insert.
 *
 * <p><b>No {@code requireIdentified} test here, and no such method on {@link
 * ExerciseSetReconciler}.</b> {@code RoutineExerciseFields} and {@code SessionExerciseFields} each
 * carry an {@code exerciseId}/{@code customName} pair, which is what BR-01's either/or rule checks.
 * {@link ExerciseSetFields} has no such pair: nothing about a set identifies "which exercise" it
 * belongs to (that is {@code sessionExerciseId}, a method parameter here, never part of the
 * payload), so there is no either/or rule to enforce and nothing this class would refuse a set for
 * on identity grounds.
 *
 * <p><b>No {@code requireDistinctIds} test here either, and no such method on {@link
 * ExerciseSetReconciler} any more.</b> That check used to live here, scoped to one exercise's own
 * set list; it had zero production callers — {@link SessionPayloadRules#requireDistinctIds}
 * subsumed it before this write path shipped, catching a repeated set id across the whole payload
 * in one pass, including a repeat across two different exercises this class could never see. The
 * method and its three tests were removed rather than left as unreachable dead code, the same
 * standard an earlier task applied to {@code WorkoutSessionSummary}.
 */
@ExtendWith(MockitoExtension.class)
class ExerciseSetReconcilerTest {

  private static final UUID SESSION_EXERCISE =
      UUID.fromString("018f2c00-0000-7000-8000-0000000000a1");
  private static final UUID OTHER_SESSION_EXERCISE =
      UUID.fromString("018f2c00-0000-7000-8000-0000000000a2");

  /** Set ids in ascending order, so an assertion on stored order is unambiguous. */
  private static final UUID FIRST = UUID.fromString("018f2c00-0000-7000-8000-0000000000c1");

  private static final UUID SECOND = UUID.fromString("018f2c00-0000-7000-8000-0000000000c2");
  private static final UUID THIRD = UUID.fromString("018f2c00-0000-7000-8000-0000000000c3");

  /** What every row dropped by one call must carry — the same instant, not a fresh clock read. */
  private static final Instant NOW = Instant.parse("2026-08-15T10:15:00Z");

  /** When an already-tombstoned row was tombstoned. Distinct from {@link #NOW} on purpose. */
  private static final Instant EARLIER = Instant.parse("2026-08-01T00:00:00Z");

  /** The instant a whole-exercise (or whole-session) delete hands to {@code tombstoneAll}. */
  private static final Instant DELETED_AT = Instant.parse("2026-08-20T08:00:00Z");

  @Mock private ExerciseSetRepository exerciseSetRepository;

  @Captor private ArgumentCaptor<List<ExerciseSet>> savedCaptor;

  private ExerciseSetReconciler reconciler;

  @BeforeEach
  void setUp() {
    reconciler = new ExerciseSetReconciler(exerciseSetRepository);
  }

  // ------------------------------------------------- present in both: updated in place

  @ParameterizedTest
  @CsvSource({
    "dumbbell, , true",
    "barbell, , false",
    "Dumbbell, , false",
    "no-equipment, , false",
    "by-name, , false",
    "dumbbell, false, false",
    "dumbbell, true, true",
    "barbell, true, true"
  })
  void should_useTheEquipmentDefault_when_perSideIsOmitted(
      String equipment, Boolean perSide, boolean expected) {
    // Given
    Exercise exercise = "by-name".equals(equipment) ? null : new Exercise();
    if (exercise != null && !"no-equipment".equals(equipment)) {
      exercise.setEquipment(equipment);
    }
    ExerciseSetFields fields =
        new ExerciseSetFields(
            FIRST,
            (short) 0,
            SetType.WORKING,
            (short) 8,
            null,
            BigDecimal.TEN,
            perSide,
            null,
            null,
            null,
            null,
            null,
            null,
            true,
            null);

    // When / Then
    assertThat(reconciler.reconcile(SESSION_EXERCISE, List.of(fields), Map.of(), NOW, exercise))
        .singleElement()
        .satisfies(set -> assertThat(set.isPerSide()).isEqualTo(expected));
  }

  @Test
  void should_keepTheStoredFlag_when_anUpdateOmitsPerSideOnADumbbellSet() {
    // given: a stored dumbbell set the user marked as a total
    Exercise dumbbell = new Exercise();
    dumbbell.setEquipment("dumbbell");
    ExerciseSet stored = row(FIRST, (short) 0, null);
    stored.setPerSide(false);
    ExerciseSetFields fields =
        new ExerciseSetFields(
            FIRST,
            (short) 0,
            SetType.WORKING,
            (short) 10,
            null,
            BigDecimal.TEN,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            true,
            null);

    // when: a full replace names the row but leaves perSide out
    List<ExerciseSet> survivors =
        reconciler.reconcile(SESSION_EXERCISE, List.of(fields), storedMap(stored), NOW, dumbbell);

    // then: the equipment default is for new sets only
    assertThat(survivors).singleElement().satisfies(set -> assertThat(set.isPerSide()).isFalse());
  }

  @Test
  void should_updateTheStoredRowInPlace_when_thePayloadCarriesItsId() {
    // given: a live row, and an entry naming its id with every field changed
    ExerciseSet stored = row(FIRST, (short) 0, null);
    Map<UUID, List<ExerciseSet>> storedRows = storedMap(stored);

    // when
    List<ExerciseSet> survivors =
        reconciler.reconcile(
            SESSION_EXERCISE,
            List.of(
                new ExerciseSetFields(
                    FIRST,
                    (short) 3,
                    SetType.FAILURE,
                    (short) 8,
                    "8/leg",
                    new BigDecimal("42.50"),
                    Boolean.TRUE,
                    45,
                    new BigDecimal("1.200"),
                    (short) 60,
                    new BigDecimal("2.0"),
                    null,
                    (short) 90,
                    Boolean.FALSE,
                    "burnout")),
            storedRows,
            NOW,
            null);

    // then: the stored instance itself, carrying the payload's fields. A second instance with the
    // same id would be an insert whose persist() collides with this one's identity in the
    // session — NonUniqueObjectException, not the primary key, and not at a flush.
    assertThat(survivors).singleElement().isSameAs(stored);
    assertThat(stored.getSetIndex()).isEqualTo((short) 3);
    assertThat(stored.getSetType()).isEqualTo(SetType.FAILURE);
    assertThat(stored.getReps()).isEqualTo((short) 8);
    assertThat(stored.getRepsLabel()).isEqualTo("8/leg");
    assertThat(stored.getWeightKg()).isEqualByComparingTo("42.50");
    assertThat(stored.isPerSide()).isTrue();
    assertThat(stored.getDurationSeconds()).isEqualTo(45);
    assertThat(stored.getDistanceKm()).isEqualByComparingTo("1.200");
    assertThat(stored.getRpm()).isEqualTo((short) 60);
    assertThat(stored.getRir()).isEqualByComparingTo("2.0");
    assertThat(stored.getRestSeconds()).isEqualTo((short) 90);
    assertThat(stored.isCompleted()).isFalse();
    assertThat(stored.getNote()).isEqualTo("burnout");
    assertThat(saved()).singleElement().isSameAs(stored);
  }

  // ----------------------------------------------- absent from the payload: tombstoned

  @Test
  void should_tombstoneTheStoredRow_when_thePayloadDropsIt() {
    // given: two live rows, and a payload naming only one of them
    ExerciseSet kept = row(FIRST, (short) 0, null);
    ExerciseSet dropped = row(SECOND, (short) 1, null);
    Map<UUID, List<ExerciseSet>> storedRows = storedMap(kept, dropped);

    // when
    List<ExerciseSet> survivors =
        reconciler.reconcile(
            SESSION_EXERCISE, List.of(entry(FIRST, (short) 0)), storedRows, NOW, null);

    // then: tombstoned at the given instant, never removed — a hard delete would be resurrected by
    // the next sync from a device that still holds the row
    assertThat(dropped.getDeletedAt()).isEqualTo(NOW);
    assertThat(kept.getDeletedAt()).isNull();
    assertThat(survivors).singleElement().isSameAs(kept);
    assertThat(saved()).extracting(ExerciseSet::getId).containsExactlyInAnyOrder(FIRST, SECOND);
    verify(exerciseSetRepository, never()).delete(any());
    verify(exerciseSetRepository, never()).deleteAll(any());
  }

  @Test
  void should_tombstoneEveryChild_when_thePayloadCarriesNoneAtAll() {
    // given: emptying the list is a legitimate replacement, not a no-op
    ExerciseSet one = row(FIRST, (short) 0, null);
    ExerciseSet two = row(SECOND, (short) 1, null);
    Map<UUID, List<ExerciseSet>> storedRows = storedMap(one, two);

    // when
    assertThat(reconciler.reconcile(SESSION_EXERCISE, List.of(), storedRows, NOW, null)).isEmpty();

    // then
    assertThat(one.getDeletedAt()).isEqualTo(NOW);
    assertThat(two.getDeletedAt()).isEqualTo(NOW);
  }

  @Test
  void should_tombstoneEveryDroppedRowAtTheSameInstant_when_thePayloadDropsSeveral() {
    // given: dropping two rows in one call — the property this reconciler exists to guarantee is
    // that both carry the identical Instant reference handed in, not two close-but-different reads
    ExerciseSet kept = row(FIRST, (short) 0, null);
    ExerciseSet droppedA = row(SECOND, (short) 1, null);
    ExerciseSet droppedB = row(THIRD, (short) 2, null);
    Map<UUID, List<ExerciseSet>> storedRows = storedMap(kept, droppedA, droppedB);

    // when
    reconciler.reconcile(SESSION_EXERCISE, List.of(entry(FIRST, (short) 0)), storedRows, NOW, null);

    // then
    assertThat(droppedA.getDeletedAt()).isSameAs(droppedB.getDeletedAt());
    assertThat(droppedA.getDeletedAt()).isEqualTo(NOW);
  }

  @Test
  void should_leaveTheOriginalTimestamp_when_anAlreadyTombstonedRowStaysAbsent() {
    // given: a row tombstoned by an earlier write, which this payload also leaves out. Stamping it
    // again would move a retention clock (BR-08) measured in days from the tombstone.
    ExerciseSet kept = row(FIRST, (short) 0, null);
    ExerciseSet longGone = row(SECOND, (short) 1, EARLIER);
    Map<UUID, List<ExerciseSet>> storedRows = storedMap(kept, longGone);

    // when
    reconciler.reconcile(SESSION_EXERCISE, List.of(entry(FIRST, (short) 0)), storedRows, NOW, null);

    // then: untouched, and not written again either
    assertThat(longGone.getDeletedAt()).isEqualTo(EARLIER);
    assertThat(saved()).extracting(ExerciseSet::getId).containsExactly(FIRST);
  }

  // -------------------------------------------------- absent from the database: inserted

  @Test
  void should_insertANewRow_when_thePayloadNamesAnIdNobodyHasStored() {
    // given: nothing stored under this session exercise at all
    Map<UUID, List<ExerciseSet>> storedRows = Map.of();

    // when
    List<ExerciseSet> survivors =
        reconciler.reconcile(
            SESSION_EXERCISE, List.of(entry(FIRST, (short) 0)), storedRows, NOW, null);

    // then: the client's id survives the boundary and the row is attached to this session exercise
    assertThat(survivors)
        .singleElement()
        .satisfies(
            child -> {
              assertThat(child.getId()).isEqualTo(FIRST);
              assertThat(child.getSessionExerciseId()).isEqualTo(SESSION_EXERCISE);
              assertThat(child.getDeletedAt()).isNull();
            });
    assertThat(saved()).extracting(ExerciseSet::getId).containsExactly(FIRST);
  }

  @Test
  void should_mintAnId_when_theEntryCarriesNone() {
    // given: an entry with no id of its own cannot match anything, so it is always an insert
    Map<UUID, List<ExerciseSet>> storedRows = Map.of();

    // when
    List<ExerciseSet> survivors =
        reconciler.reconcile(
            SESSION_EXERCISE, List.of(entry(null, (short) 0)), storedRows, NOW, null);

    // then
    assertThat(survivors).singleElement().satisfies(child -> assertThat(child.getId()).isNotNull());
  }

  @Test
  void should_defaultSetTypeAndPerSideAndCompleted_when_theEntryOmitsThem() {
    // given: setType mirrors a NOT NULL column whose DEFAULT ('WORKING', on the set_type column
    // itself — chk_sets_type only restricts the four legal values, it does not carry the default)
    // Hibernate's INSERT makes unreachable. perSide and completed map to primitive boolean, so
    // their fallback has nothing to do with NOT NULL: omitting it would silently insert Java's own
    // default instead
    Map<UUID, List<ExerciseSet>> storedRows = Map.of();
    ExerciseSetFields entry =
        new ExerciseSetFields(
            FIRST, (short) 0, null, null, null, null, null, null, null, null, null, null, null,
            null, null);

    // when
    List<ExerciseSet> survivors =
        reconciler.reconcile(SESSION_EXERCISE, List.of(entry), storedRows, NOW, null);

    // then
    ExerciseSet created = survivors.getFirst();
    assertThat(created.getSetType()).isEqualTo(SetType.WORKING);
    assertThat(created.isPerSide()).isFalse();
    assertThat(created.isCompleted()).isTrue();
  }

  // ------------------------------------------------ tombstoned in the database: revived

  @Test
  void should_reviveTheStoredRow_when_thePayloadNamesATombstonedId() {
    // given: a row this client tombstoned earlier, whose id is back in the payload
    ExerciseSet tombstoned = row(FIRST, (short) 4, EARLIER);
    Map<UUID, List<ExerciseSet>> storedRows = storedMap(tombstoned);

    // when
    List<ExerciseSet> survivors =
        reconciler.reconcile(
            SESSION_EXERCISE, List.of(entry(FIRST, (short) 4)), storedRows, NOW, null);

    // then: that row comes back rather than a second one being inserted beside it — two rows under
    // one client id would leave the sync feed unable to say which one the client means
    assertThat(survivors).singleElement().isSameAs(tombstoned);
    assertThat(tombstoned.getDeletedAt()).isNull();
    assertThat(saved()).singleElement().isSameAs(tombstoned);
  }

  // ------------------------------------------------------------------------- ordering

  @Test
  void should_returnTheSurvivorsInTheOrderTheEntriesArrived() {
    // given: a mix of all three surviving kinds — an update, a revival and an insert — handed over
    // in the dense order the resolver produced
    ExerciseSet live = row(THIRD, (short) 9, null);
    ExerciseSet tombstoned = row(FIRST, (short) 0, EARLIER);
    Map<UUID, List<ExerciseSet>> storedRows = storedMap(live, tombstoned);

    // when
    List<ExerciseSet> survivors =
        reconciler.reconcile(
            SESSION_EXERCISE,
            List.of(entry(SECOND, (short) 0), entry(THIRD, (short) 1), entry(FIRST, (short) 2)),
            storedRows,
            NOW,
            null);

    // then
    assertThat(survivors).extracting(ExerciseSet::getId).containsExactly(SECOND, THIRD, FIRST);
  }

  // ------------------------------------------------------- the pre-loaded map's own scoping

  @Test
  void should_ignoreRowsFiledUnderAnotherSessionExercise_when_theMapHoldsSeveral() {
    // given: a caller may load the whole session's sets in one query and pass the same map to
    // several reconcile() calls, one per session exercise — so the map may carry rows filed under
    // other session exercises too
    ExerciseSet ours = row(FIRST, (short) 0, null);
    ExerciseSet theirs = new ExerciseSet();
    theirs.setId(SECOND);
    theirs.setSessionExerciseId(OTHER_SESSION_EXERCISE);
    theirs.setSetIndex((short) 0);
    theirs.setSetType(SetType.WORKING);
    theirs.setCompleted(true);
    Map<UUID, List<ExerciseSet>> storedRows = new HashMap<>();
    storedRows.put(SESSION_EXERCISE, List.of(ours));
    storedRows.put(OTHER_SESSION_EXERCISE, List.of(theirs));

    // when: a payload that drops everything under SESSION_EXERCISE
    reconciler.reconcile(SESSION_EXERCISE, List.of(), storedRows, NOW, null);

    // then: ours is tombstoned; theirs is untouched and never even reaches saveAll
    assertThat(ours.getDeletedAt()).isEqualTo(NOW);
    assertThat(theirs.getDeletedAt()).isNull();
    assertThat(saved()).extracting(ExerciseSet::getId).containsExactly(FIRST);
  }

  // ----------------------------------------------- the whole exercise (or session) goes

  @Test
  void should_tombstoneEveryLiveSet_when_severalSessionExercisesAreDeletedAtOnce() {
    // given: two live sets, each under a different session exercise
    ExerciseSet first = row(FIRST, (short) 0, null);
    ExerciseSet second = row(SECOND, (short) 0, null);
    List<UUID> ids = List.of(SESSION_EXERCISE, OTHER_SESSION_EXERCISE);
    when(exerciseSetRepository.findBySessionExerciseIdInAndDeletedAtIsNullOrderBySetIndexAsc(ids))
        .thenReturn(new ArrayList<>(List.of(first, second)));

    // when
    reconciler.tombstoneAll(ids, DELETED_AT);

    // then: the instant handed in, not a fresh read
    assertThat(first.getDeletedAt()).isEqualTo(DELETED_AT);
    assertThat(second.getDeletedAt()).isEqualTo(DELETED_AT);
    assertThat(saved()).extracting(ExerciseSet::getId).containsExactlyInAnyOrder(FIRST, SECOND);
    verify(exerciseSetRepository, never()).delete(any());
    verify(exerciseSetRepository, never()).deleteAll(any());
  }

  @Test
  void should_useTheLiveOnlyFilteredLookup_when_tombstoningManySessionExercises() {
    // given
    List<UUID> ids = List.of(SESSION_EXERCISE);
    when(exerciseSetRepository.findBySessionExerciseIdInAndDeletedAtIsNullOrderBySetIndexAsc(ids))
        .thenReturn(new ArrayList<>());

    // when
    reconciler.tombstoneAll(ids, DELETED_AT);

    // then: the mechanism, not the outcome — the unfiltered lookup would see a row this class has
    // no business re-stamping
    verify(exerciseSetRepository)
        .findBySessionExerciseIdInAndDeletedAtIsNullOrderBySetIndexAsc(ids);
    verify(exerciseSetRepository, never()).findBySessionExerciseIdIn(any());
  }

  @Test
  void should_skipTheRepositoryEntirely_when_theCollectionIsEmpty() {
    // given: a deferred item from Task 3's review — Spring Data's derived …In(…) binds an empty
    // collection to a single NULL (ParameterMetadataProvider$ParameterMetadata.toCollection),
    // which happens to answer "zero rows" correctly, but a caller should not spend a round trip
    // proving that rather than simply not asking

    // when
    reconciler.tombstoneAll(List.of(), DELETED_AT);

    // then
    verifyNoInteractions(exerciseSetRepository);
  }

  // --------------------------------------------------------- Step 5: no field silently dropped

  /**
   * A guard against a field silently absent from the insert path, rather than an assertion about
   * today's fourteen. {@code apply}/{@code child} hand-maintain their own list of fields to copy
   * from {@link ExerciseSetFields} onto {@link ExerciseSet}, and nothing forces a field added to
   * one side into the other.
   *
   * <p>Both the probe population and the comparison run over {@code
   * ExerciseSet.class.getDeclaredFields()} — the fourteen fields this class declares itself. That
   * excludes six fields {@code getDeclaredFields()} would return if called on {@code
   * SyncableEntity} or {@code BaseEntity} instead: five mapped columns ({@code version}, {@code
   * deletedAt}, {@code id}, {@code createdAt}, {@code updatedAt}), lifecycle-managed rather than
   * hand-copied, plus {@link com.reprise.common.entity.BaseEntity}'s transient {@code isNew} flag —
   * not a column at all, but still a declared field, which is why the count is six and not five.
   * None of the fourteen names checked here is a list written down by hand, though. <b>That is
   * load-bearing, not incidental</b>, exactly as {@code RoutineExerciseReconcilerTest}'s equivalent
   * guard states: a version that sets fields by name and compares only those same names leaves a
   * field neither side knows about {@code null} on both, and the comparison passes on nothing.
   * Reflective population is what makes a field this test does not know about still get a
   * non-default value on the expected side, so an insert path that left it at its default actually
   * disagrees.
   *
   * <p>{@code sessionExerciseId} is the one declared field excluded from the by-name probe map — it
   * has no matching component on {@link ExerciseSetFields} (it arrives as {@link
   * ExerciseSetReconciler#reconcile}'s own parameter, not part of the payload), so it is asserted
   * against that parameter directly instead.
   *
   * <p>Proved, not assumed: this test was reflective from its first draft, so there was no
   * hand-written-name version of it to compare against directly — unlike {@code
   * RoutineExerciseReconcilerTest}'s equivalent guard, whose two-phase history is real. The proof
   * here is a temporary 15th field added to {@code ExerciseSet} with no matching component on
   * {@code ExerciseSetFields}, which turned this test red naming exactly that field; see commit
   * {@code 9aeeb2c}'s message for the observed failure.
   */
  @Test
  void should_copyEveryDeclaredFieldOfTheEntry_when_insertingANewSet() throws Exception {
    // given: one probe value per declared field of ExerciseSet, keyed by name — sessionExerciseId
    // excluded, since it is not part of the payload
    Map<String, Object> probes = new HashMap<>();
    for (Field field : ExerciseSet.class.getDeclaredFields()) {
      if (!field.getName().equals("sessionExerciseId")) {
        probes.put(field.getName(), probeValueFor(field));
      }
    }
    ExerciseSetFields entry = entryFromProbes(probes);

    // when
    List<ExerciseSet> survivors =
        reconciler.reconcile(SESSION_EXERCISE, List.of(entry), Map.of(), NOW, null);

    // then
    ExerciseSet created = survivors.getFirst();
    for (Field field : ExerciseSet.class.getDeclaredFields()) {
      field.setAccessible(true);
      Object expected =
          field.getName().equals("sessionExerciseId")
              ? SESSION_EXERCISE
              : probes.get(field.getName());
      assertThat(field.get(created)).as("field '%s'", field.getName()).isEqualTo(expected);
    }
  }

  /**
   * Builds an {@link ExerciseSetFields} through its canonical constructor, reflectively, reading
   * each record component's value from {@code probes} by name. {@code id} has no entry in {@code
   * probes} (it is not a declared field of {@link ExerciseSet}), so it comes back {@code null} —
   * irrelevant here, since the guard above never inspects the created row's {@code id}.
   */
  private static ExerciseSetFields entryFromProbes(Map<String, Object> probes) throws Exception {
    RecordComponent[] components = ExerciseSetFields.class.getRecordComponents();
    Class<?>[] types = new Class<?>[components.length];
    Object[] args = new Object[components.length];
    for (int i = 0; i < components.length; i++) {
      types[i] = components[i].getType();
      args[i] = probes.get(components[i].getName());
    }
    return ExerciseSetFields.class.getDeclaredConstructor(types).newInstance(args);
  }

  /**
   * One non-null, non-default value per field type {@link ExerciseSet} declares today. Deliberately
   * not exhaustive over every Java type — a field of a type not listed here fails this method
   * loudly, which is the point: silence is exactly what the guard above exists to refuse, including
   * silence in its own fixture.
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
      return 99;
    }
    if (type == String.class) {
      return "probe-" + field.getName();
    }
    if (type == BigDecimal.class) {
      return new BigDecimal("12.34");
    }
    if (type == boolean.class) {
      return true;
    }
    if (type.isEnum()) {
      return type.getEnumConstants()[0];
    }
    throw new IllegalStateException(
        "no probe value known for field '"
            + field.getName()
            + "' of type "
            + type
            + " — teach probeValueFor about it");
  }

  // ------------------------------------------------------------------------- fixtures

  /** What the pre-loaded map carries for {@link #SESSION_EXERCISE}. */
  private Map<UUID, List<ExerciseSet>> storedMap(ExerciseSet... rows) {
    return Map.of(SESSION_EXERCISE, List.of(rows));
  }

  private List<ExerciseSet> saved() {
    verify(exerciseSetRepository).saveAll(savedCaptor.capture());
    return savedCaptor.getValue();
  }

  private static ExerciseSet row(UUID id, short setIndex, Instant deleted) {
    ExerciseSet set = new ExerciseSet();
    set.setId(id);
    set.setSessionExerciseId(SESSION_EXERCISE);
    set.setSetIndex(setIndex);
    set.setSetType(SetType.WORKING);
    set.setCompleted(true);
    set.setDeletedAt(deleted);
    return set;
  }

  private static ExerciseSetFields entry(UUID id, short setIndex) {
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
}
