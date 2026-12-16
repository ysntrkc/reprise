package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import com.reprise.exception.BusinessRuleException;
import com.reprise.exception.DuplicateResourceException;
import com.reprise.exception.FieldViolationException;
import com.reprise.exception.InvalidRequestException;
import com.reprise.place.PlaceLinkResolver;
import com.reprise.session.dto.request.CreateSessionRequest;
import com.reprise.session.dto.request.ExerciseSetFields;
import com.reprise.session.dto.request.SessionExerciseFields;
import com.reprise.session.dto.response.WorkoutSessionResponse;

/**
 * {@code WorkoutSessionService.create}, with every repository, the resolver, the reconciler and the
 * mapper mocked.
 *
 * <p>The resolver and the reconciler are mocked on purpose, exactly as {@code
 * RoutineServiceCreateTest} mocks {@code RoutineExerciseResolver}: their own rules are pinned by
 * {@code SessionExerciseResolverTest}, {@code SessionExerciseReconcilerTest} and {@code
 * SessionExerciseReconcilerIT}, and what is left here is whether {@code create} calls them, with
 * the right arguments, in the right order, before anything is written. {@link SessionPayloadRules}
 * is static and carries no injected collaborator, so its own two rules are verified through {@link
 * MockedStatic} in the one test that proves the fixed rule order, and everywhere else through their
 * effect — a malformed or duplicate-id payload writes nothing.
 */
@ExtendWith(MockitoExtension.class)
class WorkoutSessionServiceCreateTest {

  private static final UUID USER = UUID.fromString("018f2c00-0000-7000-8000-0000000000aa");
  private static final UUID SESSION = UUID.fromString("018f2c00-0000-7000-8000-0000000000d1");
  private static final UUID PLACE = UUID.fromString("018f2c00-0000-7000-8000-0000000000f1");
  private static final UUID SQUAT = UUID.fromString("018f2c00-0000-7000-8000-0000000000b1");
  private static final UUID BENCH = UUID.fromString("018f2c00-0000-7000-8000-0000000000b2");

  /** Child ids in ascending order, so an assertion on stored order is unambiguous. */
  private static final UUID FIRST = UUID.fromString("018f2c00-0000-7000-8000-0000000000c1");

  private static final UUID SECOND = UUID.fromString("018f2c00-0000-7000-8000-0000000000c2");
  private static final UUID THIRD = UUID.fromString("018f2c00-0000-7000-8000-0000000000c3");
  private static final UUID SET_A = UUID.fromString("018f2c00-0000-7000-8000-0000000000e1");
  private static final UUID SET_B = UUID.fromString("018f2c00-0000-7000-8000-0000000000e2");

  private static final Instant CLIENT_UPDATED_AT = Instant.parse("2026-08-14T06:30:00Z");
  private static final Instant NOW = Instant.parse("2026-08-15T10:15:00Z");

  @Mock private WorkoutSessionRepository workoutSessionRepository;
  @Mock private SessionExerciseRepository sessionExerciseRepository;
  @Mock private ExerciseSetRepository exerciseSetRepository;
  @Mock private SessionExerciseResolver resolver;
  @Mock private SessionExerciseReconciler reconciler;
  @Mock private SessionMapper sessionMapper;
  @Mock private EntityManager entityManager;
  @Mock private LastValuesReader lastValuesReader;
  @Mock private SessionFromRoutineDrafter sessionFromRoutineDrafter;

  /** Never invoked here: this class exercises only {@code create}. */
  @Mock private SessionReplaceWriter sessionReplaceWriter;

  @Mock private SessionRoutineLinkResolver sessionRoutineLinkResolver;
  @Mock private ExportRowRepository exportRowRepository;
  @Mock private PlaceLinkResolver placeLinkResolver;

  private WorkoutSessionService service;

  @Captor private ArgumentCaptor<List<SessionExerciseFields>> entriesCaptor;
  @Captor private ArgumentCaptor<WorkoutSession> sessionCaptor;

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

  // ------------------------------------------------------------------ BR-01 / distinct ids

  @Test
  void should_refuseTheEntry_when_itCarriesNeitherAReferenceNorAName() {
    // given: BR-01 — an entry must identify its exercise somehow.
    // chk_session_exercises_identity is the backstop; without the service answering first, the
    // client gets a 409 for a payload fault it could have been told about with a 400.
    CreateSessionRequest request = request(List.of(entry(FIRST, null, null, (short) 0, List.of())));

    // when
    Throwable thrown = catchThrowable(() -> service.create(USER, request, null));

    // then: a 400 naming the offending index, and nothing written
    assertThat(thrown)
        .isInstanceOf(FieldViolationException.class)
        .hasMessageContaining("exercises[0]");
    verifyNoInteractions(workoutSessionRepository, reconciler, resolver);
  }

  @Test
  void should_refuseThePayload_when_twoEntriesShareAChildId() {
    // given: the same child id twice — without this guard the two entries mint the same primary
    // key and the second insert's persist() collides with the identity the first already claims
    CreateSessionRequest request =
        request(
            List.of(
                entry(FIRST, SQUAT, null, (short) 0, List.of()),
                entry(FIRST, BENCH, null, (short) 1, List.of())));

    // when
    Throwable thrown = catchThrowable(() -> service.create(USER, request, null));

    // then
    assertThat(thrown).isInstanceOf(InvalidRequestException.class);
    assertThat(fieldsOf(thrown)).containsExactly("exercises[1].id");
    verifyNoInteractions(workoutSessionRepository, reconciler, resolver);
  }

  // ---------------------------------------------------------------------- BR-02

  @Test
  void should_refuseWith422_when_theStatusIsCompletedButCompletedAtIsMissing() {
    // given: chk_sessions_completed would otherwise answer this with a 409 instead of a
    // client-facing 422
    CreateSessionRequest request =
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
            List.of());

    // when
    Throwable thrown = catchThrowable(() -> service.create(USER, request, null));

    // then: a business-rule violation, not a malformed request — 422, not 400 — and nothing
    // written
    assertThat(thrown).isInstanceOf(BusinessRuleException.class);
    verifyNoInteractions(workoutSessionRepository, reconciler, resolver);
  }

  // -------------------------------------------------------------------- visibility

  @Test
  void should_resolveVisibilityBeforeItWritesAnything_when_creating() {
    // given
    List<SessionExerciseFields> entries = List.of(entry(FIRST, SQUAT, null, (short) 0, List.of()));
    stubWriteThrough(entries);

    // when
    service.create(USER, request(entries), null);

    // then: the caller's own id and the entries as sent, before either table is touched
    InOrder ordered = inOrder(resolver, workoutSessionRepository, reconciler);
    ordered.verify(resolver).resolveVisible(USER, entries, true);
    ordered.verify(workoutSessionRepository).saveAndFlush(any(WorkoutSession.class));
    ordered.verify(reconciler).reconcile(eq(SESSION), anyList(), any(), any());
  }

  // ----------------------------------------------------------- the fixed rule order

  @Test
  void should_runTheExerciseAndSetLevelRulesInFixedOrder_when_creating() {
    // given: one exercise carrying one set is enough to exercise both levels' chains in one call
    ExerciseSetFields setField = setEntry(SET_A, (short) 0);
    SessionExerciseFields exerciseEntry = entry(FIRST, SQUAT, null, (short) 0, List.of(setField));
    List<SessionExerciseFields> entries = List.of(exerciseEntry);
    when(workoutSessionRepository.saveAndFlush(any(WorkoutSession.class)))
        .thenAnswer(call -> call.getArgument(0));
    stubBodyweightSeedThrough();
    when(resolver.inDenseOrderWithSets(entries)).thenReturn(entries);

    try (MockedStatic<SessionPayloadRules> rules = mockStatic(SessionPayloadRules.class)) {
      // when
      service.create(USER, request(entries), null);

      // then: requireIdentified, then requireDistinctIds — both static and both over the raw
      // entries — then the resolver's own chain: visibility, then the exercise- and set-level
      // dense order joined in one call. Nothing else runs at the set level: ExerciseSetFields has
      // no exercise reference for a requireIdentified or requireVisible equivalent to read.
      InOrder ordered = inOrder(resolver, SessionPayloadRules.class);
      ordered.verify(rules, () -> SessionPayloadRules.requireIdentified(entries));
      ordered.verify(rules, () -> SessionPayloadRules.requireDistinctIds(entries));
      ordered.verify(resolver).resolveVisible(USER, entries, true);
      ordered.verify(resolver).withSeededBodyweight(USER, entries);
      ordered.verify(resolver).withSeededKind(USER, entries);
      ordered.verify(resolver).inDenseOrderWithSets(entries);
    }
  }

  // ------------------------------------------------------------------------ the write

  @Test
  void should_storeTheSessionAsTheCallersOwn_when_creating() {
    // given
    stubWriteThrough(List.of());
    when(placeLinkResolver.resolve(any(UUID.class), any(UUID.class)))
        .thenAnswer(invocation -> invocation.getArgument(1));

    // when
    service.create(USER, request(List.of()), null);

    // then: the client's id survives the boundary, the owner is the caller and never the payload
    verify(workoutSessionRepository).saveAndFlush(sessionCaptor.capture());
    WorkoutSession session = sessionCaptor.getValue();
    assertThat(session.getId()).isEqualTo(SESSION);
    assertThat(session.getUserId()).isEqualTo(USER);
    assertThat(session.getPerformedOn()).isEqualTo(LocalDate.parse("2026-08-15"));
    assertThat(session.getPlaceId()).isEqualTo(PLACE);
    assertThat(session.getClientUpdatedAt()).isEqualTo(CLIENT_UPDATED_AT);
  }

  @Test
  void should_defaultTheStatusToDraft_when_theRequestOmitsIt() {
    // given: status is null on the request built by request(...) below — DRAFT is the column's
    // own default, and Hibernate names every mapped column in the INSERT, so nothing but this
    // fallback would reach it
    stubWriteThrough(List.of());

    // when
    service.create(USER, request(List.of()), null);

    // then
    verify(workoutSessionRepository).saveAndFlush(sessionCaptor.capture());
    assertThat(sessionCaptor.getValue().getStatus()).isEqualTo(SessionStatus.DRAFT);
  }

  @Test
  void should_passTheDenseEntriesWithTheirSets_when_creatingTwoExercises() {
    // given: two exercises, each carrying one set — the reconciler is the aggregate's own writer,
    // so proving create() hands it the right payload is proving the session and its children are
    // written
    SessionExerciseFields squat =
        entry(FIRST, SQUAT, null, (short) 0, List.of(setEntry(SET_A, (short) 0)));
    SessionExerciseFields bench =
        entry(SECOND, BENCH, null, (short) 1, List.of(setEntry(SET_B, (short) 0)));
    List<SessionExerciseFields> entries = List.of(squat, bench);
    stubWriteThrough(entries);

    // when
    service.create(USER, request(entries), null);

    // then
    verify(reconciler).reconcile(eq(SESSION), entriesCaptor.capture(), eq(NOW), any());
    assertThat(entriesCaptor.getValue())
        .extracting(SessionExerciseFields::id, SessionExerciseFields::exerciseId)
        .containsExactly(tuple(FIRST, SQUAT), tuple(SECOND, BENCH));
    assertThat(entriesCaptor.getValue().get(0).sets())
        .extracting(ExerciseSetFields::id)
        .containsExactly(SET_A);
    assertThat(entriesCaptor.getValue().get(1).sets())
        .extracting(ExerciseSetFields::id)
        .containsExactly(SET_B);
  }

  @Test
  void should_writeTheChildrenInTheDenseOrderTheResolverReturned_when_creating() {
    // given: the client's numbers express relative order only. The resolver renumbers; the
    // service must hand the reconciler what it returned, in that order, rather than the order the
    // payload arrived in.
    List<SessionExerciseFields> sent =
        List.of(
            entry(THIRD, SQUAT, null, (short) 200, List.of()),
            entry(FIRST, BENCH, null, (short) 5, List.of()));
    List<SessionExerciseFields> dense =
        List.of(
            entry(FIRST, BENCH, null, (short) 0, List.of()),
            entry(THIRD, SQUAT, null, (short) 1, List.of()));
    when(workoutSessionRepository.saveAndFlush(any(WorkoutSession.class)))
        .thenAnswer(call -> call.getArgument(0));
    stubBodyweightSeedThrough();
    when(resolver.inDenseOrderWithSets(sent)).thenReturn(dense);
    when(reconciler.reconcile(eq(SESSION), anyList(), any(), any())).thenReturn(List.of());

    // when
    service.create(USER, request(sent), null);

    // then
    verify(reconciler).reconcile(eq(SESSION), entriesCaptor.capture(), eq(NOW), any());
    assertThat(entriesCaptor.getValue())
        .extracting(SessionExerciseFields::id, SessionExerciseFields::orderIndex)
        .containsExactly(tuple(FIRST, (short) 0), tuple(THIRD, (short) 1));
  }

  // ------------------------------------------------------------------------- the response

  @Test
  void should_returnWhatTheMapperProducedFromTheStoredSets_when_creating() {
    // given: the reconciler's own return carries no sets — reconcile() answers only the exercise
    // level — so create() must load them itself before handing both to the mapper. The response
    // is exactly what the mapper built: a WorkoutSessionResponse, never the entities this method
    // touches along the way.
    List<SessionExerciseFields> entries = List.of(entry(FIRST, SQUAT, null, (short) 0, List.of()));
    when(workoutSessionRepository.saveAndFlush(any(WorkoutSession.class)))
        .thenAnswer(call -> call.getArgument(0));
    stubBodyweightSeedThrough();
    when(resolver.inDenseOrderWithSets(entries)).thenReturn(entries);
    SessionExercise storedExercise = new SessionExercise();
    storedExercise.setId(FIRST);
    ExerciseSet storedSet = new ExerciseSet();
    storedSet.setId(SET_A);
    storedSet.setSessionExerciseId(FIRST);
    when(reconciler.reconcile(eq(SESSION), anyList(), any(), any()))
        .thenReturn(List.of(storedExercise));
    when(exerciseSetRepository.findBySessionExerciseIdInAndDeletedAtIsNullOrderBySetIndexAsc(
            List.of(FIRST)))
        .thenReturn(List.of(storedSet));
    WorkoutSessionResponse expected =
        new WorkoutSessionResponse(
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
            0,
            null,
            List.of(),
            null);
    when(sessionMapper.toDetail(
            any(WorkoutSession.class),
            eq(List.of(storedExercise)),
            eq(Map.of(FIRST, List.of(storedSet)))))
        .thenReturn(expected);

    // when / then
    assertThat(service.create(USER, request(entries), null)).isSameAs(expected);
  }

  @Test
  void should_notQueryForSets_when_theReconcilerReturnsNoExercises() {
    // given: a brand-new session with no exercises at all is legal — the client fills it in later
    stubWriteThrough(List.of());

    // when
    service.create(USER, request(List.of()), null);

    // then: no round trip for a session with no children to load sets for
    verifyNoInteractions(exerciseSetRepository);
  }

  // ------------------------------------------------------------------- duplicate id

  @Test
  void should_reportADuplicate_when_thePrimaryKeyRefusesTheInsert() {
    // given: no SELECT first — two concurrent creates would both pass a check-then-act and one of
    // them still meets the key
    when(workoutSessionRepository.saveAndFlush(any(WorkoutSession.class)))
        .thenThrow(violationOf("workout_sessions_pkey"));

    // when / then
    assertThat(catchThrowable(() -> service.create(USER, request(List.of()), null)))
        .isInstanceOf(DuplicateResourceException.class);
  }

  @Test
  void should_rethrowUnchanged_when_someOtherConstraintRefusesTheInsert() {
    // given: a broken foreign key is not a duplicate id. Answering "a session with that id already
    // exists" to it would be a lie that reads like a diagnosis.
    when(workoutSessionRepository.saveAndFlush(any(WorkoutSession.class)))
        .thenThrow(violationOf("fk_sessions_user"));

    // when / then
    assertThat(catchThrowable(() -> service.create(USER, request(List.of()), null)))
        .isInstanceOf(DataIntegrityViolationException.class)
        .isNotInstanceOf(DuplicateResourceException.class);
  }

  // ------------------------------------------------------------------------ fixtures

  private void stubWriteThrough(List<SessionExerciseFields> entries) {
    when(workoutSessionRepository.saveAndFlush(any(WorkoutSession.class)))
        .thenAnswer(call -> call.getArgument(0));
    stubBodyweightSeedThrough();
    when(resolver.inDenseOrderWithSets(entries)).thenReturn(entries);
    when(reconciler.reconcile(eq(SESSION), anyList(), any(), any())).thenReturn(List.of());
  }

  /**
   * The catalogue's bodyweight seed passes the list through untouched. The seed itself is {@code
   * SessionExerciseResolverBodyweightTest}'s and {@code SessionBodyweightSeedIT}'s; here it only
   * has to not swallow the entries this class then asserts on — the same shape {@code
   * RoutineServiceCreateTest.stubBodyweightSeedThrough} uses for the other aggregate.
   */
  private void stubBodyweightSeedThrough() {
    when(resolver.withSeededBodyweight(eq(USER), anyList()))
        .thenAnswer(call -> call.getArgument(1));
    when(resolver.withSeededKind(eq(USER), anyList())).thenAnswer(call -> call.getArgument(1));
  }

  private static CreateSessionRequest request(List<SessionExerciseFields> exercises) {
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

  /** The {@code errors} array the advice serialises, read back as its field names. */
  private static List<String> fieldsOf(Throwable thrown) {
    assertThat(thrown).isInstanceOf(FieldViolationException.class);
    return ((FieldViolationException) thrown)
        .errors().stream().map(violation -> violation.get("field")).toList();
  }

  /** A constraint violation shaped the way Spring's translation of Hibernate's really is. */
  private static DataIntegrityViolationException violationOf(String constraint) {
    return new DataIntegrityViolationException(
        "could not execute statement; constraint [" + constraint + "]",
        new ConstraintViolationException(
            "could not execute statement",
            new SQLException("duplicate key value violates unique constraint", "23505"),
            constraint));
  }
}
