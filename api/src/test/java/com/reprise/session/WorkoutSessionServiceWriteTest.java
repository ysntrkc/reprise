package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.RecordComponent;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;

import com.reprise.exception.BusinessRuleException;
import com.reprise.exception.FieldViolationException;
import com.reprise.exception.InvalidRequestException;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.exception.VersionConflictException;
import com.reprise.place.PlaceLinkException;
import com.reprise.place.PlaceLinkResolver;
import com.reprise.session.dto.request.CompleteSessionRequest;
import com.reprise.session.dto.request.CreateSessionRequest;
import com.reprise.session.dto.request.ExerciseSetFields;
import com.reprise.session.dto.request.PatchSessionRequest;
import com.reprise.session.dto.request.ReplaceSessionRequest;
import com.reprise.session.dto.request.SessionExerciseFields;
import com.reprise.session.dto.response.WorkoutSessionResponse;

/**
 * {@code WorkoutSessionService.replace}, {@code .patch}, {@code .complete} and {@code .reopen},
 * with every repository, the resolver, the reconciler and the mapper mocked — the write-path
 * counterpart of {@code WorkoutSessionServiceCreateTest}, following the split {@code
 * RoutineServiceReplaceTest} and {@code RoutineServicePatchDeleteTest} use for the routine
 * aggregate, except all four routes live in one file here: task 10's brief named one for {@code
 * replace} and {@code patch}, and task 11 extended the same file rather than starting a fifth and
 * sixth one for the two state-machine transitions it added.
 *
 * <p>{@link #require(UUID, UUID)}'s single query already folds "does not exist", "tombstoned" and
 * "belongs to another user" into one {@code Optional.empty()}, unlike {@code
 * RoutineService.require} — so unlike {@code RoutineServiceReplaceTest}, this class needs no
 * separate stranger-owned-row fixture to prove the same three refusals: one absent-session test
 * covers what three do there.
 */
@ExtendWith(MockitoExtension.class)
class WorkoutSessionServiceWriteTest {

  private static final UUID USER = UUID.fromString("018f2c00-0000-7000-8000-0000000000aa");
  private static final UUID SESSION = UUID.fromString("018f2c00-0000-7000-8000-0000000000d1");
  private static final UUID SQUAT = UUID.fromString("018f2c00-0000-7000-8000-0000000000b1");

  /** Child ids in ascending order, so an assertion on stored order is unambiguous. */
  private static final UUID FIRST = UUID.fromString("018f2c00-0000-7000-8000-0000000000c1");

  private static final UUID SECOND = UUID.fromString("018f2c00-0000-7000-8000-0000000000c2");
  private static final UUID SET_A = UUID.fromString("018f2c00-0000-7000-8000-0000000000e1");
  private static final UUID PLACE = UUID.fromString("018f2c00-0000-7000-8000-0000000000f1");
  private static final UUID OTHER_PLACE = UUID.fromString("018f2c00-0000-7000-8000-0000000000f2");

  private static final Instant CLIENT_UPDATED_AT = Instant.parse("2026-08-14T06:30:00Z");
  private static final Instant NOW = Instant.parse("2026-08-15T10:15:00Z");

  private static final int STORED_VERSION = 7;

  @Mock private WorkoutSessionRepository workoutSessionRepository;
  @Mock private SessionExerciseRepository sessionExerciseRepository;
  @Mock private ExerciseSetRepository exerciseSetRepository;
  @Mock private SessionExerciseResolver resolver;
  @Mock private SessionExerciseReconciler reconciler;
  @Mock private SessionMapper sessionMapper;
  @Mock private EntityManager entityManager;
  @Mock private LastValuesReader lastValuesReader;
  @Mock private SessionFromRoutineDrafter sessionFromRoutineDrafter;
  @Mock private SessionRoutineLinkResolver sessionRoutineLinkResolver;
  @Mock private ExportRowRepository exportRowRepository;
  @Mock private PlaceLinkResolver placeLinkResolver;

  private WorkoutSessionService service;

  @BeforeEach
  void setUp() {
    Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    SessionWritePipeline sessionWritePipeline =
        new SessionWritePipeline(
            workoutSessionRepository,
            resolver,
            reconciler,
            exerciseSetRepository,
            sessionMapper,
            clock,
            placeLinkResolver);
    SessionReplaceWriter sessionReplaceWriter =
        new SessionReplaceWriter(
            workoutSessionRepository,
            exerciseSetRepository,
            resolver,
            reconciler,
            sessionMapper,
            entityManager,
            clock,
            placeLinkResolver);
    service =
        new WorkoutSessionService(
            workoutSessionRepository,
            sessionExerciseRepository,
            exerciseSetRepository,
            reconciler,
            sessionMapper,
            entityManager,
            clock,
            lastValuesReader,
            sessionWritePipeline,
            sessionFromRoutineDrafter,
            sessionReplaceWriter,
            sessionRoutineLinkResolver,
            exportRowRepository,
            placeLinkResolver);
  }

  // ======================================================================================
  // replace
  // ======================================================================================

  // -------------------------------------------------------------------- who may replace it

  @Test
  void should_refuseAnAbsentSession_when_replacing() {
    // given: findByIdAndUserIdAndDeletedAtIsNull already answers "does not exist", "tombstoned"
    // and "someone else's" identically, with one empty Optional
    when(workoutSessionRepository.findByIdAndUserIdAndDeletedAtIsNull(SESSION, USER))
        .thenReturn(Optional.empty());

    // when
    Throwable thrown =
        catchThrowable(
            () -> service.replace(USER, SESSION, STORED_VERSION, replaceRequest(List.of()), null));

    // then
    assertThat(thrown).isInstanceOf(ResourceNotFoundException.class);
    assertNothingWritten();
  }

  // ------------------------------------------------------------------------------ If-Match

  @Test
  void should_refuseTheWrite_when_theIfMatchIsStale() {
    // given: the caller holds version 6 and the row is at 7 — somebody else wrote in between
    stored(STORED_VERSION);

    // when
    Throwable thrown =
        catchThrowable(
            () ->
                service.replace(
                    USER, SESSION, STORED_VERSION - 1, replaceRequest(List.of()), null));

    // then: 409 carrying the version the client must re-read, not the record itself
    assertThat(thrown).isInstanceOf(VersionConflictException.class);
    assertThat(((VersionConflictException) thrown).serverVersion()).isEqualTo(STORED_VERSION);
    assertNothingWritten();
  }

  @Test
  void should_refuseTheWrite_when_theIfMatchIsAheadOfTheRow() {
    // given: a version the row has never reached is as wrong as a stale one
    stored(STORED_VERSION);

    // when / then
    assertThat(
            catchThrowable(
                () ->
                    service.replace(
                        USER, SESSION, STORED_VERSION + 1, replaceRequest(List.of()), null)))
        .isInstanceOf(VersionConflictException.class);
    assertNothingWritten();
  }

  @Test
  void should_checkTheVersionBeforeThePayload_when_replacing() {
    // given: a matching session at version 7, a stale If-Match, and a malformed payload beside it
    stored(STORED_VERSION);
    List<SessionExerciseFields> malformed = List.of(entry(FIRST, null, null, (short) 0, List.of()));

    // when
    Throwable thrown =
        catchThrowable(
            () ->
                service.replace(
                    USER, SESSION, STORED_VERSION - 1, replaceRequest(malformed), null));

    // then: the conflict wins — a stale client has to re-read anyway
    assertThat(thrown).isInstanceOf(VersionConflictException.class);
    verifyNoInteractions(resolver, reconciler);
  }

  // ------------------------------------------------------------------------ payload rules

  @Test
  void should_refuseTheEntry_when_itCarriesNeitherAReferenceNorAName_whileReplacing() {
    // given: BR-01 applies to a replacement exactly as it does to a create
    stored(STORED_VERSION);

    // when
    Throwable thrown =
        catchThrowable(
            () ->
                service.replace(
                    USER,
                    SESSION,
                    STORED_VERSION,
                    replaceRequest(
                        List.of(
                            entry(FIRST, SQUAT, null, (short) 0, List.of()),
                            entry(SECOND, null, null, (short) 1, List.of()))),
                    null));

    // then
    assertThat(thrown)
        .isInstanceOf(FieldViolationException.class)
        .hasMessageContaining("exercises[1]");
    assertNothingWritten();
  }

  @Test
  void should_refuseWith422_when_theStatusIsCompletedButCompletedAtIsMissing_whileReplacing() {
    // given: chk_sessions_completed would otherwise answer this with a 409 rather than a 422
    stored(STORED_VERSION);
    ReplaceSessionRequest request =
        new ReplaceSessionRequest(
            LocalDate.parse("2026-08-15"),
            PLACE,
            SessionStatus.COMPLETED,
            null,
            null,
            null,
            null,
            null,
            CLIENT_UPDATED_AT,
            List.of(),
            null);

    // when
    Throwable thrown =
        catchThrowable(() -> service.replace(USER, SESSION, STORED_VERSION, request, null));

    // then
    assertThat(thrown).isInstanceOf(BusinessRuleException.class);
    assertNothingWritten();
  }

  @Test
  void should_writeNothing_when_aReplaceIsRefusedForTheReopenWindow() {
    // given: an owned row completed 72 h before the fixed clock, at version 0; replaceRequest
    // carries no status, which a full replace reads as DRAFT
    WorkoutSession row = stored(0);
    when(row.getStatus()).thenReturn(SessionStatus.COMPLETED);
    when(row.getCompletedAt()).thenReturn(NOW.minus(Duration.ofHours(72)));
    when(row.getUpdatedAt()).thenReturn(NOW.minus(Duration.ofHours(72)));

    // when
    Throwable thrown =
        catchThrowable(() -> service.replace(USER, SESSION, 0, replaceRequest(List.of()), null));

    // then: refused before the lock and before any write
    assertThat(thrown).isInstanceOf(ReopenWindowClosedException.class);
    assertNothingWritten();
  }

  @Test
  void should_notAskAboutVisibility_when_anEntryIsMalformed_whileReplacing() {
    // given: resolving ids costs a query, and an entry failing BR-01 is malformed regardless
    stored(STORED_VERSION);

    // when
    catchThrowable(
        () ->
            service.replace(
                USER,
                SESSION,
                STORED_VERSION,
                replaceRequest(List.of(entry(FIRST, null, null, (short) 0, List.of()))),
                null));

    // then
    verifyNoInteractions(resolver);
  }

  // -------------------------------------------------------------- the place ownership gate

  /**
   * The place check must refuse the whole replacement before the reconciler or any repository write
   * runs — not merely roll one back afterwards via the transaction. Before this fix the resolve ran
   * last, inside {@code SessionFieldWriter#apply}, after the lock and the reconciler had already
   * run; a mocked reconciler records that interaction regardless of what happens later, so this red
   * on the pre-fix code for the right reason: the reconciler and the resolver had already been
   * called by the time {@link PlaceLinkException} was thrown.
   */
  @Test
  void should_haveNoChildInteractions_when_thePlaceResolverRefusesOnReplace() {
    // given: an owned exercise entry, so the reconciler and repository writes would run if
    // nothing stopped them first
    stored(STORED_VERSION);
    List<SessionExerciseFields> entries = List.of(entry(FIRST, SQUAT, null, (short) 0, List.of()));
    doThrow(new PlaceLinkException()).when(placeLinkResolver).resolve(any(), eq(PLACE));

    // when
    Throwable thrown =
        catchThrowable(
            () -> service.replace(USER, SESSION, STORED_VERSION, replaceRequest(entries), null));

    // then: refused before the visibility query, the reconciler, or any repository write
    assertThat(thrown).isInstanceOf(PlaceLinkException.class);
    verifyNoInteractions(resolver);
    assertNothingWritten();
  }

  // -------------------------------------------------------------------- the visibility gate

  @Test
  void should_resolveVisibilityBeforeItWritesAnything_when_replacing() {
    // given
    WorkoutSession session = stored(STORED_VERSION);
    List<SessionExerciseFields> entries = List.of(entry(FIRST, SQUAT, null, (short) 0, List.of()));
    stubBodyweightSeedThrough();
    when(resolver.inDenseOrderWithSets(entries)).thenReturn(entries);
    when(reconciler.reconcile(eq(SESSION), anyList(), any(), any())).thenReturn(List.of());
    when(workoutSessionRepository.saveAndFlush(session)).thenReturn(session);

    // when
    service.replace(USER, SESSION, STORED_VERSION, replaceRequest(entries), null);

    // then: visibility, then the session locked, then the children reconciled, then flushed — the
    // lock is the first write action, so it does not depend on the reconciler's own writes staying
    // deferred past it
    InOrder ordered = inOrder(resolver, entityManager, reconciler, workoutSessionRepository);
    ordered.verify(resolver).resolveVisible(USER, entries, true);
    ordered.verify(entityManager).lock(session, LockModeType.PESSIMISTIC_FORCE_INCREMENT);
    ordered.verify(reconciler).reconcile(eq(SESSION), anyList(), any(), any());
    ordered.verify(workoutSessionRepository).saveAndFlush(session);
  }

  @Test
  void should_writeNothing_when_theResolverRefusesAnExercise() {
    // given: the behavioural half of the gate
    stored(STORED_VERSION);
    List<SessionExerciseFields> entries = List.of(entry(FIRST, SQUAT, null, (short) 0, List.of()));
    doThrow(new InvalidRequestException("exercises[0].exerciseId is not usable"))
        .when(resolver)
        .resolveVisible(USER, entries, true);

    // when
    Throwable thrown =
        catchThrowable(
            () -> service.replace(USER, SESSION, STORED_VERSION, replaceRequest(entries), null));

    // then
    verifyNoInteractions(reconciler);
    verify(workoutSessionRepository, never()).saveAndFlush(any());
    assertThat(thrown).isInstanceOf(InvalidRequestException.class);
  }

  // --------------------------------------------------------------------------- the write

  @Test
  void should_reconcileAgainstTheDenseOrderTheResolverReturned_when_replacing() {
    // given: the client's numbers express relative order only
    WorkoutSession session = stored(STORED_VERSION);
    List<SessionExerciseFields> sent = List.of(entry(SECOND, SQUAT, null, (short) 5, List.of()));
    List<SessionExerciseFields> dense = List.of(entry(SECOND, SQUAT, null, (short) 0, List.of()));
    stubBodyweightSeedThrough();
    when(resolver.inDenseOrderWithSets(sent)).thenReturn(dense);
    when(reconciler.reconcile(eq(SESSION), anyList(), any(), any())).thenReturn(List.of());
    when(workoutSessionRepository.saveAndFlush(session)).thenReturn(session);

    // when
    service.replace(USER, SESSION, STORED_VERSION, replaceRequest(sent), null);

    // then
    verify(reconciler).reconcile(eq(SESSION), eq(dense), eq(NOW), any());
  }

  @Test
  void should_replaceEveryFieldTheRequestNames_when_replacing() {
    // given: status COMPLETED with a non-null completedAt, so BR-02 admits the payload and
    // setCompletedAt is pinned for a real value, not only for null
    WorkoutSession session = stored(STORED_VERSION);
    when(session.getUserId()).thenReturn(USER);
    when(reconciler.reconcile(eq(SESSION), anyList(), any(), any())).thenReturn(List.of());
    when(workoutSessionRepository.saveAndFlush(session)).thenReturn(session);
    when(placeLinkResolver.resolve(any(UUID.class), any(UUID.class)))
        .thenAnswer(invocation -> invocation.getArgument(1));
    Instant completedAt = Instant.parse("2026-08-15T10:00:00Z");

    // when
    service.replace(
        USER,
        SESSION,
        STORED_VERSION,
        new ReplaceSessionRequest(
            LocalDate.parse("2026-08-15"),
            PLACE,
            SessionStatus.COMPLETED,
            Instant.parse("2026-08-15T09:00:00Z"),
            completedAt,
            3600,
            (short) 7,
            "Felt strong",
            CLIENT_UPDATED_AT,
            List.of(),
            null),
        null);

    // then: the client's own mutation time is stored as sent
    verify(session).setPerformedOn(LocalDate.parse("2026-08-15"));
    verify(session).setPlaceId(PLACE);
    verify(session).setStatus(SessionStatus.COMPLETED);
    verify(session).setStartedAt(Instant.parse("2026-08-15T09:00:00Z"));
    verify(session).setCompletedAt(completedAt);
    verify(session).setDurationSeconds(3600);
    verify(session).setPerceivedEffort((short) 7);
    verify(session).setNote("Felt strong");
    verify(session).setClientUpdatedAt(CLIENT_UPDATED_AT);
  }

  @Test
  void should_blankTheFieldsTheRequestOmits_when_replacing() {
    // given: a full replacement describes the whole session — a place the request leaves out is a
    // place the client removed, not one it declined to mention. Built directly rather than through
    // replaceRequest(...), whose own fixture fills every field in so other tests need not repeat
    // them all.
    WorkoutSession session = stored(STORED_VERSION);
    when(reconciler.reconcile(eq(SESSION), anyList(), any(), any())).thenReturn(List.of());
    when(workoutSessionRepository.saveAndFlush(session)).thenReturn(session);
    ReplaceSessionRequest request =
        new ReplaceSessionRequest(
            LocalDate.parse("2026-08-15"),
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            List.of(),
            null);

    // when
    service.replace(USER, SESSION, STORED_VERSION, request, null);

    // then
    verify(session).setPlaceId(null);
    verify(session).setStartedAt(null);
    verify(session).setCompletedAt(null);
    verify(session).setDurationSeconds(null);
    verify(session).setPerceivedEffort(null);
    verify(session).setNote(null);
  }

  @Test
  void should_defaultTheStatusToDraft_when_theReplacementOmitsIt() {
    // given: an absent status defaults to DRAFT here exactly as it does on create — the same
    // fallback, shared beneath both overloads
    WorkoutSession session = stored(STORED_VERSION);
    when(reconciler.reconcile(eq(SESSION), anyList(), any(), any())).thenReturn(List.of());
    when(workoutSessionRepository.saveAndFlush(session)).thenReturn(session);

    // when
    service.replace(USER, SESSION, STORED_VERSION, replaceRequest(List.of()), null);

    // then
    verify(session).setStatus(SessionStatus.DRAFT);
  }

  @Test
  void should_forceTheSessionsVersionUp_when_replacing() {
    // given: a replacement whose session fields are identical to the stored ones, so Hibernate has
    // nothing dirty and would raise no version on its own — the exercise list is the aggregate's,
    // and one If-Match guards it only if replacing that list spends the version the caller holds
    WorkoutSession session = stored(STORED_VERSION);
    when(reconciler.reconcile(eq(SESSION), anyList(), any(), any())).thenReturn(List.of());
    when(workoutSessionRepository.saveAndFlush(session)).thenReturn(session);

    // when
    service.replace(USER, SESSION, STORED_VERSION, replaceRequest(List.of()), null);

    // then
    verify(entityManager).lock(session, LockModeType.PESSIMISTIC_FORCE_INCREMENT);
  }

  @Test
  void should_returnWhatTheMapperBuiltFromTheFlushedSession_when_replacing() {
    // given: the version an update writes is assigned during the flush, so a response mapped from
    // the pre-flush instance would carry the version the caller already held
    WorkoutSession session = stored(STORED_VERSION);
    WorkoutSession flushed = mock(WorkoutSession.class);
    SessionExercise storedExercise = new SessionExercise();
    storedExercise.setId(FIRST);
    ExerciseSet storedSet = new ExerciseSet();
    storedSet.setId(SET_A);
    storedSet.setSessionExerciseId(FIRST);
    stubBodyweightSeedThrough();
    when(resolver.inDenseOrderWithSets(anyList())).thenReturn(List.of());
    when(reconciler.reconcile(eq(SESSION), anyList(), any(), any()))
        .thenReturn(List.of(storedExercise));
    when(exerciseSetRepository.findBySessionExerciseIdInAndDeletedAtIsNullOrderBySetIndexAsc(
            List.of(FIRST)))
        .thenReturn(List.of(storedSet));
    when(workoutSessionRepository.saveAndFlush(session)).thenReturn(flushed);
    WorkoutSessionResponse expected = minimalResponse();
    when(sessionMapper.toDetail(
            flushed, List.of(storedExercise), Map.of(FIRST, List.of(storedSet))))
        .thenReturn(expected);

    // when / then
    assertThat(service.replace(USER, SESSION, STORED_VERSION, replaceRequest(List.of()), null))
        .isSameAs(expected);
  }

  // ======================================================================================
  // patch
  // ======================================================================================

  // ---------------------------------------------------------------------- who may patch it

  @Test
  void should_refuseAnAbsentSession_when_patching() {
    // given
    when(workoutSessionRepository.findByIdAndUserIdAndDeletedAtIsNull(SESSION, USER))
        .thenReturn(Optional.empty());

    // when / then
    assertThat(catchThrowable(() -> service.patch(USER, SESSION, 0, patch(null))))
        .isInstanceOf(ResourceNotFoundException.class);
    assertNothingWritten();
  }

  // ------------------------------------------------------------------------------ If-Match

  @Test
  void should_refuseThePatch_when_theIfMatchIsStale() {
    // given
    stored(STORED_VERSION);

    // when
    Throwable thrown =
        catchThrowable(() -> service.patch(USER, SESSION, STORED_VERSION - 1, patch("Note")));

    // then
    assertThat(thrown).isInstanceOf(VersionConflictException.class);
    assertThat(((VersionConflictException) thrown).serverVersion()).isEqualTo(STORED_VERSION);
    assertNothingWritten();
  }

  @Test
  void should_refuseThePatch_when_theIfMatchIsAheadOfTheRow() {
    // given
    stored(STORED_VERSION);

    // when / then
    assertThat(
            catchThrowable(() -> service.patch(USER, SESSION, STORED_VERSION + 1, patch("Note"))))
        .isInstanceOf(VersionConflictException.class);
    assertNothingWritten();
  }

  // ----------------------------------------------------------------------- what it writes

  @Test
  void should_writeOnlyTheFieldTheRequestNames_when_patching() {
    // given: a request naming `note` and nothing else
    WorkoutSession session = stored(STORED_VERSION);
    when(workoutSessionRepository.saveAndFlush(session)).thenReturn(session);
    when(sessionExerciseRepository.findBySessionIdAndDeletedAtIsNullOrderByOrderIndexAsc(SESSION))
        .thenReturn(List.of());

    // when
    service.patch(USER, SESSION, STORED_VERSION, patch("Felt strong"));

    // then: the six fields beside it are fields the client did not mention — writing them would
    // discard data nobody asked to remove
    verify(session).setNote("Felt strong");
    verify(session, never()).setPerformedOn(any());
    verify(session, never()).setPlaceId(any());
    verify(session, never()).setStartedAt(any());
    verify(session, never()).setDurationSeconds(any());
    verify(session, never()).setPerceivedEffort(any());
    verify(session, never()).setClientUpdatedAt(any());
  }

  @Test
  void should_writeEveryFieldTheRequestNames_when_patching() {
    // given: the other end of the same rule
    WorkoutSession session = stored(STORED_VERSION);
    when(session.getUserId()).thenReturn(USER);
    when(workoutSessionRepository.saveAndFlush(session)).thenReturn(session);
    when(sessionExerciseRepository.findBySessionIdAndDeletedAtIsNullOrderByOrderIndexAsc(SESSION))
        .thenReturn(List.of());
    when(placeLinkResolver.resolve(any(UUID.class), any(UUID.class)))
        .thenAnswer(invocation -> invocation.getArgument(1));

    // when
    service.patch(
        USER,
        SESSION,
        STORED_VERSION,
        new PatchSessionRequest(
            LocalDate.parse("2026-08-16"),
            OTHER_PLACE,
            Instant.parse("2026-08-16T09:00:00Z"),
            1800,
            (short) 4,
            "Easy run",
            CLIENT_UPDATED_AT,
            null));

    // then
    verify(session).setPerformedOn(LocalDate.parse("2026-08-16"));
    verify(session).setPlaceId(OTHER_PLACE);
    verify(session).setStartedAt(Instant.parse("2026-08-16T09:00:00Z"));
    verify(session).setDurationSeconds(1800);
    verify(session).setPerceivedEffort((short) 4);
    verify(session).setNote("Easy run");
    verify(session).setClientUpdatedAt(CLIENT_UPDATED_AT);
  }

  @ParameterizedTest
  @EnumSource(PatchSessionRequest.ClearableField.class)
  void should_nullTheField_when_theRequestClearsIt(PatchSessionRequest.ClearableField field) {
    // given
    WorkoutSession session = stored(STORED_VERSION);
    when(workoutSessionRepository.saveAndFlush(session)).thenReturn(session);
    when(sessionExerciseRepository.findBySessionIdAndDeletedAtIsNullOrderByOrderIndexAsc(SESSION))
        .thenReturn(List.of());

    // when
    service.patch(
        USER,
        SESSION,
        STORED_VERSION,
        new PatchSessionRequest(null, null, null, null, null, null, null, Set.of(field)));

    // then
    switch (field) {
      case NOTE -> verify(session).setNote(null);
      case PLACE_ID -> verify(session).setPlaceId(null);
      case STARTED_AT -> verify(session).setStartedAt(null);
      case DURATION_SECONDS -> verify(session).setDurationSeconds(null);
      case PERCEIVED_EFFORT -> verify(session).setPerceivedEffort(null);
    }
    verify(session, never()).setPerformedOn(any());
    verify(session, never()).setClientUpdatedAt(any());
    verifyNoInteractions(placeLinkResolver);
  }

  @Test
  void should_writeTheValuesAndClearTheRest_when_aPatchDoesBoth() {
    // given
    WorkoutSession session = stored(STORED_VERSION);
    when(workoutSessionRepository.saveAndFlush(session)).thenReturn(session);
    when(sessionExerciseRepository.findBySessionIdAndDeletedAtIsNullOrderByOrderIndexAsc(SESSION))
        .thenReturn(List.of());

    // when
    service.patch(
        USER,
        SESSION,
        STORED_VERSION,
        new PatchSessionRequest(
            null,
            null,
            null,
            null,
            (short) 8,
            null,
            null,
            Set.of(PatchSessionRequest.ClearableField.NOTE)));

    // then
    verify(session).setPerceivedEffort((short) 8);
    verify(session).setNote(null);
    verify(session, never()).setPlaceId(any());
  }

  /**
   * Step 6 of the brief: patch cannot reach the exercise list, proved two ways. Structurally,
   * {@link PatchSessionRequest} has no {@code exercises} component at all — reflected on directly,
   * because that is the only way a test can fail if the field is ever added back. Behaviourally,
   * {@code verifyNoInteractions} on the resolver and the reconciler — the structural check alone
   * would stay green even if the service started reconciling an empty list of its own accord.
   */
  @Test
  void should_beUnableToReachTheExerciseList_when_patching() {
    // given: the structural half
    assertThat(PatchSessionRequest.class.getRecordComponents())
        .extracting(RecordComponent::getName)
        .doesNotContain("exercises");

    // and: the behavioural half
    WorkoutSession session = stored(STORED_VERSION);
    when(workoutSessionRepository.saveAndFlush(session)).thenReturn(session);
    when(sessionExerciseRepository.findBySessionIdAndDeletedAtIsNullOrderByOrderIndexAsc(SESSION))
        .thenReturn(List.of());

    // when
    service.patch(USER, SESSION, STORED_VERSION, patch("Renamed"));

    // then: the only child query a patch may run is the read that builds its response
    verify(sessionExerciseRepository)
        .findBySessionIdAndDeletedAtIsNullOrderByOrderIndexAsc(SESSION);
    verifyNoMoreInteractions(sessionExerciseRepository);
    verifyNoInteractions(resolver, reconciler, exerciseSetRepository);
  }

  @Test
  void should_notTakeALock_when_patching() {
    // given: replace forces the version because its whole effect can live in the children, which
    // leaves the session row clean. A patch cannot reach a child, so a row Hibernate finds clean
    // is a row nothing changed, and spending a version for it would 409 the next write for a
    // request that did nothing.
    WorkoutSession session = stored(STORED_VERSION);
    when(workoutSessionRepository.saveAndFlush(session)).thenReturn(session);
    when(sessionExerciseRepository.findBySessionIdAndDeletedAtIsNullOrderByOrderIndexAsc(SESSION))
        .thenReturn(List.of());

    // when
    service.patch(USER, SESSION, STORED_VERSION, patch("Renamed"));

    // then: the delta is Hibernate's own, measured against a real row in SessionPatchIT
    verifyNoInteractions(entityManager);
  }

  @Test
  void should_returnWhatTheMapperBuiltFromTheFlushedSession_when_patching() {
    // given
    WorkoutSession session = stored(STORED_VERSION);
    WorkoutSession flushed = mock(WorkoutSession.class);
    SessionExercise storedExercise = new SessionExercise();
    storedExercise.setId(FIRST);
    ExerciseSet storedSet = new ExerciseSet();
    storedSet.setId(SET_A);
    storedSet.setSessionExerciseId(FIRST);
    when(workoutSessionRepository.saveAndFlush(session)).thenReturn(flushed);
    when(sessionExerciseRepository.findBySessionIdAndDeletedAtIsNullOrderByOrderIndexAsc(SESSION))
        .thenReturn(List.of(storedExercise));
    when(exerciseSetRepository.findBySessionExerciseIdInAndDeletedAtIsNullOrderBySetIndexAsc(
            List.of(FIRST)))
        .thenReturn(List.of(storedSet));
    WorkoutSessionResponse expected = minimalResponse();
    when(sessionMapper.toDetail(
            flushed, List.of(storedExercise), Map.of(FIRST, List.of(storedSet))))
        .thenReturn(expected);

    // when / then
    assertThat(service.patch(USER, SESSION, STORED_VERSION, patch("Renamed"))).isSameAs(expected);
  }

  // ======================================================================================
  // complete
  // ======================================================================================

  // -------------------------------------------------------------------- who may complete it

  @Test
  void should_refuseAnAbsentSession_when_completing() {
    // given
    when(workoutSessionRepository.findByIdAndUserIdAndDeletedAtIsNull(SESSION, USER))
        .thenReturn(Optional.empty());

    // when
    Throwable thrown =
        catchThrowable(() -> service.complete(USER, SESSION, 0, new CompleteSessionRequest(null)));

    // then
    assertThat(thrown).isInstanceOf(ResourceNotFoundException.class);
    assertNothingWritten();
  }

  // ------------------------------------------------------------------------------ If-Match

  @Test
  void should_refuseTheCompletion_when_theIfMatchIsStale() {
    // given: requireVersion runs before SessionStateMachine.complete even looks at status
    stored(STORED_VERSION);

    // when
    Throwable thrown =
        catchThrowable(
            () ->
                service.complete(
                    USER, SESSION, STORED_VERSION - 1, new CompleteSessionRequest(null)));

    // then
    assertThat(thrown).isInstanceOf(VersionConflictException.class);
    assertNothingWritten();
  }

  @Test
  void should_refuseTheCompletion_when_theIfMatchIsAheadOfTheRow() {
    // given
    stored(STORED_VERSION);

    // when / then
    assertThat(
            catchThrowable(
                () ->
                    service.complete(
                        USER, SESSION, STORED_VERSION + 1, new CompleteSessionRequest(null))))
        .isInstanceOf(VersionConflictException.class);
    assertNothingWritten();
  }

  // --------------------------------------------------------------------------- the transition

  @Test
  void should_completeADraftSession() {
    // given
    WorkoutSession session = stored(STORED_VERSION);
    when(session.getStatus()).thenReturn(SessionStatus.DRAFT);
    when(workoutSessionRepository.saveAndFlush(session)).thenReturn(session);
    when(sessionExerciseRepository.findBySessionIdAndDeletedAtIsNullOrderByOrderIndexAsc(SESSION))
        .thenReturn(List.of());

    // when
    service.complete(USER, SESSION, STORED_VERSION, new CompleteSessionRequest((short) 6));

    // then: completedAt comes from the injected Clock, not the request
    verify(session).setStatus(SessionStatus.COMPLETED);
    verify(session).setCompletedAt(NOW);
    verify(session).setPerceivedEffort((short) 6);
  }

  @Test
  void should_notTakeALock_when_completing() {
    // given: like patch, this transition cannot reach a child, so Hibernate's own dirty check
    // bumps @Version without forcing one — the identical reasoning
    // should_notTakeALock_when_patching
    // pins for patch
    WorkoutSession session = stored(STORED_VERSION);
    when(session.getStatus()).thenReturn(SessionStatus.DRAFT);
    when(workoutSessionRepository.saveAndFlush(session)).thenReturn(session);
    when(sessionExerciseRepository.findBySessionIdAndDeletedAtIsNullOrderByOrderIndexAsc(SESSION))
        .thenReturn(List.of());

    // when
    service.complete(USER, SESSION, STORED_VERSION, new CompleteSessionRequest(null));

    // then
    verifyNoInteractions(entityManager);
  }

  @Test
  void should_refuseWith422_when_completingAnAlreadyCompletedSession() {
    // given: a silent no-op would discard the instant the session actually completed at
    WorkoutSession session = stored(STORED_VERSION);
    when(session.getStatus()).thenReturn(SessionStatus.COMPLETED);

    // when
    Throwable thrown =
        catchThrowable(
            () ->
                service.complete(USER, SESSION, STORED_VERSION, new CompleteSessionRequest(null)));

    // then
    assertThat(thrown).isInstanceOf(BusinessRuleException.class);
    verify(workoutSessionRepository, never()).saveAndFlush(any());
  }

  @Test
  void should_notTouchTheExerciseList_when_completing() {
    // given: CompleteSessionRequest carries no exercises field at all — the verifyNoInteractions
    // checks below are the behavioural half; they red only if the service is changed to use the
    // resolver or the reconciler here, not merely if the field is re-added
    WorkoutSession session = stored(STORED_VERSION);
    when(session.getStatus()).thenReturn(SessionStatus.DRAFT);
    when(workoutSessionRepository.saveAndFlush(session)).thenReturn(session);
    when(sessionExerciseRepository.findBySessionIdAndDeletedAtIsNullOrderByOrderIndexAsc(SESSION))
        .thenReturn(List.of());

    // when
    service.complete(USER, SESSION, STORED_VERSION, new CompleteSessionRequest(null));

    // then: the only child query complete may run is the read that builds its response
    verify(sessionExerciseRepository)
        .findBySessionIdAndDeletedAtIsNullOrderByOrderIndexAsc(SESSION);
    verifyNoMoreInteractions(sessionExerciseRepository);
    verifyNoInteractions(resolver, reconciler, exerciseSetRepository);
  }

  @Test
  void should_returnWhatTheMapperBuiltFromTheFlushedSession_when_completing() {
    // given
    WorkoutSession session = stored(STORED_VERSION);
    when(session.getStatus()).thenReturn(SessionStatus.DRAFT);
    WorkoutSession flushed = mock(WorkoutSession.class);
    SessionExercise storedExercise = new SessionExercise();
    storedExercise.setId(FIRST);
    ExerciseSet storedSet = new ExerciseSet();
    storedSet.setId(SET_A);
    storedSet.setSessionExerciseId(FIRST);
    when(workoutSessionRepository.saveAndFlush(session)).thenReturn(flushed);
    when(sessionExerciseRepository.findBySessionIdAndDeletedAtIsNullOrderByOrderIndexAsc(SESSION))
        .thenReturn(List.of(storedExercise));
    when(exerciseSetRepository.findBySessionExerciseIdInAndDeletedAtIsNullOrderBySetIndexAsc(
            List.of(FIRST)))
        .thenReturn(List.of(storedSet));
    WorkoutSessionResponse expected = minimalResponse();
    when(sessionMapper.toDetail(
            flushed, List.of(storedExercise), Map.of(FIRST, List.of(storedSet))))
        .thenReturn(expected);

    // when / then
    assertThat(service.complete(USER, SESSION, STORED_VERSION, new CompleteSessionRequest(null)))
        .isSameAs(expected);
  }

  // ======================================================================================
  // reopen
  // ======================================================================================

  // ---------------------------------------------------------------------- who may reopen it

  @Test
  void should_refuseAnAbsentSession_when_reopening() {
    // given
    when(workoutSessionRepository.findByIdAndUserIdAndDeletedAtIsNull(SESSION, USER))
        .thenReturn(Optional.empty());

    // when / then
    assertThat(catchThrowable(() -> service.reopen(USER, SESSION, 0)))
        .isInstanceOf(ResourceNotFoundException.class);
    assertNothingWritten();
  }

  // ------------------------------------------------------------------------------ If-Match

  @Test
  void should_refuseTheReopen_when_theIfMatchIsStale() {
    // given
    stored(STORED_VERSION);

    // when / then
    assertThat(catchThrowable(() -> service.reopen(USER, SESSION, STORED_VERSION - 1)))
        .isInstanceOf(VersionConflictException.class);
    assertNothingWritten();
  }

  @Test
  void should_refuseTheReopen_when_theIfMatchIsAheadOfTheRow() {
    // given
    stored(STORED_VERSION);

    // when / then
    assertThat(catchThrowable(() -> service.reopen(USER, SESSION, STORED_VERSION + 1)))
        .isInstanceOf(VersionConflictException.class);
    assertNothingWritten();
  }

  // --------------------------------------------------------------------------- the transition

  @Test
  void should_reopenACompletedSessionWithinTheWindow() {
    // given: BR-03 — completed one hour ago, well inside the 48-hour window
    WorkoutSession session = stored(STORED_VERSION);
    when(session.getStatus()).thenReturn(SessionStatus.COMPLETED);
    when(session.getCompletedAt()).thenReturn(NOW.minus(Duration.ofHours(1)));
    when(workoutSessionRepository.saveAndFlush(session)).thenReturn(session);
    when(sessionExerciseRepository.findBySessionIdAndDeletedAtIsNullOrderByOrderIndexAsc(SESSION))
        .thenReturn(List.of());

    // when
    service.reopen(USER, SESSION, STORED_VERSION);

    // then
    verify(session).setStatus(SessionStatus.DRAFT);
    verify(session).setCompletedAt(null);
  }

  @Test
  void should_notTakeALock_when_reopening() {
    // given: like patch and complete, this transition cannot reach a child, so Hibernate's own
    // dirty check bumps @Version without forcing one
    WorkoutSession session = stored(STORED_VERSION);
    when(session.getStatus()).thenReturn(SessionStatus.COMPLETED);
    when(session.getCompletedAt()).thenReturn(NOW.minus(Duration.ofHours(1)));
    when(workoutSessionRepository.saveAndFlush(session)).thenReturn(session);
    when(sessionExerciseRepository.findBySessionIdAndDeletedAtIsNullOrderByOrderIndexAsc(SESSION))
        .thenReturn(List.of());

    // when
    service.reopen(USER, SESSION, STORED_VERSION);

    // then
    verifyNoInteractions(entityManager);
  }

  @Test
  void should_refuseWith422_when_reopeningADraftSession() {
    // given
    WorkoutSession session = stored(STORED_VERSION);
    when(session.getStatus()).thenReturn(SessionStatus.DRAFT);

    // when / then
    assertThat(catchThrowable(() -> service.reopen(USER, SESSION, STORED_VERSION)))
        .isInstanceOf(BusinessRuleException.class);
    verify(workoutSessionRepository, never()).saveAndFlush(any());
  }

  @Test
  void should_refuseWith422_when_theReopenWindowHasElapsed() {
    // given: completed 48h01m ago — one minute past BR-03's window
    WorkoutSession session = stored(STORED_VERSION);
    when(session.getStatus()).thenReturn(SessionStatus.COMPLETED);
    when(session.getCompletedAt()).thenReturn(NOW.minus(Duration.ofHours(48).plusMinutes(1)));

    // when / then
    assertThat(catchThrowable(() -> service.reopen(USER, SESSION, STORED_VERSION)))
        .isInstanceOf(BusinessRuleException.class);
    verify(workoutSessionRepository, never()).saveAndFlush(any());
  }

  @Test
  void should_notTouchTheExerciseList_when_reopening() {
    // given: reopen takes no body at all, so there is no field to add back — this is still
    // asserted behaviourally, the same shape as the completing case above
    WorkoutSession session = stored(STORED_VERSION);
    when(session.getStatus()).thenReturn(SessionStatus.COMPLETED);
    when(session.getCompletedAt()).thenReturn(NOW.minus(Duration.ofHours(1)));
    when(workoutSessionRepository.saveAndFlush(session)).thenReturn(session);
    when(sessionExerciseRepository.findBySessionIdAndDeletedAtIsNullOrderByOrderIndexAsc(SESSION))
        .thenReturn(List.of());

    // when
    service.reopen(USER, SESSION, STORED_VERSION);

    // then: the only child query reopen may run is the read that builds its response
    verify(sessionExerciseRepository)
        .findBySessionIdAndDeletedAtIsNullOrderByOrderIndexAsc(SESSION);
    verifyNoMoreInteractions(sessionExerciseRepository);
    verifyNoInteractions(resolver, reconciler, exerciseSetRepository);
  }

  @Test
  void should_returnWhatTheMapperBuiltFromTheFlushedSession_when_reopening() {
    // given
    WorkoutSession session = stored(STORED_VERSION);
    when(session.getStatus()).thenReturn(SessionStatus.COMPLETED);
    when(session.getCompletedAt()).thenReturn(NOW.minus(Duration.ofHours(1)));
    WorkoutSession flushed = mock(WorkoutSession.class);
    SessionExercise storedExercise = new SessionExercise();
    storedExercise.setId(FIRST);
    ExerciseSet storedSet = new ExerciseSet();
    storedSet.setId(SET_A);
    storedSet.setSessionExerciseId(FIRST);
    when(workoutSessionRepository.saveAndFlush(session)).thenReturn(flushed);
    when(sessionExerciseRepository.findBySessionIdAndDeletedAtIsNullOrderByOrderIndexAsc(SESSION))
        .thenReturn(List.of(storedExercise));
    when(exerciseSetRepository.findBySessionExerciseIdInAndDeletedAtIsNullOrderBySetIndexAsc(
            List.of(FIRST)))
        .thenReturn(List.of(storedSet));
    WorkoutSessionResponse expected = minimalResponse();
    when(sessionMapper.toDetail(
            flushed, List.of(storedExercise), Map.of(FIRST, List.of(storedSet))))
        .thenReturn(expected);

    // when / then
    assertThat(service.reopen(USER, SESSION, STORED_VERSION)).isSameAs(expected);
  }

  // ======================================================================================
  // the deferred task-7 test: create and replace apply the identical entry rules
  // ======================================================================================

  /**
   * Deferred from task 7 — see that task's brief and ruling 4 of task 10's — because {@code
   * replace} did not exist yet. One rule set is asserted here, not two routes checked separately:
   * {@link #assertAppliesTheFixedRuleChain} runs the identical InOrder proof against both an
   * invocation of {@code create} and one of {@code replace}, and the second half of this test pins
   * BR-02's position ahead of the exercise rules on both routes too — the review finding task 10's
   * own brief carries forward from task 7, that BR-02 running first on {@code create} but untested
   * on {@code replace} would let the two routes drift apart one rule higher than the chain {@code
   * WorkoutSessionServiceCreateTest} already pins.
   */
  @Test
  void should_applyTheSameEntryRules_when_creatingAsWhenReplacing() {
    // given: one exercise carrying one set is enough to exercise both levels' chains in one call
    stored(STORED_VERSION);
    ExerciseSetFields setField = setEntry(SET_A, (short) 0);
    SessionExerciseFields exerciseEntry = entry(FIRST, SQUAT, null, (short) 0, List.of(setField));
    List<SessionExerciseFields> entries = List.of(exerciseEntry);

    // when / then: requireIdentified, requireDistinctIds, requireVisible, then the exercise- and
    // set-level dense order joined in one call — whichever route the entries arrived on
    assertAppliesTheFixedRuleChain(
        entries, () -> service.create(USER, createRequest(entries), null));
    assertAppliesTheFixedRuleChain(
        entries,
        () -> service.replace(USER, SESSION, STORED_VERSION, replaceRequest(entries), null));

    // and: BR-02 outranks every exercise rule on both routes — a payload failing both must fail as
    // BR-02 and never reach SessionPayloadRules at all
    List<SessionExerciseFields> malformed = List.of(entry(FIRST, null, null, (short) 0, List.of()));
    assertThat(
            catchThrowable(
                () ->
                    service.create(
                        USER,
                        new CreateSessionRequest(
                            SESSION,
                            LocalDate.parse("2026-08-15"),
                            PLACE,
                            SessionStatus.COMPLETED,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null,
                            CLIENT_UPDATED_AT,
                            malformed),
                        null)))
        .isInstanceOf(BusinessRuleException.class);
    assertThat(
            catchThrowable(
                () ->
                    service.replace(
                        USER,
                        SESSION,
                        STORED_VERSION,
                        new ReplaceSessionRequest(
                            LocalDate.parse("2026-08-15"),
                            PLACE,
                            SessionStatus.COMPLETED,
                            null,
                            null,
                            null,
                            null,
                            null,
                            CLIENT_UPDATED_AT,
                            malformed,
                            null),
                        null)))
        .isInstanceOf(BusinessRuleException.class);
  }

  private void assertAppliesTheFixedRuleChain(
      List<SessionExerciseFields> entries, Runnable invocation) {
    clearInvocations(workoutSessionRepository, resolver, reconciler);
    when(workoutSessionRepository.saveAndFlush(any(WorkoutSession.class)))
        .thenAnswer(call -> call.getArgument(0));
    stubBodyweightSeedThrough();
    when(resolver.inDenseOrderWithSets(entries)).thenReturn(entries);
    when(reconciler.reconcile(eq(SESSION), anyList(), any(), any())).thenReturn(List.of());

    try (MockedStatic<SessionPayloadRules> rules = mockStatic(SessionPayloadRules.class)) {
      invocation.run();

      InOrder ordered = inOrder(resolver, SessionPayloadRules.class);
      ordered.verify(rules, () -> SessionPayloadRules.requireIdentified(entries));
      ordered.verify(rules, () -> SessionPayloadRules.requireDistinctIds(entries));
      ordered.verify(resolver).resolveVisible(USER, entries, true);
      ordered.verify(resolver).withSeededBodyweight(USER, entries);
      ordered.verify(resolver).withSeededKind(USER, entries);
      ordered.verify(resolver).inDenseOrderWithSets(entries);
    }
  }

  /**
   * The catalogue's bodyweight seed passes the list through untouched. The seed itself is {@code
   * SessionExerciseResolverBodyweightTest}'s and {@code SessionBodyweightSeedIT}'s; here it only
   * has to not swallow the entries this class then asserts on.
   */
  private void stubBodyweightSeedThrough() {
    when(resolver.withSeededBodyweight(eq(USER), anyList()))
        .thenAnswer(call -> call.getArgument(1));
    when(resolver.withSeededKind(eq(USER), anyList())).thenAnswer(call -> call.getArgument(1));
  }

  // ------------------------------------------------------------------------------- fixtures

  /** A session of the caller's own at a known version, already found by the repository. */
  private WorkoutSession stored(int version) {
    WorkoutSession session = mock(WorkoutSession.class);
    when(session.getVersion()).thenReturn(version);
    when(workoutSessionRepository.findByIdAndUserIdAndDeletedAtIsNull(SESSION, USER))
        .thenReturn(Optional.of(session));
    return session;
  }

  private void assertNothingWritten() {
    verify(workoutSessionRepository, never()).saveAndFlush(any());
    verifyNoInteractions(
        sessionExerciseRepository, exerciseSetRepository, reconciler, entityManager);
  }

  private static WorkoutSessionResponse minimalResponse() {
    return new WorkoutSessionResponse(
        SESSION,
        null,
        LocalDate.parse("2026-08-15"),
        PLACE,
        SessionStatus.DRAFT,
        null,
        null,
        null,
        null,
        null,
        STORED_VERSION + 1,
        null,
        List.of(),
        null);
  }

  private static CreateSessionRequest createRequest(List<SessionExerciseFields> exercises) {
    return new CreateSessionRequest(
        SESSION,
        LocalDate.parse("2026-08-15"),
        PLACE,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        CLIENT_UPDATED_AT,
        exercises);
  }

  private static ReplaceSessionRequest replaceRequest(List<SessionExerciseFields> exercises) {
    return new ReplaceSessionRequest(
        LocalDate.parse("2026-08-15"),
        PLACE,
        null,
        null,
        null,
        null,
        null,
        null,
        CLIENT_UPDATED_AT,
        exercises,
        null);
  }

  private static PatchSessionRequest patch(String note) {
    return new PatchSessionRequest(null, null, null, null, null, note, null, null);
  }

  private static SessionExerciseFields entry(
      UUID id, UUID exerciseId, String customName, Short orderIndex, List<ExerciseSetFields> sets) {
    return new SessionExerciseFields(
        id,
        exerciseId,
        customName,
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

  private static ExerciseSetFields setEntry(UUID id, Short setIndex) {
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
