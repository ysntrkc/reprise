package com.reprise.routine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.reprise.exception.ResourceNotFoundException;
import com.reprise.exception.VersionConflictException;
import com.reprise.place.PlaceLinkResolver;
import com.reprise.routine.dto.request.PatchRoutineRequest;
import com.reprise.routine.dto.response.RoutineDetailResponse;
import com.reprise.session.SessionReader;

/**
 * {@code RoutineService.patch} and {@code RoutineService.delete}, with every collaborator mocked.
 *
 * <p>The two share a gate — the routine has to be the caller's, live, and at the version the caller
 * holds — and diverge completely afterwards: a patch writes some of the routine's own fields and
 * nothing else, a delete writes a tombstone onto the routine <em>and</em> every live child. Both
 * halves of that sentence are asserted here, the second one as far as a mock can carry it: the
 * cascade's own loop belongs to {@code RoutineExerciseReconcilerTest} and the fact that a
 * tombstoned row is still a row to {@code RoutineDeleteIT}.
 *
 * <p>The routine is a Mockito mock rather than a fixture for the reason {@code
 * RoutineServiceReplaceTest} gives: {@code version} has no setter, and {@code verify(routine)
 * .setName(…)} says "this field was written" where an assertion on a value says only "this field
 * happens to hold that". <b>For a patch that distinction is the whole test.</b> The interesting
 * assertion is the negative one — {@code verify(routine, never()).setDescription(any())} — and no
 * value assertion can make it, because a description the service blanked and a description that was
 * null all along read identically off the entity.
 *
 * <p>The service is constructed by hand rather than through {@code @InjectMocks} because the clock
 * has to be a real fixed one: {@code delete} stamps a timestamp the test needs to know, and a
 * mocked {@code Clock} would only move the question.
 */
@ExtendWith(MockitoExtension.class)
class RoutineServicePatchDeleteTest {

  private static final UUID USER = UUID.fromString("018f2c00-0000-7000-8000-0000000000aa");
  private static final UUID STRANGER = UUID.fromString("018f2c00-0000-7000-8000-0000000000bb");
  private static final UUID ROUTINE = UUID.fromString("018f2c00-0000-7000-8000-0000000000d1");
  private static final UUID PLACE = UUID.fromString("018f2c00-0000-7000-8000-0000000000e1");

  private static final Instant CLIENT_UPDATED_AT = Instant.parse("2026-08-14T06:30:00Z");

  /** What the injected clock reports, and therefore the only instant a tombstone may carry. */
  private static final Instant NOW = Instant.parse("2026-08-14T10:15:00Z");

  private static final int STORED_VERSION = 7;

  @Mock private RoutineRepository routineRepository;
  @Mock private RoutineExerciseRepository routineExerciseRepository;
  @Mock private RoutineExerciseResolver routineExerciseResolver;
  @Mock private RoutineExerciseReconciler routineExerciseReconciler;
  @Mock private RoutineMapper routineMapper;
  @Mock private EntityManager entityManager;
  @Mock private SessionReader sessionReader;
  @Mock private RoutineReplaceWriter routineReplaceWriter;
  @Mock private PlaceLinkResolver placeLinkResolver;

  private RoutineService service;

  @BeforeEach
  void setUp() {
    service =
        new RoutineService(
            routineRepository,
            routineExerciseRepository,
            routineExerciseResolver,
            routineExerciseReconciler,
            routineMapper,
            entityManager,
            Clock.fixed(NOW, ZoneOffset.UTC),
            sessionReader,
            routineReplaceWriter,
            placeLinkResolver);
  }

  // -------------------------------------------------------------- who may patch or delete it

  @Test
  void should_refuseAnotherUsersRoutine_when_patching() {
    // given: 404 rather than 403, so a caller cannot learn that a stranger's routine exists
    Routine theirs = mock(Routine.class);
    when(theirs.getOwnerId()).thenReturn(STRANGER);
    when(routineRepository.findById(ROUTINE)).thenReturn(Optional.of(theirs));

    // when
    Throwable thrown =
        catchThrowable(() -> service.patch(USER, ROUTINE, STORED_VERSION, patch("Renamed")));

    // then
    assertThat(thrown).isInstanceOf(ResourceNotFoundException.class);
    assertNothingWritten();
  }

  @Test
  void should_refuseAnotherUsersRoutine_when_deleting() {
    // given: the same refusal, and it matters more here — a delete that answered differently for a
    // routine that exists would be an enumeration oracle over every id a caller cares to try
    Routine theirs = mock(Routine.class);
    when(theirs.getOwnerId()).thenReturn(STRANGER);
    when(routineRepository.findById(ROUTINE)).thenReturn(Optional.of(theirs));

    // when
    Throwable thrown = catchThrowable(() -> service.delete(USER, ROUTINE, STORED_VERSION));

    // then
    assertThat(thrown).isInstanceOf(ResourceNotFoundException.class);
    assertNothingWritten();
  }

  @Test
  void should_refuseATombstonedRoutine_when_patching() {
    // given: a deleted routine is a 404 on every route, so a patch cannot resurrect one by
    // writing a field onto it
    Routine deleted = mock(Routine.class);
    when(deleted.isDeleted()).thenReturn(true);
    when(routineRepository.findById(ROUTINE)).thenReturn(Optional.of(deleted));

    // when / then
    assertThat(catchThrowable(() -> service.patch(USER, ROUTINE, 0, patch("Renamed"))))
        .isInstanceOf(ResourceNotFoundException.class);
    assertNothingWritten();
  }

  @Test
  void should_refuseAnAlreadyDeletedRoutine_when_deleting() {
    // given: deleting twice is a 404, not a second tombstone. Re-stamping would move the row's
    // deletion date forward and keep it inside BR-08's 90-day retention window indefinitely.
    Routine deleted = mock(Routine.class);
    when(deleted.isDeleted()).thenReturn(true);
    when(routineRepository.findById(ROUTINE)).thenReturn(Optional.of(deleted));

    // when / then
    assertThat(catchThrowable(() -> service.delete(USER, ROUTINE, 0)))
        .isInstanceOf(ResourceNotFoundException.class);
    assertNothingWritten();
  }

  @Test
  void should_refuseAnAbsentRoutine_when_patching() {
    // given: PATCH does not create, any more than PUT does
    when(routineRepository.findById(ROUTINE)).thenReturn(Optional.empty());

    // when / then
    assertThat(catchThrowable(() -> service.patch(USER, ROUTINE, 0, patch("Renamed"))))
        .isInstanceOf(ResourceNotFoundException.class);
    assertNothingWritten();
  }

  @Test
  void should_refuseAnAbsentRoutine_when_deleting() {
    // given
    when(routineRepository.findById(ROUTINE)).thenReturn(Optional.empty());

    // when / then
    assertThat(catchThrowable(() -> service.delete(USER, ROUTINE, 0)))
        .isInstanceOf(ResourceNotFoundException.class);
    assertNothingWritten();
  }

  // ---------------------------------------------------------------------------- If-Match

  @Test
  void should_refuseThePatch_when_theIfMatchIsStale() {
    // given: the caller holds version 6 and the row is at 7 — somebody else wrote in between
    stored(STORED_VERSION);

    // when
    Throwable thrown =
        catchThrowable(() -> service.patch(USER, ROUTINE, STORED_VERSION - 1, patch("Renamed")));

    // then: 409 carrying the version the client must re-read, which is the only thing that lets it
    // recover without guessing
    assertThat(thrown).isInstanceOf(VersionConflictException.class);
    assertThat(((VersionConflictException) thrown).serverVersion()).isEqualTo(STORED_VERSION);
    assertNothingWritten();
  }

  @Test
  void should_refuseThePatch_when_theIfMatchIsAheadOfTheRow() {
    // given: a version the row has never reached is as wrong as a stale one
    stored(STORED_VERSION);

    // when / then
    assertThat(
            catchThrowable(
                () -> service.patch(USER, ROUTINE, STORED_VERSION + 1, patch("Renamed"))))
        .isInstanceOf(VersionConflictException.class);
    assertNothingWritten();
  }

  @Test
  void should_refuseTheDelete_when_theIfMatchIsStale() {
    // given: a delete is the least recoverable write on the aggregate, so it is guarded exactly as
    // the others are — a client deleting a routine it has not re-read since somebody else changed
    // it is deleting something it has not seen
    stored(STORED_VERSION);

    // when
    Throwable thrown = catchThrowable(() -> service.delete(USER, ROUTINE, STORED_VERSION - 1));

    // then
    assertThat(thrown).isInstanceOf(VersionConflictException.class);
    assertThat(((VersionConflictException) thrown).serverVersion()).isEqualTo(STORED_VERSION);
    assertNothingWritten();
  }

  @Test
  void should_refuseTheDelete_when_theIfMatchIsAheadOfTheRow() {
    // given
    stored(STORED_VERSION);

    // when / then
    assertThat(catchThrowable(() -> service.delete(USER, ROUTINE, STORED_VERSION + 1)))
        .isInstanceOf(VersionConflictException.class);
    assertNothingWritten();
  }

  // ------------------------------------------------------------------- what a patch writes

  @Test
  void should_writeOnlyTheFieldTheRequestNames_when_patching() {
    // given: a request naming `name` and nothing else. The four nulls beside it are fields the
    // client did not mention — a patch that wrote them would blank a description, a place and a
    // client mutation time the client never sent, which is data loss reported as 200.
    Routine routine = stored(STORED_VERSION);

    // when
    service.patch(USER, ROUTINE, STORED_VERSION, patch("Renamed"));

    // then
    verify(routine).setName("Renamed");
    verify(routine, never()).setDescription(any());
    verify(routine, never()).setPlaceId(any());
    verify(routine, never()).setArchived(anyBoolean());
    verify(routine, never()).setClientUpdatedAt(any());
  }

  @Test
  void should_writeEveryFieldTheRequestNames_when_patching() {
    // given: the other end of the same rule — a request that names all five writes all five, and
    // the client's own mutation time is stored as sent, because that is what conflict resolution
    // will compare
    Routine routine = stored(STORED_VERSION);
    when(placeLinkResolver.resolve(any(UUID.class), any(UUID.class)))
        .thenAnswer(invocation -> invocation.getArgument(1));

    // when
    service.patch(
        USER,
        ROUTINE,
        STORED_VERSION,
        new PatchRoutineRequest("Pull Day", "Back and biceps", PLACE, true, CLIENT_UPDATED_AT));

    // then
    verify(routine).setName("Pull Day");
    verify(routine).setDescription("Back and biceps");
    verify(routine).setPlaceId(PLACE);
    verify(routine).setArchived(true);
    verify(routine).setClientUpdatedAt(CLIENT_UPDATED_AT);
  }

  @Test
  void should_unarchiveTheRoutine_when_theRequestNamesArchivedFalse() {
    // given: `archived` is a boxed Boolean precisely so this case exists. An implementation that
    // read it as `Boolean.TRUE.equals(...)`, or that skipped every falsy value, would leave the
    // routine archived and answer 200 — the client would be unable to un-archive at all.
    Routine routine = stored(STORED_VERSION);

    // when
    service.patch(
        USER, ROUTINE, STORED_VERSION, new PatchRoutineRequest(null, null, null, false, null));

    // then
    verify(routine).setArchived(false);
  }

  @Test
  void should_leaveTheArchivedFlagAlone_when_theRequestOmitsIt() {
    // given: absent is the third state, and it is neither true nor false. A patch renaming a
    // routine must not un-archive it as a side effect.
    Routine routine = stored(STORED_VERSION);

    // when
    service.patch(USER, ROUTINE, STORED_VERSION, patch("Renamed"));

    // then
    verify(routine, never()).setArchived(anyBoolean());
  }

  @Test
  void should_neverTouchTheExerciseList_when_patching() {
    // given: PatchRoutineRequest has no `exercises` field, so this is structural — but the service
    // could still reconcile, tombstone or re-order children on its own initiative, and nothing but
    // this assertion would notice. The only child query a patch may run is the read that builds
    // its response.
    stored(STORED_VERSION);

    // when
    service.patch(USER, ROUTINE, STORED_VERSION, patch("Renamed"));

    // then
    verify(routineExerciseRepository)
        .findByRoutineIdAndDeletedAtIsNullOrderByOrderIndexAsc(ROUTINE);
    verifyNoMoreInteractions(routineExerciseRepository);
    verifyNoInteractions(routineExerciseResolver, routineExerciseReconciler);
  }

  @Test
  void should_notForceTheVersionUp_when_patching() {
    // given: `replace` forces the version because its whole effect can live in the children, which
    // leaves `routines` clean and the caller's If-Match still valid. A patch cannot reach a child,
    // so a routine row that Hibernate finds clean is a row nothing changed — and spending a version
    // for it would 409 the client's next write for a request that did nothing.
    stored(STORED_VERSION);

    // when
    service.patch(USER, ROUTINE, STORED_VERSION, patch("Renamed"));

    // then: the delta is Hibernate's own, and RoutinePatchIT measures it against a real row
    verifyNoInteractions(entityManager);
  }

  @Test
  void should_returnWhatTheMapperBuiltFromTheFlushedRoutine_when_patching() {
    // given: the version an update writes is assigned during the flush, so a response mapped from
    // the pre-flush instance would carry the version the caller already held — and their next
    // If-Match would come back 409 with nothing on the wire to explain it
    Routine routine = stored(STORED_VERSION);
    Routine flushed = mock(Routine.class);
    List<RoutineExercise> children = List.of(new RoutineExercise());
    RoutineDetailResponse expected =
        new RoutineDetailResponse(
            ROUTINE, "Renamed", null, null, false, null, 8, CLIENT_UPDATED_AT, List.of(), null);
    when(routineRepository.saveAndFlush(routine)).thenReturn(flushed);
    when(routineExerciseRepository.findByRoutineIdAndDeletedAtIsNullOrderByOrderIndexAsc(ROUTINE))
        .thenReturn(children);
    when(routineMapper.toDetail(flushed, children)).thenReturn(expected);

    // when / then
    assertThat(service.patch(USER, ROUTINE, STORED_VERSION, patch("Renamed"))).isSameAs(expected);
  }

  // ----------------------------------------------------------------- what a delete writes

  @Test
  void should_takeTheRoutinesLockBeforeItTouchesAChild_when_deleting() {
    // given: `replace` locks the routine before the flush that emits child SQL. A delete that
    // tombstoned children first would hold the two rows in the opposite order, and a concurrent
    // replace and delete of one routine would deadlock — PostgreSQL aborts one of them with 40P01,
    // which reaches the advice's catch-all as a 500 for a request that was entirely legitimate.
    // The lock is explicit rather than left to whichever UPDATE Hibernate happens to flush first.
    Routine routine = stored(STORED_VERSION);

    // when
    service.delete(USER, ROUTINE, STORED_VERSION);

    // then
    InOrder ordered = inOrder(entityManager, routineRepository, routineExerciseReconciler);
    ordered.verify(entityManager).lock(routine, LockModeType.PESSIMISTIC_WRITE);
    ordered.verify(routineRepository).saveAndFlush(routine);
    ordered.verify(routineExerciseReconciler).tombstoneAll(eq(ROUTINE), any());
  }

  @Test
  void should_tombstoneTheRoutineAndItsChildrenAtOneInstant_when_deleting() {
    // given: one instant read once from the injected clock and handed to both writers. Two calls
    // to the clock would differ by microseconds on a real one, and the sync feed would then see a
    // parent and its children deleted at times that do not match.
    Routine routine = stored(STORED_VERSION);

    // when
    service.delete(USER, ROUTINE, STORED_VERSION);

    // then
    verify(routine).setDeletedAt(NOW);
    verify(routineExerciseReconciler).tombstoneAll(ROUTINE, NOW);
  }

  @Test
  void should_flushTheRoutinesTombstone_when_deleting() {
    // given: delete returns nothing, so a caller has no response to read the failure out of. The
    // flush is what puts an optimistic-locking failure inside this transaction rather than at
    // commit, where the advice would have to answer for a method that had already returned.
    Routine routine = stored(STORED_VERSION);

    // when
    service.delete(USER, ROUTINE, STORED_VERSION);

    // then
    verify(routineRepository).saveAndFlush(routine);
  }

  // ------------------------------------------------------------------------------ fixtures

  /** A routine of the caller's own at a known version, already found by the repository. */
  private Routine stored(int version) {
    Routine routine = mock(Routine.class);
    when(routine.getOwnerId()).thenReturn(USER);
    when(routine.getVersion()).thenReturn(version);
    when(routineRepository.findById(ROUTINE)).thenReturn(Optional.of(routine));
    return routine;
  }

  private void assertNothingWritten() {
    verify(routineRepository, never()).saveAndFlush(any());
    verifyNoInteractions(routineExerciseRepository, routineExerciseReconciler, entityManager);
  }

  /** A patch naming one field and nothing else. */
  private static PatchRoutineRequest patch(String name) {
    return new PatchRoutineRequest(name, null, null, null, null);
  }
}
