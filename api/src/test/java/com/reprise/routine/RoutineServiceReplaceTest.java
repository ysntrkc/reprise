package com.reprise.routine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.reprise.exception.FieldViolationException;
import com.reprise.exception.InvalidRequestException;
import com.reprise.exception.RepriseException;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.exception.VersionConflictException;
import com.reprise.place.PlaceLinkException;
import com.reprise.place.PlaceLinkResolver;
import com.reprise.routine.dto.request.ReplaceRoutineRequest;
import com.reprise.routine.dto.request.RoutineExerciseFields;
import com.reprise.routine.dto.response.RoutineDetailResponse;
import com.reprise.session.SessionReader;

/**
 * {@code RoutineService.replace} — what the service decides, with every collaborator mocked.
 *
 * <p>The reconciliation itself belongs to {@code RoutineExerciseReconcilerTest} and the visibility
 * rule to {@code RoutineExerciseResolverVisibilityTest}. What is left here, and testable nowhere
 * else, is the order the write path applies them in: who may touch the routine, at which version,
 * and whether a payload is refused <em>before</em> anything is written.
 *
 * <p>The routine is a Mockito mock rather than a fixture because {@code version} has no setter —
 * Hibernate writes it — and the {@code If-Match} comparison is most of what this class does. It
 * also makes the field replacement assertable as {@code verify(routine).setName(…)}, which says
 * "this field was written" rather than "this field happens to hold that value".
 *
 * <p>BR-01 and the duplicate-id rule are {@code static} calls into {@link
 * RoutineExerciseReconciler}, so a mocked reconciler does not stub them away and they are exercised
 * here for real. That is the point of their being static.
 *
 * <p>The service is constructed by hand rather than through {@code @InjectMocks}, for the reason
 * {@code RoutineServicePatchDeleteTest} gives: the clock has to be a real fixed one, since {@code
 * replace} now stamps a timestamp of its own alongside the forced version increment.
 */
@ExtendWith(MockitoExtension.class)
class RoutineServiceReplaceTest {

  private static final UUID USER = UUID.fromString("018f2c00-0000-7000-8000-0000000000aa");
  private static final UUID STRANGER = UUID.fromString("018f2c00-0000-7000-8000-0000000000bb");
  private static final UUID ROUTINE = UUID.fromString("018f2c00-0000-7000-8000-0000000000d1");
  private static final UUID SQUAT = UUID.fromString("018f2c00-0000-7000-8000-0000000000b1");
  private static final UUID BENCH = UUID.fromString("018f2c00-0000-7000-8000-0000000000b2");

  /** Child ids in ascending order, so an assertion on stored order is unambiguous. */
  private static final UUID FIRST = UUID.fromString("018f2c00-0000-7000-8000-0000000000c1");

  private static final UUID SECOND = UUID.fromString("018f2c00-0000-7000-8000-0000000000c2");
  private static final UUID THIRD = UUID.fromString("018f2c00-0000-7000-8000-0000000000c3");
  private static final UUID PLACE = UUID.fromString("018f2c00-0000-7000-8000-0000000000e1");

  private static final Instant CLIENT_UPDATED_AT = Instant.parse("2026-08-14T06:30:00Z");

  /** What the injected clock reports, and therefore the only instant a touch may carry. */
  private static final Instant NOW = Instant.parse("2026-08-14T10:15:00Z");

  private static final int STORED_VERSION = 7;

  @Mock private RoutineRepository routineRepository;
  @Mock private RoutineExerciseRepository routineExerciseRepository;
  @Mock private RoutineExerciseResolver routineExerciseResolver;
  @Mock private RoutineExerciseReconciler routineExerciseReconciler;
  @Mock private RoutineMapper routineMapper;
  @Mock private EntityManager entityManager;
  @Mock private SessionReader sessionReader;
  @Mock private PlaceLinkResolver placeLinkResolver;

  private RoutineService service;

  @BeforeEach
  void setUp() {
    Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    RoutineReplaceWriter routineReplaceWriter =
        new RoutineReplaceWriter(
            routineRepository,
            routineExerciseResolver,
            routineExerciseReconciler,
            routineMapper,
            entityManager,
            clock,
            placeLinkResolver,
            routineExerciseRepository);
    service =
        new RoutineService(
            routineRepository,
            routineExerciseRepository,
            routineExerciseResolver,
            routineExerciseReconciler,
            routineMapper,
            entityManager,
            clock,
            sessionReader,
            routineReplaceWriter,
            placeLinkResolver);
  }

  @ParameterizedTest
  @ValueSource(strings = {"reps", "weights"})
  void should_refuseOldClientsBeforeChangingAnyStoredPerSetTargets(String column) {
    stored(STORED_VERSION);
    stubBodyweightSeedThrough();
    RoutineExercise source = new RoutineExercise();
    if (column.equals("reps")) source.setTargetSetReps(List.of("12", "8"));
    else source.setTargetSetWeightsKg(Arrays.asList(new BigDecimal("60"), null));
    when(routineExerciseRepository.findByRoutineIdAndDeletedAtIsNullOrderByOrderIndexAsc(ROUTINE))
        .thenReturn(List.of(source));
    Throwable refusal =
        catchThrowable(
            () -> service.replace(USER, ROUTINE, STORED_VERSION, request(List.of()), null));
    assertThat(refusal).isInstanceOf(RepriseException.class);
    assertThat(((RepriseException) refusal).errorCode().name())
        .isEqualTo("PER_SET_TARGETS_UNSUPPORTED");
    verify(routineRepository, never()).saveAndFlush(any());
    verifyNoInteractions(routineExerciseReconciler, entityManager);
  }

  // ------------------------------------------------------------- who may replace it

  @Test
  void should_refuseAnotherUsersRoutine_when_replacing() {
    // given: 404 rather than 403, so a caller cannot learn that a stranger's routine exists.
    // Routines, unlike catalogue exercises, are never global — ownership is the whole access rule.
    Routine theirs = mock(Routine.class);
    when(theirs.getOwnerId()).thenReturn(STRANGER);
    when(routineRepository.findById(ROUTINE)).thenReturn(Optional.of(theirs));

    // when
    Throwable thrown =
        catchThrowable(
            () -> service.replace(USER, ROUTINE, STORED_VERSION, request(List.of()), null));

    // then
    assertThat(thrown).isInstanceOf(ResourceNotFoundException.class);
    assertNothingWritten();
  }

  @Test
  void should_refuseATombstonedRoutine_when_replacing() {
    // given: a deleted routine is a 404 on every route, so a replacement cannot resurrect one
    Routine deleted = mock(Routine.class);
    when(deleted.isDeleted()).thenReturn(true);
    when(routineRepository.findById(ROUTINE)).thenReturn(Optional.of(deleted));

    // when / then
    assertThat(catchThrowable(() -> service.replace(USER, ROUTINE, 0, request(List.of()), null)))
        .isInstanceOf(ResourceNotFoundException.class);
    assertNothingWritten();
  }

  @Test
  void should_refuseAnAbsentRoutine_when_replacing() {
    // given: PUT does not create. A client that wants a routine at an id of its choosing posts it.
    when(routineRepository.findById(ROUTINE)).thenReturn(Optional.empty());

    // when / then
    assertThat(catchThrowable(() -> service.replace(USER, ROUTINE, 0, request(List.of()), null)))
        .isInstanceOf(ResourceNotFoundException.class);
    assertNothingWritten();
  }

  @Test
  void should_refuseTheRoutineBeforeItLooksAtThePayload_when_theRoutineIsNotTheCallers() {
    // given: a stranger's routine AND a payload that violates BR-01. Answering 400 here would tell
    // the caller their payload is the only thing wrong with a request naming a routine they cannot
    // see — a refusal that differs by payload is a refusal that confirms the routine exists.
    Routine theirs = mock(Routine.class);
    when(theirs.getOwnerId()).thenReturn(STRANGER);
    when(routineRepository.findById(ROUTINE)).thenReturn(Optional.of(theirs));

    // when
    Throwable thrown =
        catchThrowable(
            () ->
                service.replace(
                    USER,
                    ROUTINE,
                    STORED_VERSION,
                    request(List.of(entry(FIRST, null, null))),
                    null));

    // then
    assertThat(thrown).isInstanceOf(ResourceNotFoundException.class);
    verifyNoInteractions(routineExerciseResolver, routineExerciseReconciler);
  }

  // ------------------------------------------------------------------------ If-Match

  @Test
  void should_refuseTheWrite_when_theIfMatchIsStale() {
    // given: the caller holds version 6 and the row is at 7 — somebody else wrote in between
    stored(STORED_VERSION);

    // when
    Throwable thrown =
        catchThrowable(
            () -> service.replace(USER, ROUTINE, STORED_VERSION - 1, request(List.of()), null));

    // then: 409 carrying the version the client must re-read, which is the only thing that lets it
    // recover without guessing
    assertThat(thrown).isInstanceOf(VersionConflictException.class);
    assertThat(((VersionConflictException) thrown).serverVersion()).isEqualTo(STORED_VERSION);
    assertNothingWritten();
  }

  @Test
  void should_refuseTheWrite_when_theIfMatchIsAheadOfTheRow() {
    // given: a version the row has never reached is as wrong as a stale one. A >= comparison would
    // accept it, and the client would be writing against a routine it has never seen.
    stored(STORED_VERSION);

    // when / then
    assertThat(
            catchThrowable(
                () -> service.replace(USER, ROUTINE, STORED_VERSION + 1, request(List.of()), null)))
        .isInstanceOf(VersionConflictException.class);
    assertNothingWritten();
  }

  @Test
  void should_checkTheVersionBeforeThePayload_when_replacing() {
    // given: a matching routine at version 7, a stale If-Match, and a malformed payload beside it
    stored(STORED_VERSION);

    // when
    Throwable thrown =
        catchThrowable(
            () ->
                service.replace(
                    USER,
                    ROUTINE,
                    STORED_VERSION - 1,
                    request(List.of(entry(FIRST, null, null))),
                    null));

    // then: the conflict wins. A client whose version is stale has to re-read anyway, and the
    // payload it sends afterwards may not be the one being judged here.
    assertThat(thrown).isInstanceOf(VersionConflictException.class);
    verifyNoInteractions(routineExerciseResolver, routineExerciseReconciler);
  }

  // ---------------------------------------------------------------------- payload rules

  @Test
  void should_refuseTheEntry_when_itCarriesNeitherAReferenceNorAName() {
    // given: BR-01 applies to a replacement exactly as it does to a create — the same rows are
    // being written, and chk_routine_exercises_identity is the same 500 if the service stays quiet
    stored(STORED_VERSION);

    // when
    Throwable thrown =
        catchThrowable(
            () ->
                service.replace(
                    USER,
                    ROUTINE,
                    STORED_VERSION,
                    request(List.of(entry(FIRST, SQUAT, null), entry(SECOND, null, null))),
                    null));

    // then
    assertThat(thrown)
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("exercises[1]");
    assertThat(fieldsOf(thrown)).containsExactly("exercises[1]");
    assertNothingWritten();
  }

  @Test
  void should_refuseThePayload_when_twoEntriesShareAChildId() {
    // given: the same child id twice. Without an explicit check the reconciliation resolves the id
    // once and the last entry silently wins — a 200 for a request half of which was discarded.
    stored(STORED_VERSION);

    // when
    Throwable thrown =
        catchThrowable(
            () ->
                service.replace(
                    USER,
                    ROUTINE,
                    STORED_VERSION,
                    request(List.of(entry(FIRST, SQUAT, null), entry(FIRST, BENCH, null))),
                    null));

    // then: 400 naming the repeat, and nothing written
    assertThat(thrown).isInstanceOf(InvalidRequestException.class);
    assertThat(fieldsOf(thrown)).containsExactly("exercises[1].id");
    assertNothingWritten();
  }

  @Test
  void should_notAskAboutVisibility_when_anEntryIsMalformed() {
    // given: resolving ids costs a query, and an entry failing BR-01 is malformed whatever the
    // catalogue says. The order of the two rules is what stops that query being spent.
    stored(STORED_VERSION);

    // when
    catchThrowable(
        () ->
            service.replace(
                USER, ROUTINE, STORED_VERSION, request(List.of(entry(FIRST, null, null))), null));

    // then
    verifyNoInteractions(routineExerciseResolver);
  }

  // -------------------------------------------------------------- the place ownership gate

  /**
   * The place check must refuse the whole replacement before the reconciler or any repository write
   * runs — not merely roll one back afterwards via the transaction. Before this fix the resolve ran
   * last, inside {@code RoutineFieldWriter#apply}, after the reconciler and the lock had already
   * run; a mocked reconciler records that interaction regardless of what happens later, so this
   * reds on the pre-fix code for the right reason.
   */
  @Test
  void should_haveNoChildInteractions_when_thePlaceResolverRefusesOnReplace() {
    // given: an owned exercise entry, so the reconciler and repository writes would run if
    // nothing stopped them first
    stored(STORED_VERSION);
    List<RoutineExerciseFields> entries = List.of(entry(FIRST, SQUAT, null));
    doThrow(new PlaceLinkException()).when(placeLinkResolver).resolve(eq(USER), eq(PLACE));

    // when
    Throwable thrown =
        catchThrowable(
            () -> service.replace(USER, ROUTINE, STORED_VERSION, request(entries), null));

    // then: refused before the visibility query, the reconciler, or any repository write
    assertThat(thrown).isInstanceOf(PlaceLinkException.class);
    verifyNoInteractions(routineExerciseResolver, routineExerciseReconciler);
    verify(routineRepository, never()).saveAndFlush(any());
    verifyNoInteractions(entityManager);
  }

  // ------------------------------------------------------------------ the visibility gate

  @Test
  void should_resolveVisibilityBeforeItWritesAnything_when_replacing() {
    // given: PUT accepts an exercise list, so it reopens the hole create's own call closed.
    // fk_routine_exercises_exercise accepts any row in `exercises`, and the routine being written
    // really is the caller's, so no ownership check catches a stranger's exerciseId inside it.
    // What that costs is on RoutineExerciseResolver.requireVisible — an existence oracle and an
    // uncleanable cross-user reference, NOT the exercise's name, which no response carries. The
    // rule itself is tested in RoutineExerciseResolverVisibilityTest; what is tested only here is
    // that this path invokes it, with the entries as sent, before anything is written.
    stored(STORED_VERSION);
    List<RoutineExerciseFields> entries = List.of(entry(FIRST, SQUAT, null));
    stubBodyweightSeedThrough();
    when(routineExerciseResolver.inDenseOrder(entries)).thenReturn(entries);

    // when
    service.replace(USER, ROUTINE, STORED_VERSION, request(entries), null);

    // then
    // The lock is in this chain rather than only asserted to have happened: it has to precede the
    // flush, and therefore the read that builds the response. An increment applied after that read
    // hands the client a version already one behind — which is exactly what
    // OPTIMISTIC_FORCE_INCREMENT was measured doing before PESSIMISTIC replaced it.
    InOrder ordered =
        inOrder(
            routineExerciseResolver, routineExerciseReconciler, entityManager, routineRepository);
    ordered.verify(routineExerciseResolver).requireVisible(USER, entries);
    ordered.verify(routineExerciseReconciler).reconcile(ROUTINE, entries);
    ordered
        .verify(entityManager)
        .lock(any(Routine.class), eq(LockModeType.PESSIMISTIC_FORCE_INCREMENT));
    ordered.verify(routineRepository).saveAndFlush(any(Routine.class));
  }

  @Test
  void should_writeNothing_when_theResolverRefusesAnExercise() {
    // given: the behavioural half of the gate. A test that only verifies the call proves the call
    // happens, not that its absence lets a refused exercise through.
    stored(STORED_VERSION);
    List<RoutineExerciseFields> entries = List.of(entry(FIRST, SQUAT, null));
    doThrow(new InvalidRequestException("exercises[0].exerciseId is not usable"))
        .when(routineExerciseResolver)
        .requireVisible(USER, entries);

    // when
    Throwable thrown =
        catchThrowable(
            () -> service.replace(USER, ROUTINE, STORED_VERSION, request(entries), null));

    // then: nothing was written. This assertion comes first on purpose — it is the one that names
    // the harm. A service that never asks the resolver produces no exception at all, and an
    // assertion on a null throwable would report only that something was missing.
    verifyNoInteractions(routineExerciseReconciler);
    verify(routineRepository, never()).saveAndFlush(any());
    assertThat(thrown).isInstanceOf(InvalidRequestException.class);
  }

  // -------------------------------------------------------------------------- the write

  @Test
  void should_reconcileAgainstTheDenseOrderTheResolverReturned_when_replacing() {
    // given: the client's numbers express relative order only, and the reconciliation writes what
    // it is handed. Passing the raw entries would store the payload's order instead of the
    // server's, and the response would then disagree with the next read.
    stored(STORED_VERSION);
    List<RoutineExerciseFields> sent =
        List.of(entry(THIRD, SQUAT, null, (short) 200), entry(FIRST, BENCH, null, (short) 5));
    List<RoutineExerciseFields> dense =
        List.of(entry(FIRST, BENCH, null, (short) 0), entry(THIRD, SQUAT, null, (short) 1));
    stubBodyweightSeedThrough();
    when(routineExerciseResolver.inDenseOrder(sent)).thenReturn(dense);

    // when
    service.replace(USER, ROUTINE, STORED_VERSION, request(sent), null);

    // then
    verify(routineExerciseReconciler).reconcile(ROUTINE, dense);
  }

  @Test
  void should_replaceEveryFieldTheRequestNames_when_replacing() {
    // given
    Routine routine = stored(STORED_VERSION);
    when(placeLinkResolver.resolve(any(UUID.class), any(UUID.class)))
        .thenAnswer(invocation -> invocation.getArgument(1));

    // when
    service.replace(
        USER,
        ROUTINE,
        STORED_VERSION,
        new ReplaceRoutineRequest(
            "Pull Day", "Back and biceps", PLACE, true, CLIENT_UPDATED_AT, List.of(), null),
        null);

    // then: the client's own mutation time is stored as sent — it is what conflict resolution will
    // compare, and a server instant substituted here would resolve every later conflict backwards
    verify(routine).setName("Pull Day");
    verify(routine).setDescription("Back and biceps");
    verify(routine).setPlaceId(PLACE);
    verify(routine).setArchived(true);
    verify(routine).setClientUpdatedAt(CLIENT_UPDATED_AT);
  }

  @Test
  void should_blankTheFieldsTheRequestOmits_when_replacing() {
    // given: a full replacement describes the whole routine. A description the request leaves out
    // is a description the client removed, not one it declined to mention — that is PATCH.
    Routine routine = stored(STORED_VERSION);

    // when
    service.replace(
        USER,
        ROUTINE,
        STORED_VERSION,
        new ReplaceRoutineRequest("Pull Day", null, null, null, null, List.of(), null),
        null);

    // then
    verify(routine).setDescription(null);
    verify(routine).setPlaceId(null);
    verify(routine).setClientUpdatedAt(null);
  }

  @Test
  void should_unarchiveTheRoutine_when_theRequestNamesNoArchivedState() {
    // given: `archived` is boxed so an explicit false deserialises, not so that absent can mean
    // "leave it alone". An absent flag on a full replacement means the routine is active.
    Routine routine = stored(STORED_VERSION);

    // when
    service.replace(
        USER,
        ROUTINE,
        STORED_VERSION,
        new ReplaceRoutineRequest("Pull Day", null, null, null, null, List.of(), null),
        null);

    // then
    verify(routine).setArchived(false);
  }

  @Test
  void should_forceTheRoutinesVersionUp_when_replacing() {
    // given: a replacement whose routine fields are identical to the stored ones, so Hibernate has
    // nothing dirty on `routines` and would write no UPDATE and raise no version. The exercise
    // list is the aggregate's, and one If-Match guards it — but only if replacing that list spends
    // the version the caller came in with.
    Routine routine = stored(STORED_VERSION);

    // when
    service.replace(USER, ROUTINE, STORED_VERSION, request(List.of()), null);

    // then
    verify(entityManager).lock(routine, LockModeType.PESSIMISTIC_FORCE_INCREMENT);
  }

  @Test
  void should_returnWhatTheMapperBuiltFromTheFlushedRoutine_when_replacing() {
    // given: the version an update writes is assigned during the flush, so a response mapped from
    // the pre-flush instance would carry the version the caller already held — and their next
    // If-Match would come back 409 with nothing on the wire to explain it
    Routine routine = stored(STORED_VERSION);
    Routine flushed = mock(Routine.class);
    List<RoutineExercise> children = List.of(new RoutineExercise());
    RoutineDetailResponse expected =
        new RoutineDetailResponse(
            ROUTINE, "Pull Day", null, null, false, null, 8, CLIENT_UPDATED_AT, List.of(), null);
    stubBodyweightSeedThrough();
    when(routineExerciseResolver.inDenseOrder(anyList())).thenReturn(List.of());
    when(routineExerciseReconciler.reconcile(ROUTINE, List.of())).thenReturn(children);
    when(routineRepository.saveAndFlush(routine)).thenReturn(flushed);
    when(routineMapper.toDetail(flushed, children)).thenReturn(expected);

    // when / then
    assertThat(service.replace(USER, ROUTINE, STORED_VERSION, request(List.of()), null))
        .isSameAs(expected);
  }

  /**
   * The catalogue's bodyweight seed passes the list through untouched. The seed itself is {@code
   * RoutineExerciseResolverBodyweightTest}'s and {@code RoutineBodyweightSeedIT}'s; here it only
   * has to not swallow the entries this class then asserts on.
   */
  private void stubBodyweightSeedThrough() {
    when(routineExerciseResolver.withSeededBodyweight(eq(USER), anyList()))
        .thenAnswer(call -> call.getArgument(1));
    when(routineExerciseResolver.withSeededKind(eq(USER), anyList()))
        .thenAnswer(call -> call.getArgument(1));
  }

  // ------------------------------------------------------------------------- fixtures

  /**
   * A routine of the caller's own at a known version, already found by the repository.
   *
   * <p>{@code saveAndFlush} is stubbed to return the same mock, matching what Hibernate's merge
   * does for an instance already managed in the persistence context: real code merely detaches it
   * and touches {@code updatedAt} on it afterwards, and dereferencing a real {@code null} there
   * would NPE regardless of mocking. {@code lenient()} because {@code
   * should_returnWhatTheMapperBuiltFromTheFlushedRoutine_when_replacing} overrides it with a
   * different, more specific stub of its own and must not be flagged for leaving this one unused.
   */
  private Routine stored(int version) {
    Routine routine = mock(Routine.class);
    when(routine.getOwnerId()).thenReturn(USER);
    when(routine.getVersion()).thenReturn(version);
    when(routineRepository.findById(ROUTINE)).thenReturn(Optional.of(routine));
    lenient().when(routineRepository.saveAndFlush(routine)).thenReturn(routine);
    return routine;
  }

  private void assertNothingWritten() {
    verify(routineRepository, never()).saveAndFlush(any());
    verifyNoInteractions(routineExerciseRepository, routineExerciseReconciler);
  }

  private static ReplaceRoutineRequest request(List<RoutineExerciseFields> exercises) {
    return new ReplaceRoutineRequest(
        "Pull Day", "Back and biceps", PLACE, false, CLIENT_UPDATED_AT, exercises, null);
  }

  private static RoutineExerciseFields entry(UUID id, UUID exerciseId, String customName) {
    return entry(id, exerciseId, customName, (short) 0);
  }

  private static RoutineExerciseFields entry(
      UUID id, UUID exerciseId, String customName, Short orderIndex) {
    return new RoutineExerciseFields(
        id,
        exerciseId,
        customName,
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

  /** The {@code errors} array the advice serialises, read back as its field names. */
  private static List<String> fieldsOf(Throwable thrown) {
    assertThat(thrown).isInstanceOf(FieldViolationException.class);
    return ((FieldViolationException) thrown)
        .errors().stream().map(violation -> violation.get("field")).toList();
  }
}
