package com.reprise.routine;

import static com.reprise.common.dto.CursorRequest.DEFAULT_LIMIT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;

import com.reprise.common.dto.CursorPage;
import com.reprise.common.util.CursorCodec;
import com.reprise.common.util.CursorCodec.NamePosition;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.routine.dto.response.RoutineDetailResponse;
import com.reprise.routine.dto.response.RoutineSummaryResponse;

/**
 * The two read paths, with both repositories and the mapper mocked. The queries themselves are
 * pinned against real PostgreSQL in {@code RoutineRepositoryIT} and {@code RoutineListIT}; what is
 * left here is what the service decides — who may see a row, how many rows it asks for, what it
 * puts in the cursor, and how many questions it asks about a page's children.
 */
@ExtendWith(MockitoExtension.class)
class RoutineServiceReadTest {

  private static final UUID USER = UUID.fromString("018f2c00-0000-7000-8000-0000000000aa");
  private static final UUID STRANGER = UUID.fromString("018f2c00-0000-7000-8000-0000000000bb");

  /** Routine ids in ascending order, so an assertion on page order is unambiguous. */
  private static final UUID ALPHA = UUID.fromString("018f2c00-0000-7000-8000-0000000000d1");

  private static final UUID BRAVO = UUID.fromString("018f2c00-0000-7000-8000-0000000000d2");
  private static final UUID CHARLIE = UUID.fromString("018f2c00-0000-7000-8000-0000000000d3");

  /** Child ids, likewise. */
  private static final UUID FIRST = UUID.fromString("018f2c00-0000-7000-8000-0000000000c1");

  private static final UUID SECOND = UUID.fromString("018f2c00-0000-7000-8000-0000000000c2");
  private static final UUID THIRD = UUID.fromString("018f2c00-0000-7000-8000-0000000000c3");
  private static final UUID FOURTH = UUID.fromString("018f2c00-0000-7000-8000-0000000000c4");

  private static final Instant TOMBSTONED_AT = Instant.parse("2026-08-12T09:00:00Z");

  private static final int PAGE_OF_TWO = 2;

  @Mock private RoutineRepository routineRepository;
  @Mock private RoutineExerciseRepository routineExerciseRepository;
  @Mock private RoutineExerciseResolver routineExerciseResolver;
  @Mock private RoutineMapper routineMapper;

  @InjectMocks private RoutineService service;

  // --------------------------------------------------------------------- get

  @Test
  void should_refuseAnotherUsersRoutine_when_fetchingOne() {
    // given: 404 rather than 403, so the caller cannot learn that the routine exists. Ownership is
    // the whole of the access rule here — routines, unlike catalogue exercises, are never global.
    Routine theirs = routine(ALPHA, "Their Push Day", STRANGER);
    when(routineRepository.findById(ALPHA)).thenReturn(Optional.of(theirs));

    // when / then
    assertThatThrownBy(() -> service.get(USER, ALPHA))
        .isInstanceOf(ResourceNotFoundException.class);
    // and: refused before its exercise list is read, so a stranger cannot spend the query either
    verifyNoInteractions(routineExerciseRepository);
  }

  @Test
  void should_refuseATombstonedRoutine_when_fetchingOne() {
    // given: a soft-deleted routine is gone as far as any reader is concerned. The row survives
    // only so the tombstone can reach the client's next sync.
    Routine deleted = routine(ALPHA, "Push Day", USER);
    deleted.setDeletedAt(TOMBSTONED_AT);
    when(routineRepository.findById(ALPHA)).thenReturn(Optional.of(deleted));

    // when / then
    assertThatThrownBy(() -> service.get(USER, ALPHA))
        .isInstanceOf(ResourceNotFoundException.class);
    verifyNoInteractions(routineExerciseRepository);
  }

  @Test
  void should_refuseARoutineThatIsNotThere_when_fetchingOne() {
    // given: the same answer as the two above, with no way for the caller to tell which it met
    when(routineRepository.findById(ALPHA)).thenReturn(Optional.empty());

    // when / then
    assertThatThrownBy(() -> service.get(USER, ALPHA))
        .isInstanceOf(ResourceNotFoundException.class);
    verifyNoInteractions(routineExerciseRepository);
  }

  @Test
  void should_returnTheOwnersRoutineWithTheChildrenTheLookupReturned_when_fetchingOne() {
    // given: the other side of the ownership filter — without this, a `require` that refused
    // everything would pass all three tests above. The stub is on the lookup that filters
    // tombstoned children and orders by order_index, so a service reading the list any other way
    // gets nothing back from the mapper. Whether that lookup really excludes a tombstoned row is a
    // question about SQL, and RoutineListIT asks it against real rows.
    Routine mine = routine(ALPHA, "Push Day", USER);
    List<RoutineExercise> children = List.of(child(FIRST, ALPHA, 0), child(SECOND, ALPHA, 1));
    RoutineDetailResponse expected = detail();
    when(routineRepository.findById(ALPHA)).thenReturn(Optional.of(mine));
    when(routineExerciseRepository.findByRoutineIdAndDeletedAtIsNullOrderByOrderIndexAsc(ALPHA))
        .thenReturn(children);
    when(routineMapper.toDetail(mine, children)).thenReturn(expected);

    // when / then
    assertThat(service.get(USER, ALPHA)).isSameAs(expected);
  }

  // -------------------------------------------------------------------- list

  @Test
  void should_overFetchByOne_when_listing() {
    // given: CursorPage.ofEncoded needs limit + 1 rows to know whether another page exists, and an
    // unspecified limit is CursorRequest's default rather than zero — a page size of zero would
    // make ofEncoded throw
    when(routineRepository.findPage(any(), anyBoolean(), any(), any(), any()))
        .thenReturn(List.of());
    ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);

    // when
    service.list(USER, new RoutineSearchCriteria(false, null, 0));

    // then: the caller's own id, no cursor position, and one row more than the page holds
    verify(routineRepository).findPage(eq(USER), eq(false), isNull(), isNull(), pageable.capture());
    assertThat(pageable.getValue().getPageNumber()).isZero();
    assertThat(pageable.getValue().getPageSize()).isEqualTo(DEFAULT_LIMIT + 1);
  }

  @Test
  void should_askForArchivedRoutinesToo_when_theCriteriaSaysSo() {
    // given: the flag has to reach the query. Hard-coded either way it is a filter the client
    // cannot turn off, or one it cannot turn on — and both look like a working list.
    when(routineRepository.findPage(any(), anyBoolean(), any(), any(), any()))
        .thenReturn(List.of());
    ArgumentCaptor<Boolean> includeArchived = ArgumentCaptor.forClass(Boolean.class);

    // when
    service.list(USER, new RoutineSearchCriteria(true, null, PAGE_OF_TWO));

    // then
    verify(routineRepository)
        .findPage(any(), includeArchived.capture(), any(), any(), any(Pageable.class));
    assertThat(includeArchived.getValue()).isTrue();
  }

  @Test
  void should_resumeFromTheDecodedPosition_when_aCursorIsGiven() {
    // given
    when(routineRepository.findPage(any(), anyBoolean(), any(), any(), any()))
        .thenReturn(List.of());
    String cursor = CursorCodec.encode(new NamePosition("Bravo", BRAVO));
    ArgumentCaptor<String> afterName = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<UUID> afterId = ArgumentCaptor.forClass(UUID.class);

    // when
    service.list(USER, new RoutineSearchCriteria(false, cursor, PAGE_OF_TWO));

    // then: both halves of the keyset predicate, or the tie-break between two equal names is lost
    verify(routineRepository)
        .findPage(any(), anyBoolean(), afterName.capture(), afterId.capture(), any(Pageable.class));
    assertThat(afterName.getValue()).isEqualTo("Bravo");
    assertThat(afterId.getValue()).isEqualTo(BRAVO);
  }

  @Test
  void should_putTheRoutinesOwnNameInTheCursor_when_anotherPageExists() {
    // given: findPage orders by `name`, so `name` is the only value that says where the page
    // ended. The catalogue encodes name_normalized because its query sorts on that column; the
    // codec transports whatever it is handed without being able to check it, so a cursor built
    // from a folded name here lands on the wrong side of the boundary between two rows that sort
    // differently under the two forms, and the next page silently repeats or skips one. The mixed
    // case in these names is what makes a fold visible to this assertion.
    Routine alpha = routine(ALPHA, "Alpha Day", USER);
    Routine bravo = routine(BRAVO, "Bravo Day", USER);
    Routine overFetched = routine(CHARLIE, "Charlie Day", USER);
    RoutineSummaryResponse alphaResponse = summary(alpha, 0);
    RoutineSummaryResponse bravoResponse = summary(bravo, 0);
    when(routineRepository.findPage(any(), anyBoolean(), any(), any(), any()))
        .thenReturn(List.of(alpha, bravo, overFetched));
    when(routineExerciseRepository.findByRoutineIdInAndDeletedAtIsNull(anyCollection()))
        .thenReturn(List.of());
    when(routineMapper.toSummary(alpha, 0)).thenReturn(alphaResponse);
    when(routineMapper.toSummary(bravo, 0)).thenReturn(bravoResponse);

    // when
    CursorPage<RoutineSummaryResponse> page =
        service.list(USER, new RoutineSearchCriteria(false, null, PAGE_OF_TWO));

    // then: the over-fetched row is proof of a next page, not a row of this one — it is neither
    // returned nor mapped, which is why no stub exists for it
    assertThat(page.items()).containsExactly(alphaResponse, bravoResponse);
    assertThat(page.hasMore()).isTrue();
    assertThat(CursorCodec.decodeName(page.nextCursor()))
        .isEqualTo(new NamePosition("Bravo Day", BRAVO));
  }

  @Test
  void should_countEachRoutinesOwnLiveChildren_when_listing() {
    // given: three routines holding three, one and no children. Equal counts would hide a grouping
    // that hands every routine the whole page's children, and a routine with none has to survive
    // the grouping at all — a map lookup that assumes a key is present drops it or throws.
    Routine alpha = routine(ALPHA, "Alpha Day", USER);
    Routine bravo = routine(BRAVO, "Bravo Day", USER);
    Routine charlie = routine(CHARLIE, "Charlie Day", USER);
    when(routineRepository.findPage(any(), anyBoolean(), any(), any(), any()))
        .thenReturn(List.of(alpha, bravo, charlie));
    when(routineExerciseRepository.findByRoutineIdInAndDeletedAtIsNull(anyCollection()))
        .thenReturn(
            List.of(
                child(FIRST, ALPHA, 0),
                child(SECOND, ALPHA, 1),
                child(THIRD, BRAVO, 0),
                child(FOURTH, ALPHA, 2)));

    // when
    service.list(USER, new RoutineSearchCriteria(false, null, PAGE_OF_TWO + 1));

    // then
    verify(routineMapper).toSummary(alpha, 3);
    verify(routineMapper).toSummary(bravo, 1);
    verify(routineMapper).toSummary(charlie, 0);
  }

  @Test
  void should_askAboutEveryPagesChildrenInOneQuery_when_listing() {
    // given: a lookup per routine is an N+1 over the page — fifty-one queries for a default page.
    // The over-fetched row is not on the page and its children are nobody's business.
    Routine alpha = routine(ALPHA, "Alpha Day", USER);
    Routine bravo = routine(BRAVO, "Bravo Day", USER);
    Routine overFetched = routine(CHARLIE, "Charlie Day", USER);
    when(routineRepository.findPage(any(), anyBoolean(), any(), any(), any()))
        .thenReturn(List.of(alpha, bravo, overFetched));
    when(routineExerciseRepository.findByRoutineIdInAndDeletedAtIsNull(anyCollection()))
        .thenReturn(List.of());
    @SuppressWarnings("unchecked")
    ArgumentCaptor<Collection<UUID>> ids = ArgumentCaptor.forClass(Collection.class);

    // when
    service.list(USER, new RoutineSearchCriteria(false, null, PAGE_OF_TWO));

    // then: one question, naming exactly the routines the page returns
    verify(routineExerciseRepository).findByRoutineIdInAndDeletedAtIsNull(ids.capture());
    assertThat(ids.getValue()).containsExactlyInAnyOrder(ALPHA, BRAVO);
    verifyNoMoreInteractions(routineExerciseRepository);
  }

  @Test
  void should_askAboutNoChildren_when_thePageIsEmpty() {
    // given: a user with no routines is the first thing a new account does, and there is nothing
    // to ask about. The saving is one round trip and nothing more — an empty collection reaches
    // PostgreSQL as a statement that returns no rows rather than as a failure, measured.
    when(routineRepository.findPage(any(), anyBoolean(), any(), any(), any()))
        .thenReturn(List.of());

    // when
    CursorPage<RoutineSummaryResponse> page =
        service.list(USER, new RoutineSearchCriteria(false, null, PAGE_OF_TWO));

    // then
    assertThat(page.items()).isEmpty();
    assertThat(page.hasMore()).isFalse();
    assertThat(page.nextCursor()).isNull();
    verifyNoInteractions(routineExerciseRepository);
  }

  // ----------------------------------------------------------------- fixtures

  private static Routine routine(UUID id, String name, UUID ownerId) {
    Routine routine = new Routine();
    routine.setId(id);
    routine.setName(name);
    routine.setOwnerId(ownerId);
    routine.setPlaceId(UUID.randomUUID());
    return routine;
  }

  private static RoutineExercise child(UUID id, UUID routineId, int orderIndex) {
    RoutineExercise child = new RoutineExercise();
    child.setId(id);
    child.setRoutineId(routineId);
    child.setOrderIndex((short) orderIndex);
    child.setKind(RoutineExerciseKind.STRENGTH);
    return child;
  }

  private static RoutineDetailResponse detail() {
    return new RoutineDetailResponse(
        ALPHA, "Push Day", null, UUID.randomUUID(), false, null, 0, null, List.of(), null);
  }

  private static RoutineSummaryResponse summary(Routine routine, int exerciseCount) {
    return new RoutineSummaryResponse(
        routine.getId(), routine.getName(), routine.getPlaceId(), false, exerciseCount, 0, null);
  }
}
