package com.reprise.routine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import com.reprise.exception.DuplicateResourceException;
import com.reprise.exception.FieldViolationException;
import com.reprise.exception.InvalidRequestException;
import com.reprise.place.PlaceLinkResolver;
import com.reprise.routine.dto.request.CreateRoutineRequest;
import com.reprise.routine.dto.request.RoutineExerciseFields;
import com.reprise.routine.dto.response.RoutineDetailResponse;

/**
 * {@code RoutineService.create}, with both repositories, the resolver and the mapper mocked.
 *
 * <p>The resolver is mocked on purpose even though it holds the visibility rule this write path
 * exists to apply: its own two tests own the rule's behaviour, and what is left here is whether the
 * service <em>calls</em> it, with the entries the client sent, before anything is written. BR-01
 * lives on the service rather than in the resolver for the same reason in reverse — a rule enforced
 * behind a mock could not be tested through {@code create} at all.
 */
@ExtendWith(MockitoExtension.class)
class RoutineServiceCreateTest {

  private static final UUID USER = UUID.fromString("018f2c00-0000-7000-8000-0000000000aa");
  private static final UUID ROUTINE = UUID.fromString("018f2c00-0000-7000-8000-0000000000d1");
  private static final UUID SQUAT = UUID.fromString("018f2c00-0000-7000-8000-0000000000b1");
  private static final UUID BENCH = UUID.fromString("018f2c00-0000-7000-8000-0000000000b2");

  /** Child ids in ascending order, so an assertion on stored order is unambiguous. */
  private static final UUID FIRST = UUID.fromString("018f2c00-0000-7000-8000-0000000000c1");

  private static final UUID SECOND = UUID.fromString("018f2c00-0000-7000-8000-0000000000c2");
  private static final UUID THIRD = UUID.fromString("018f2c00-0000-7000-8000-0000000000c3");
  private static final UUID FOURTH = UUID.fromString("018f2c00-0000-7000-8000-0000000000c4");
  private static final UUID FIFTH = UUID.fromString("018f2c00-0000-7000-8000-0000000000c5");
  private static final UUID PLACE = UUID.fromString("018f2c00-0000-7000-8000-0000000000e1");

  private static final Instant CLIENT_UPDATED_AT = Instant.parse("2026-08-14T06:30:00Z");

  @Mock private RoutineRepository routineRepository;
  @Mock private RoutineExerciseRepository routineExerciseRepository;
  @Mock private RoutineExerciseResolver resolver;
  @Mock private RoutineMapper routineMapper;
  @Mock private PlaceLinkResolver placeLinkResolver;

  @InjectMocks private RoutineService service;

  @Captor private ArgumentCaptor<List<RoutineExercise>> childrenCaptor;

  // ------------------------------------------------------------------ BR-01

  @Test
  void should_refuseTheEntry_when_itCarriesNeitherAReferenceNorAName() {
    // given: BR-01 — an entry must identify its exercise somehow. chk_routine_exercises_identity
    // is the backstop; without the service answering first, the client gets a 500 for a payload
    // fault it could have been told about.
    CreateRoutineRequest request =
        request(
            List.of(entry(FIRST, SQUAT, null, (short) 0), entry(SECOND, null, null, (short) 1)));

    // when
    Throwable thrown = catchThrowable(() -> service.create(USER, request, null));

    // then: a 400 naming the offending index, and nothing written
    assertThat(thrown)
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("exercises[1]");
    assertThat(fieldsOf(thrown)).containsExactly("exercises[1]");
    verifyNoInteractions(routineRepository, routineExerciseRepository);
  }

  @Test
  void should_reportEveryMalformedEntry_when_severalCarryNeitherAReferenceNorAName() {
    // given: five entries, three of them malformed. The API convention is one document with an
    // errors array; throwing on the first would cost this client three round trips to learn three
    // facts the server already held.
    CreateRoutineRequest request =
        request(
            List.of(
                entry(FIRST, SQUAT, null, (short) 0),
                entry(SECOND, null, null, (short) 1),
                entry(THIRD, null, "Sled Push", (short) 2),
                entry(FOURTH, null, null, (short) 3),
                entry(FIFTH, null, null, (short) 4)));

    // when
    Throwable thrown = catchThrowable(() -> service.create(USER, request, null));

    // then
    assertThat(fieldsOf(thrown)).containsExactly("exercises[1]", "exercises[3]", "exercises[4]");
  }

  @Test
  void should_acceptTheEntry_when_itCarriesBothAReferenceAndAName() {
    // given: BR-01 requires at least one, not exactly one — a user may reference a catalogue
    // exercise and override the name it is shown under
    RoutineExerciseFields both = entry(FIRST, SQUAT, "My Front Squat", (short) 0);
    stubWriteThrough(List.of(both));

    // when
    service.create(USER, request(List.of(both)), null);

    // then
    verify(routineExerciseRepository).saveAll(childrenCaptor.capture());
    assertThat(childrenCaptor.getValue())
        .singleElement()
        .satisfies(
            child -> {
              assertThat(child.getExerciseId()).isEqualTo(SQUAT);
              assertThat(child.getCustomName()).isEqualTo("My Front Squat");
            });
  }

  @Test
  void should_notAskAboutVisibility_when_anEntryIsMalformed() {
    // given: an entry failing BR-01 is malformed, and resolving ids costs a query. The order of
    // the two rules is what stops that query being spent on a payload already known to be bad.
    CreateRoutineRequest request =
        request(
            List.of(entry(FIRST, SQUAT, null, (short) 0), entry(SECOND, null, null, (short) 1)));

    // when
    catchThrowable(() -> service.create(USER, request, null));

    // then
    verifyNoInteractions(resolver);
  }

  // -------------------------------------------------------- duplicate ids in one payload

  @Test
  void should_refuseThePayload_when_twoEntriesShareAChildId() {
    // given: the same child id twice. Without an explicit check the two entries mint the same
    // primary key and the second insert's persist() collides with the identity the first already
    // claims in the session, before either reaches the database — replace guards this with
    // RoutineExerciseReconciler.requireDistinctIds, and create must run the identical guard for the
    // identical reason:
    // RoutineServiceReplaceTest.should_refuseThePayload_when_twoEntriesShareAChildId
    // is this test's sibling.
    CreateRoutineRequest request =
        request(
            List.of(entry(FIRST, SQUAT, null, (short) 0), entry(FIRST, BENCH, null, (short) 1)));

    // when
    Throwable thrown = catchThrowable(() -> service.create(USER, request, null));

    // then: 400 naming the repeat, and nothing written
    assertThat(thrown).isInstanceOf(InvalidRequestException.class);
    assertThat(fieldsOf(thrown)).containsExactly("exercises[1].id");
    verifyNoInteractions(routineRepository, routineExerciseRepository);
  }

  // -------------------------------------------------------- the visibility gate

  @Test
  void should_resolveVisibilityBeforeItWritesAnything_when_creating() {
    // given: fk_routine_exercises_exercise accepts any row in `exercises`, so without this call a
    // caller could plant a stranger's private exercise id in their own routine. What that costs is
    // on RoutineExerciseResolver.requireVisible, and it is NOT the exercise's name — no response
    // carries one. The rule itself is tested in RoutineExerciseResolverVisibilityTest; what is
    // tested nowhere else is that the write path invokes it, and invokes it before it writes.
    List<RoutineExerciseFields> entries = List.of(entry(FIRST, SQUAT, null, (short) 0));
    stubWriteThrough(entries);

    // when
    service.create(USER, request(entries), null);

    // then: the caller's own id and the entries as sent, before either table is touched
    InOrder ordered = inOrder(resolver, routineRepository, routineExerciseRepository);
    ordered.verify(resolver).requireVisible(USER, entries);
    ordered.verify(routineRepository).saveAndFlush(any(Routine.class));
    ordered.verify(routineExerciseRepository).saveAll(anyList());
  }

  @Test
  void should_writeNothing_when_theResolverRefusesAnExercise() {
    // given
    List<RoutineExerciseFields> entries = List.of(entry(FIRST, SQUAT, null, (short) 0));
    doThrow(new InvalidRequestException("exercises[0].exerciseId is not usable"))
        .when(resolver)
        .requireVisible(USER, entries);

    // when
    Throwable thrown = catchThrowable(() -> service.create(USER, request(entries), null));

    // then: the refusal propagates and no half-written routine is left behind
    assertThat(thrown).isInstanceOf(InvalidRequestException.class);
    verifyNoInteractions(routineRepository, routineExerciseRepository);
  }

  // ----------------------------------------------------------------- the write

  @Test
  void should_storeTheRoutineAsTheCallersOwn_when_creating() {
    // given
    stubWriteThrough(List.of());
    when(placeLinkResolver.resolve(any(UUID.class), any(UUID.class)))
        .thenAnswer(invocation -> invocation.getArgument(1));
    ArgumentCaptor<Routine> saved = ArgumentCaptor.forClass(Routine.class);

    // when
    service.create(USER, request(List.of()), null);

    // then: the client's id survives the boundary, the owner is the caller and never the payload,
    // and a new routine is active rather than archived
    verify(routineRepository).saveAndFlush(saved.capture());
    Routine routine = saved.getValue();
    assertThat(routine.getId()).isEqualTo(ROUTINE);
    assertThat(routine.getOwnerId()).isEqualTo(USER);
    assertThat(routine.getName()).isEqualTo("Push Day");
    assertThat(routine.getDescription()).isEqualTo("Chest and triceps");
    assertThat(routine.getPlaceId()).isEqualTo(PLACE);
    assertThat(routine.isArchived()).isFalse();
    assertThat(routine.getOriginRoutineId()).isNull();
  }

  @Test
  void should_storeTheClientsMutationTimeAsGiven_when_creating() {
    // given: client_updated_at is the client's own clock, not the server's. Nothing reads it until
    // the sync sub-project, and a value quietly replaced by the server's instant would resolve
    // every later conflict the wrong way round.
    stubWriteThrough(List.of());
    ArgumentCaptor<Routine> saved = ArgumentCaptor.forClass(Routine.class);

    // when
    service.create(USER, request(List.of()), null);

    // then
    verify(routineRepository).saveAndFlush(saved.capture());
    assertThat(saved.getValue().getClientUpdatedAt()).isEqualTo(CLIENT_UPDATED_AT);
  }

  @Test
  void should_writeTheChildrenInTheDenseOrderTheResolverReturned_when_creating() {
    // given: the client's numbers express relative order only. The resolver renumbers; the service
    // must store what it returned, in that order, rather than the order the payload arrived in.
    List<RoutineExerciseFields> sent =
        List.of(
            entry(THIRD, SQUAT, null, (short) 200),
            entry(FIRST, BENCH, null, (short) 5),
            entry(SECOND, null, "Sled Push", (short) 5));
    List<RoutineExerciseFields> dense =
        List.of(
            entry(FIRST, BENCH, null, (short) 0),
            entry(SECOND, null, "Sled Push", (short) 1),
            entry(THIRD, SQUAT, null, (short) 2));
    when(routineRepository.saveAndFlush(any(Routine.class)))
        .thenAnswer(call -> call.getArgument(0));
    stubBodyweightSeedThrough();
    when(resolver.inDenseOrder(sent)).thenReturn(dense);

    // when
    service.create(USER, request(sent), null);

    // then: the stored rows, not the response — the response is built by a mocked mapper here, so
    // a service that returned the right order while storing another would pass on that alone
    verify(routineExerciseRepository).saveAll(childrenCaptor.capture());
    assertThat(childrenCaptor.getValue())
        .extracting(RoutineExercise::getId, RoutineExercise::getOrderIndex)
        .containsExactly(
            tuple(FIRST, (short) 0), tuple(SECOND, (short) 1), tuple(THIRD, (short) 2));
    assertThat(childrenCaptor.getValue())
        .allSatisfy(child -> assertThat(child.getRoutineId()).isEqualTo(ROUTINE));
  }

  @Test
  void should_copyEveryTargetOntoTheChild_when_creating() {
    // given: three same-typed smallint neighbours (order_index between the two Short targets) that
    // a transposition would swap without a compiler complaint, plus the two strings beside them
    RoutineExerciseFields fields =
        new RoutineExerciseFields(
            FIRST,
            SQUAT,
            "My Front Squat",
            (short) 0,
            RoutineExerciseKind.HOLD,
            null,
            null,
            (short) 4,
            "8-10",
            (short) 90,
            null,
            null,
            null,
            null,
            "belt on the last two");
    stubWriteThrough(List.of(fields));

    // when
    service.create(USER, request(List.of(fields)), null);

    // then
    verify(routineExerciseRepository).saveAll(childrenCaptor.capture());
    RoutineExercise child = childrenCaptor.getValue().getFirst();
    assertThat(child.getKind()).isEqualTo(RoutineExerciseKind.HOLD);
    assertThat(child.getTargetSets()).isEqualTo((short) 4);
    assertThat(child.getTargetReps()).isEqualTo("8-10");
    assertThat(child.getTargetRestSeconds()).isEqualTo((short) 90);
    assertThat(child.getNote()).isEqualTo("belt on the last two");
  }

  @Test
  void should_storeStrengthAsTheKind_when_theEntryNamesNone() {
    // given: `kind` is NOT NULL with a DEFAULT the INSERT never reaches — Hibernate names every
    // mapped column, so a null here is a constraint violation rather than a defaulted row
    RoutineExerciseFields noKind =
        new RoutineExerciseFields(
            FIRST, SQUAT, null, (short) 0, null, null, null, null, null, null, null, null, null,
            null, null);
    stubWriteThrough(List.of(noKind));

    // when
    service.create(USER, request(List.of(noKind)), null);

    // then
    verify(routineExerciseRepository).saveAll(childrenCaptor.capture());
    assertThat(childrenCaptor.getValue().getFirst().getKind())
        .isEqualTo(RoutineExerciseKind.STRENGTH);
  }

  @Test
  void should_createTheRoutine_when_itCarriesNoExercisesAtAll() {
    // given: a routine with an empty list is legal — the client fills it in later
    stubWriteThrough(List.of());

    // when
    service.create(USER, request(List.of()), null);

    // then
    verify(routineRepository).saveAndFlush(any(Routine.class));
    verify(routineExerciseRepository).saveAll(childrenCaptor.capture());
    assertThat(childrenCaptor.getValue()).isEmpty();
  }

  @Test
  void should_returnWhatTheMapperProduced_when_creating() {
    // given
    RoutineDetailResponse expected =
        new RoutineDetailResponse(
            ROUTINE,
            "Push Day",
            "Chest and triceps",
            PLACE,
            false,
            null,
            0,
            CLIENT_UPDATED_AT,
            List.of(),
            null);
    stubWriteThrough(List.of());
    when(routineMapper.toDetail(any(Routine.class), anyList())).thenReturn(expected);

    // when / then
    assertThat(service.create(USER, request(List.of()), null)).isSameAs(expected);
  }

  // ------------------------------------------------------------- duplicate id

  @Test
  void should_reportADuplicate_when_thePrimaryKeyRefusesTheInsert() {
    // given: no SELECT first — two concurrent creates both pass a check-then-act and one of them
    // still meets the key
    when(routineRepository.saveAndFlush(any(Routine.class)))
        .thenThrow(violationOf("routines_pkey"));

    // when / then
    assertThat(catchThrowable(() -> service.create(USER, request(List.of()), null)))
        .isInstanceOf(DuplicateResourceException.class);
  }

  @Test
  void should_rethrowUnchanged_when_someOtherConstraintRefusesTheInsert() {
    // given: a broken foreign key is not a duplicate id. Answering "a routine with that id already
    // exists" to it would be a lie that reads like a diagnosis.
    when(routineRepository.saveAndFlush(any(Routine.class)))
        .thenThrow(violationOf("fk_routines_owner"));

    // when / then
    assertThat(catchThrowable(() -> service.create(USER, request(List.of()), null)))
        .isInstanceOf(DataIntegrityViolationException.class)
        .isNotInstanceOf(DuplicateResourceException.class);
  }

  // ------------------------------------------------------------------ fixtures

  private void stubWriteThrough(List<RoutineExerciseFields> entries) {
    when(routineRepository.saveAndFlush(any(Routine.class)))
        .thenAnswer(call -> call.getArgument(0));
    stubBodyweightSeedThrough();
    when(resolver.inDenseOrder(entries)).thenReturn(entries);
  }

  /**
   * The catalogue's bodyweight seed passes the list through untouched. The seed itself is {@code
   * RoutineExerciseResolverBodyweightTest}'s and {@code RoutineBodyweightSeedIT}'s; here it only
   * has to not swallow the entries this class then asserts on.
   */
  private void stubBodyweightSeedThrough() {
    when(resolver.withSeededBodyweight(eq(USER), anyList()))
        .thenAnswer(call -> call.getArgument(1));
    when(resolver.withSeededKind(eq(USER), anyList())).thenAnswer(call -> call.getArgument(1));
  }

  private static CreateRoutineRequest request(List<RoutineExerciseFields> exercises) {
    return new CreateRoutineRequest(
        ROUTINE, "Push Day", "Chest and triceps", PLACE, CLIENT_UPDATED_AT, exercises);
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
