package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.reprise.session.dto.request.ExerciseSetFields;
import com.reprise.session.dto.request.SessionExerciseFields;

/**
 * The four-way reconciliation of a session's exercise list, and the driving of {@link
 * ExerciseSetReconciler} — mocked here, not real — through the same write. The payload's own shape
 * rules, checked before any of this runs, are {@code SessionPayloadRulesTest}'s.
 *
 * <p>Both repositories are mocked, so what is under test is the decision made about each id and
 * each call this class makes to the leaf reconciler, not the SQL. {@code SessionRepositoryIT}
 * carries the half no mock can prove.
 *
 * <p>Assertions on identity ({@code isSameAs}) rather than equality are load-bearing throughout, as
 * in {@code RoutineExerciseReconcilerTest} and {@code ExerciseSetReconcilerTest}: {@link
 * com.reprise.common.entity.BaseEntity} defines equality as same class and same id, so a freshly
 * built instance carrying a stored row's id is {@code equals} to it — exactly the mistake these
 * tests exist to catch. Only {@code isSameAs} tells an update from an insert.
 */
@ExtendWith(MockitoExtension.class)
class SessionExerciseReconcilerTest {

  private static final UUID SESSION = UUID.fromString("018f2c00-0000-7000-8000-0000000000d1");

  /** Session exercise ids in ascending order, so an assertion on stored order is unambiguous. */
  private static final UUID EX_FIRST = UUID.fromString("018f2c00-0000-7000-8000-0000000000c1");

  private static final UUID EX_SECOND = UUID.fromString("018f2c00-0000-7000-8000-0000000000c2");
  private static final UUID EX_THIRD = UUID.fromString("018f2c00-0000-7000-8000-0000000000c3");

  /**
   * Set ids, a distinct range from the exercise ids above so a mix-up is not accidentally hidden.
   */
  private static final UUID SET_FIRST = UUID.fromString("018f2c00-0000-7000-8000-0000000000e1");

  private static final UUID SET_SECOND = UUID.fromString("018f2c00-0000-7000-8000-0000000000e2");

  /** What every row one call drops must carry — the same instant, not a fresh clock read. */
  private static final Instant NOW = Instant.parse("2026-08-15T10:15:00Z");

  /** When an already-tombstoned row was tombstoned. Distinct from {@link #NOW} on purpose. */
  private static final Instant EARLIER = Instant.parse("2026-08-01T00:00:00Z");

  /** The instant a whole-session delete hands to {@code tombstoneAll}. */
  private static final Instant DELETED_AT = Instant.parse("2026-08-20T08:00:00Z");

  @Mock private SessionExerciseRepository sessionExerciseRepository;
  @Mock private ExerciseSetRepository exerciseSetRepository;
  @Mock private ExerciseSetReconciler exerciseSetReconciler;

  @Captor private ArgumentCaptor<List<SessionExercise>> savedCaptor;
  @Captor private ArgumentCaptor<List<UUID>> idListCaptor;
  @Captor private ArgumentCaptor<Map<UUID, List<ExerciseSet>>> storedSetsCaptor;

  private SessionExerciseReconciler reconciler;

  @BeforeEach
  void setUp() {
    reconciler =
        new SessionExerciseReconciler(
            sessionExerciseRepository, exerciseSetRepository, exerciseSetReconciler);
  }

  // ------------------------------------------------- present in both: updated in place

  @Test
  void should_updateTheStoredRowInPlace_when_thePayloadCarriesItsId() {
    // given: a live row, and an entry naming its id with every field changed
    SessionExercise stored = row(EX_FIRST, (short) 0, null, null);
    storedRows(stored);

    // when
    List<SessionExercise> survivors =
        reconciler.reconcile(
            SESSION,
            List.of(
                new SessionExerciseFields(
                    EX_FIRST,
                    null,
                    "Incline press",
                    (short) 3,
                    SessionExerciseKind.HOLD,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    "paused",
                    List.of())),
            NOW,
            Map.of());

    // then: the stored instance itself, carrying the payload's fields
    assertThat(survivors).singleElement().isSameAs(stored);
    assertThat(stored.getExerciseId()).isNull();
    assertThat(stored.getCustomName()).isEqualTo("Incline press");
    assertThat(stored.getOrderIndex()).isEqualTo((short) 3);
    assertThat(stored.getKind()).isEqualTo(SessionExerciseKind.HOLD);
    assertThat(stored.getNote()).isEqualTo("paused");
    assertThat(saved()).singleElement().isSameAs(stored);
  }

  @Test
  void should_clearTargetSetReps_when_replaceOmitsIt() {
    SessionExercise stored = row(EX_FIRST, (short) 0, null, null);
    stored.setTargetSetReps(List.of("12", "10", "8"));
    storedRows(stored);

    reconciler.reconcile(SESSION, List.of(entry(EX_FIRST, (short) 0)), NOW, Map.of());

    assertThat(stored.getTargetSetReps()).isNull();
  }

  // ----------------------------------------------- absent from the payload: tombstoned

  @Test
  void should_tombstoneTheStoredRowAndItsOwnSets_when_thePayloadDropsIt() {
    // given: two live rows, and a payload naming only one of them
    SessionExercise kept = row(EX_FIRST, (short) 0, null, null);
    SessionExercise dropped = row(EX_SECOND, (short) 1, null, null);
    storedRows(kept, dropped);

    // when
    List<SessionExercise> survivors =
        reconciler.reconcile(SESSION, List.of(entry(EX_FIRST, (short) 0)), NOW, Map.of());

    // then: the exercise is tombstoned at the given instant, never removed
    assertThat(dropped.getDeletedAt()).isEqualTo(NOW);
    assertThat(kept.getDeletedAt()).isNull();
    assertThat(survivors).singleElement().isSameAs(kept);
    assertThat(saved())
        .extracting(SessionExercise::getId)
        .containsExactlyInAnyOrder(EX_FIRST, EX_SECOND);
    verify(sessionExerciseRepository, never()).delete(any());
    verify(sessionExerciseRepository, never()).deleteAll(any());

    // and: the dropped exercise's own live sets are tombstoned with it, at the same instant, in
    // one call rather than one per dropped exercise
    verify(exerciseSetReconciler).tombstoneAll(idListCaptor.capture(), eq(NOW));
    assertThat(idListCaptor.getValue()).containsExactly(EX_SECOND);
  }

  @Test
  void should_tombstoneEveryChild_when_thePayloadCarriesNoneAtAll() {
    // given: emptying the list is a legitimate replacement, not a no-op
    SessionExercise one = row(EX_FIRST, (short) 0, null, null);
    SessionExercise two = row(EX_SECOND, (short) 1, null, null);
    storedRows(one, two);

    // when
    assertThat(reconciler.reconcile(SESSION, List.of(), NOW, Map.of())).isEmpty();

    // then
    assertThat(one.getDeletedAt()).isEqualTo(NOW);
    assertThat(two.getDeletedAt()).isEqualTo(NOW);
    verify(exerciseSetReconciler).tombstoneAll(idListCaptor.capture(), eq(NOW));
    assertThat(idListCaptor.getValue()).containsExactlyInAnyOrder(EX_FIRST, EX_SECOND);
  }

  @Test
  void should_leaveTheOriginalTimestamp_when_anAlreadyTombstonedRowStaysAbsent() {
    // given: a row tombstoned by an earlier write, which this payload also leaves out
    SessionExercise kept = row(EX_FIRST, (short) 0, null, null);
    SessionExercise longGone = row(EX_SECOND, (short) 1, null, EARLIER);
    storedRows(kept, longGone);

    // when
    reconciler.reconcile(SESSION, List.of(entry(EX_FIRST, (short) 0)), NOW, Map.of());

    // then: untouched, and not written again either
    assertThat(longGone.getDeletedAt()).isEqualTo(EARLIER);
    assertThat(saved()).extracting(SessionExercise::getId).containsExactly(EX_FIRST);
  }

  // -------------------------------------------------- absent from the database: inserted

  @Test
  void should_insertANewRow_when_thePayloadNamesAnIdNobodyHasStored() {
    // given: nothing stored under this session at all
    storedRows();

    // when
    List<SessionExercise> survivors =
        reconciler.reconcile(SESSION, List.of(entry(EX_FIRST, (short) 0)), NOW, Map.of());

    // then: the client's id survives the boundary and the row is attached to this session
    assertThat(survivors)
        .singleElement()
        .satisfies(
            child -> {
              assertThat(child.getId()).isEqualTo(EX_FIRST);
              assertThat(child.getSessionId()).isEqualTo(SESSION);
              assertThat(child.getDeletedAt()).isNull();
            });
    assertThat(saved()).extracting(SessionExercise::getId).containsExactly(EX_FIRST);

    // and: nothing was stored, so the sets query is skipped entirely rather than spending a round
    // trip on a collection known to be empty
    verify(exerciseSetRepository, never()).findBySessionExerciseIdIn(any());
  }

  @Test
  void should_mintAnId_when_theEntryCarriesNone() {
    // given
    storedRows();

    // when
    List<SessionExercise> survivors =
        reconciler.reconcile(SESSION, List.of(entry(null, (short) 0)), NOW, Map.of());

    // then
    assertThat(survivors).singleElement().satisfies(child -> assertThat(child.getId()).isNotNull());
  }

  @Test
  void should_defaultKindToStrength_when_theEntryOmitsIt() {
    // given: session_exercises.kind is NOT NULL with no column default (unlike
    // routine_exercises.kind), so this fallback is the only source of the value, not a stand-in
    // for one Hibernate would otherwise reach
    storedRows();
    SessionExerciseFields entry =
        new SessionExerciseFields(
            EX_FIRST, null, "Custom", (short) 0, null, null, null, null, null, null, null, null,
            null, null, List.of());

    // when
    List<SessionExercise> survivors = reconciler.reconcile(SESSION, List.of(entry), NOW, Map.of());

    // then
    assertThat(survivors.getFirst().getKind()).isEqualTo(SessionExerciseKind.STRENGTH);
  }

  // ------------------------------------------------ tombstoned in the database: revived

  @Test
  void should_reviveTheStoredRow_when_thePayloadNamesATombstonedId() {
    // given: a row this client tombstoned earlier, whose id is back in the payload
    SessionExercise tombstoned = row(EX_FIRST, (short) 4, null, EARLIER);
    storedRows(tombstoned);

    // when
    List<SessionExercise> survivors =
        reconciler.reconcile(SESSION, List.of(entry(EX_FIRST, (short) 4)), NOW, Map.of());

    // then: that row comes back rather than a second one being inserted beside it
    assertThat(survivors).singleElement().isSameAs(tombstoned);
    assertThat(tombstoned.getDeletedAt()).isNull();
    assertThat(saved()).singleElement().isSameAs(tombstoned);

    // and: something was stored, so the sets query does run — revival needs it to find a
    // tombstoned set this same replacement might also be reviving
    verify(exerciseSetRepository).findBySessionExerciseIdIn(any());
  }

  // ------------------------------------------------------------------------- ordering

  @Test
  void should_returnTheSurvivorsInTheOrderTheEntriesArrived() {
    // given: a mix of all three surviving kinds — an update, a revival and an insert
    SessionExercise live = row(EX_THIRD, (short) 9, null, null);
    SessionExercise tombstoned = row(EX_FIRST, (short) 0, null, EARLIER);
    storedRows(live, tombstoned);

    // when
    List<SessionExercise> survivors =
        reconciler.reconcile(
            SESSION,
            List.of(
                entry(EX_SECOND, (short) 0),
                entry(EX_THIRD, (short) 1),
                entry(EX_FIRST, (short) 2)),
            NOW,
            Map.of());

    // then
    assertThat(survivors)
        .extracting(SessionExercise::getId)
        .containsExactly(EX_SECOND, EX_THIRD, EX_FIRST);
  }

  // --------------------------------------------------------- driving the leaf reconciler

  @Test
  void should_reconcileEverySurvivingExercisesOwnSets_when_reconcilingTheSession() {
    // given: two entries, each carrying its own set list
    storedRows();
    List<ExerciseSetFields> firstSets = List.of(setEntry(SET_FIRST, (short) 0));
    List<ExerciseSetFields> secondSets = List.of(setEntry(SET_SECOND, (short) 0));

    // when
    List<SessionExercise> survivors =
        reconciler.reconcile(
            SESSION,
            List.of(
                entryWithSets(EX_FIRST, (short) 0, firstSets),
                entryWithSets(EX_SECOND, (short) 1, secondSets)),
            NOW,
            Map.of());

    // then: each survivor's own set list reached the leaf under that survivor's own id
    UUID firstId = survivors.get(0).getId();
    UUID secondId = survivors.get(1).getId();
    verify(exerciseSetReconciler).reconcile(eq(firstId), eq(firstSets), any(), eq(NOW), isNull());
    verify(exerciseSetReconciler).reconcile(eq(secondId), eq(secondSets), any(), eq(NOW), isNull());
  }

  @Test
  void should_passTheSamePreLoadedSetsMapToEveryLeafCall_when_reconcilingSeveralExercises() {
    // given: two stored exercises, both matched, so the guard does not skip the sets query
    storedRows(row(EX_FIRST, (short) 0, null, null), row(EX_SECOND, (short) 1, null, null));
    when(exerciseSetRepository.findBySessionExerciseIdIn(any())).thenReturn(List.of());

    // when
    reconciler.reconcile(
        SESSION, List.of(entry(EX_FIRST, (short) 0), entry(EX_SECOND, (short) 1)), NOW, Map.of());

    // then: the exact same map instance is handed to every leaf call — built once, not once per
    // exercise
    verify(exerciseSetReconciler, times(2))
        .reconcile(any(), any(), storedSetsCaptor.capture(), eq(NOW), isNull());
    List<Map<UUID, List<ExerciseSet>>> maps = storedSetsCaptor.getAllValues();
    assertThat(maps.get(0)).isSameAs(maps.get(1));
  }

  @Test
  void should_groupTheStoredSetsByTheirOwnSessionExercise_when_loadingThemForTheWholeSession() {
    // given: two stored exercises, and the repository answers with sets filed under each
    storedRows(row(EX_FIRST, (short) 0, null, null), row(EX_SECOND, (short) 1, null, null));
    ExerciseSet setUnderFirst = new ExerciseSet();
    setUnderFirst.setId(SET_FIRST);
    setUnderFirst.setSessionExerciseId(EX_FIRST);
    ExerciseSet setUnderSecond = new ExerciseSet();
    setUnderSecond.setId(SET_SECOND);
    setUnderSecond.setSessionExerciseId(EX_SECOND);
    when(exerciseSetRepository.findBySessionExerciseIdIn(any()))
        .thenReturn(List.of(setUnderFirst, setUnderSecond));

    // when
    reconciler.reconcile(
        SESSION, List.of(entry(EX_FIRST, (short) 0), entry(EX_SECOND, (short) 1)), NOW, Map.of());

    // then: the shared map slices each set under its own sessionExerciseId, not the whole answer
    // handed to every call undivided
    verify(exerciseSetReconciler, times(2))
        .reconcile(any(), any(), storedSetsCaptor.capture(), eq(NOW), isNull());
    Map<UUID, List<ExerciseSet>> map = storedSetsCaptor.getValue();
    assertThat(map.get(EX_FIRST)).containsExactly(setUnderFirst);
    assertThat(map.get(EX_SECOND)).containsExactly(setUnderSecond);
  }

  @Test
  void should_treatOmittedSetsAsEmpty_when_theEntryCarriesNoSetsListAtAll() {
    // given: a payload that leaves the sets field out entirely, not an empty list
    storedRows();
    SessionExerciseFields entry =
        new SessionExerciseFields(
            EX_FIRST,
            null,
            "Custom",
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
    reconciler.reconcile(SESSION, List.of(entry), NOW, Map.of());

    // then: the leaf is driven with an empty list, not null
    verify(exerciseSetReconciler).reconcile(eq(EX_FIRST), eq(List.of()), any(), eq(NOW), isNull());
  }

  // ------------------------------------------------------- the single-query claim

  @Test
  void should_loadAllStoredSetsInOneRepositoryCall_when_reconcilingSeveralSessionExercises() {
    // given: several stored exercises, all matched by the payload
    storedRows(
        row(EX_FIRST, (short) 0, null, null),
        row(EX_SECOND, (short) 1, null, null),
        row(EX_THIRD, (short) 2, null, null));
    when(exerciseSetRepository.findBySessionExerciseIdIn(any())).thenReturn(List.of());

    // when
    reconciler.reconcile(
        SESSION,
        List.of(
            entry(EX_FIRST, (short) 0), entry(EX_SECOND, (short) 1), entry(EX_THIRD, (short) 2)),
        NOW,
        Map.of());

    // then: one call for the whole session, not one per exercise
    verify(exerciseSetRepository, times(1)).findBySessionExerciseIdIn(any());
  }

  // ----------------------------------------------- the whole session goes: every exercise with it

  @Test
  void should_tombstoneEveryLiveExerciseAndItsSets_when_theSessionIsDeleted() {
    // given: two live exercises of a session that is being deleted
    SessionExercise first = row(EX_FIRST, (short) 0, null, null);
    SessionExercise second = row(EX_SECOND, (short) 1, null, null);
    liveRows(first, second);

    // when
    reconciler.tombstoneAll(SESSION, DELETED_AT);

    // then: the instant handed in, not a fresh read, on both the exercises and their sets
    assertThat(first.getDeletedAt()).isEqualTo(DELETED_AT);
    assertThat(second.getDeletedAt()).isEqualTo(DELETED_AT);
    assertThat(saved())
        .extracting(SessionExercise::getId)
        .containsExactlyInAnyOrder(EX_FIRST, EX_SECOND);
    verify(sessionExerciseRepository, never()).delete(any());
    verify(sessionExerciseRepository, never()).deleteAll(any());
    verify(exerciseSetReconciler).tombstoneAll(idListCaptor.capture(), eq(DELETED_AT));
    assertThat(idListCaptor.getValue()).containsExactlyInAnyOrder(EX_FIRST, EX_SECOND);
  }

  @Test
  void should_useTheLiveOnlyLookup_when_tombstoningAWholeSession() {
    // given
    liveRows(row(EX_FIRST, (short) 0, null, null));

    // when
    reconciler.tombstoneAll(SESSION, DELETED_AT);

    // then: the mechanism, not the outcome — a row tombstoned by an earlier replacement keeps its
    // original timestamp, and re-stamping it here would restart BR-08's retention clock
    verify(sessionExerciseRepository)
        .findBySessionIdAndDeletedAtIsNullOrderByOrderIndexAsc(SESSION);
    verify(sessionExerciseRepository, never()).findBySessionId(any());
  }

  // ------------------------------------------------------------------------- fixtures

  /** What the unfiltered lookup returns. Mutable, because the reconciliation drains it. */
  private void storedRows(SessionExercise... rows) {
    when(sessionExerciseRepository.findBySessionId(SESSION))
        .thenReturn(new ArrayList<>(List.of(rows)));
  }

  /** What the live-only lookup returns. Mutable, for the same reason the unfiltered one is. */
  private void liveRows(SessionExercise... rows) {
    when(sessionExerciseRepository.findBySessionIdAndDeletedAtIsNullOrderByOrderIndexAsc(SESSION))
        .thenReturn(new ArrayList<>(List.of(rows)));
  }

  private List<SessionExercise> saved() {
    verify(sessionExerciseRepository).saveAll(savedCaptor.capture());
    return savedCaptor.getValue();
  }

  private static SessionExercise row(UUID id, short orderIndex, UUID exerciseId, Instant deleted) {
    SessionExercise exercise = new SessionExercise();
    exercise.setId(id);
    exercise.setSessionId(SESSION);
    exercise.setExerciseId(exerciseId);
    exercise.setCustomName(exerciseId == null ? "Custom" : null);
    exercise.setOrderIndex(orderIndex);
    exercise.setKind(SessionExerciseKind.STRENGTH);
    exercise.setDeletedAt(deleted);
    return exercise;
  }

  private static SessionExerciseFields entry(UUID id, short orderIndex) {
    return entryWithSets(id, orderIndex, List.of());
  }

  private static SessionExerciseFields entryWithSets(
      UUID id, short orderIndex, List<ExerciseSetFields> sets) {
    return new SessionExerciseFields(
        id,
        null,
        "Custom",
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
        sets);
  }

  private static ExerciseSetFields setEntry(UUID id, short setIndex) {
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
