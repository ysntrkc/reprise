package com.reprise.routine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.reprise.exception.ResourceNotFoundException;
import com.reprise.place.PlaceLinkResolver;
import com.reprise.routine.dto.response.RoutineDetailResponse;

/**
 * {@code RoutineService.duplicate}, with both repositories, the resolver and the mapper mocked.
 *
 * <p>The resolver is mocked and never stubbed on purpose: {@code create} and {@code replace} call
 * {@link RoutineExerciseResolver#requireVisible} because their entries name arbitrary exercise ids
 * the client chose, but every id a duplicate copies already lives in the caller's own routine and
 * already passed that gate once, when the source was written. {@code
 * should_notConsultVisibility_when_duplicating} is the assertion that this is deliberate and not an
 * omission.
 */
@ExtendWith(MockitoExtension.class)
class RoutineDuplicateTest {

  private static final UUID USER = UUID.fromString("018f2c00-0000-7000-8000-0000000000aa");
  private static final UUID STRANGER = UUID.fromString("018f2c00-0000-7000-8000-0000000000bb");
  private static final UUID ROUTINE = UUID.fromString("018f2c00-0000-7000-8000-0000000000d1");

  /** A fixed id for a response the mapper is stubbed to return, unrelated to id generation. */
  private static final UUID COPY = UUID.fromString("018f2c00-0000-7000-8000-0000000000d2");

  /** Source child ids in ascending order, so an assertion on order is unambiguous. */
  private static final UUID FIRST = UUID.fromString("018f2c00-0000-7000-8000-0000000000c1");

  private static final UUID SECOND = UUID.fromString("018f2c00-0000-7000-8000-0000000000c2");

  private static final Instant CLIENT_UPDATED_AT = Instant.parse("2026-08-14T06:30:00Z");

  @Mock private RoutineRepository routineRepository;
  @Mock private RoutineExerciseRepository routineExerciseRepository;
  @Mock private RoutineExerciseResolver routineExerciseResolver;
  @Mock private RoutineMapper routineMapper;
  @Mock private PlaceLinkResolver placeLinkResolver;

  @InjectMocks private RoutineService service;

  // -------------------------------------------------------------- who may duplicate it

  @Test
  void should_refuseAnotherUsersRoutine_when_duplicating() {
    // given: 404 rather than 403, so a caller cannot learn that a stranger's routine exists
    Routine theirs = source(ROUTINE, "Push Day", STRANGER, false, null);
    when(routineRepository.findById(ROUTINE)).thenReturn(Optional.of(theirs));

    // when / then
    assertThatThrownBy(() -> service.duplicate(USER, ROUTINE))
        .isInstanceOf(ResourceNotFoundException.class);
    verifyNoInteractions(routineExerciseRepository);
  }

  @Test
  void should_refuseATombstonedRoutine_when_duplicating() {
    // given: a deleted routine is a 404 on every route, including this one
    Routine deleted = source(ROUTINE, "Push Day", USER, false, null);
    deleted.setDeletedAt(Instant.parse("2026-08-01T00:00:00Z"));
    when(routineRepository.findById(ROUTINE)).thenReturn(Optional.of(deleted));

    // when / then
    assertThatThrownBy(() -> service.duplicate(USER, ROUTINE))
        .isInstanceOf(ResourceNotFoundException.class);
    verifyNoInteractions(routineExerciseRepository);
  }

  @Test
  void should_refuseAnAbsentRoutine_when_duplicating() {
    // given
    when(routineRepository.findById(ROUTINE)).thenReturn(Optional.empty());

    // when / then
    assertThatThrownBy(() -> service.duplicate(USER, ROUTINE))
        .isInstanceOf(ResourceNotFoundException.class);
    verifyNoInteractions(routineExerciseRepository);
  }

  // ------------------------------------------------------------- what the copy's own fields are

  @Test
  void should_mintAFreshServerGeneratedId_when_duplicating() {
    // given: the client supplies no id for a duplicate — it is a server-side event
    Routine sourceRoutine = source(ROUTINE, "Push Day", USER, false, null);
    stubWriteThrough(sourceRoutine);
    ArgumentCaptor<Routine> saved = ArgumentCaptor.forClass(Routine.class);

    // when
    service.duplicate(USER, ROUTINE);

    // then: not null and not the source's id is also true of UUID.randomUUID() — the version
    // check is what pins UuidV7.generate() specifically, which index locality depends on
    verify(routineRepository).saveAndFlush(saved.capture());
    assertThat(saved.getValue().getId()).isNotNull().isNotEqualTo(ROUTINE);
    assertThat(saved.getValue().getId().version()).isEqualTo(7);
  }

  @Test
  void should_pointOriginRoutineIdAtTheSourceAndOwnItAsTheCaller_when_duplicating() {
    // given
    Routine sourceRoutine = source(ROUTINE, "Push Day", USER, false, null);
    stubWriteThrough(sourceRoutine);
    ArgumentCaptor<Routine> saved = ArgumentCaptor.forClass(Routine.class);

    // when
    service.duplicate(USER, ROUTINE);

    // then
    verify(routineRepository).saveAndFlush(saved.capture());
    assertThat(saved.getValue().getOriginRoutineId()).isEqualTo(ROUTINE);
    assertThat(saved.getValue().getOwnerId()).isEqualTo(USER);
  }

  @Test
  void should_appendTheCopySuffix_when_theSourceNameIsShort() {
    // given
    Routine sourceRoutine = source(ROUTINE, "Push Day", USER, false, null);
    stubWriteThrough(sourceRoutine);
    ArgumentCaptor<Routine> saved = ArgumentCaptor.forClass(Routine.class);

    // when
    service.duplicate(USER, ROUTINE);

    // then
    verify(routineRepository).saveAndFlush(saved.capture());
    assertThat(saved.getValue().getName()).isEqualTo("Push Day (copy)");
  }

  @Test
  void should_produceANameOfExactly120Characters_when_theSourceNameIsExactly120Characters() {
    // given: the boundary. A 120-character name plus the 7-character " (copy)" suffix is 127 — an
    // append-then-truncate implementation would cut the tail of the SUFFIX rather than the name.
    // The length assertion, not just the ending, is what an append-then-truncate result would fail.
    String name120 = "P".repeat(120);
    Routine sourceRoutine = source(ROUTINE, name120, USER, false, null);
    stubWriteThrough(sourceRoutine);
    ArgumentCaptor<Routine> saved = ArgumentCaptor.forClass(Routine.class);

    // when
    service.duplicate(USER, ROUTINE);

    // then
    verify(routineRepository).saveAndFlush(saved.capture());
    String copiedName = saved.getValue().getName();
    assertThat(copiedName).hasSize(120).endsWith(" (copy)");
    assertThat(copiedName).isEqualTo("P".repeat(113) + " (copy)");
  }

  @Test
  void should_setArchivedFalse_when_theSourceWasArchived() {
    // given: whatever the source's archived flag, the copy starts active
    Routine sourceRoutine = source(ROUTINE, "Push Day", USER, true, null);
    stubWriteThrough(sourceRoutine);
    ArgumentCaptor<Routine> saved = ArgumentCaptor.forClass(Routine.class);

    // when
    service.duplicate(USER, ROUTINE);

    // then
    verify(routineRepository).saveAndFlush(saved.capture());
    assertThat(saved.getValue().isArchived()).isFalse();
  }

  @Test
  void should_setClientUpdatedAtNull_when_theSourceCarriesOne() {
    // given: a duplicate is a server-side event, not a client mutation, so there is no client
    // instant to store on the copy
    Routine sourceRoutine = source(ROUTINE, "Push Day", USER, false, CLIENT_UPDATED_AT);
    stubWriteThrough(sourceRoutine);
    ArgumentCaptor<Routine> saved = ArgumentCaptor.forClass(Routine.class);

    // when
    service.duplicate(USER, ROUTINE);

    // then
    verify(routineRepository).saveAndFlush(saved.capture());
    assertThat(saved.getValue().getClientUpdatedAt()).isNull();
  }

  @Test
  void should_copyTheDescriptionAndPlace_when_duplicating() {
    // given
    UUID placeId = UUID.randomUUID();
    Routine sourceRoutine = source(ROUTINE, "Push Day", USER, false, null);
    sourceRoutine.setDescription("Chest and triceps");
    sourceRoutine.setPlaceId(placeId);
    stubWriteThrough(sourceRoutine);
    when(placeLinkResolver.resolve(any(UUID.class), any(UUID.class)))
        .thenAnswer(invocation -> invocation.getArgument(1));
    ArgumentCaptor<Routine> saved = ArgumentCaptor.forClass(Routine.class);

    // when
    service.duplicate(USER, ROUTINE);

    // then
    verify(routineRepository).saveAndFlush(saved.capture());
    assertThat(saved.getValue().getDescription()).isEqualTo("Chest and triceps");
    assertThat(saved.getValue().getPlaceId()).isEqualTo(placeId);
  }

  // ---------------------------------------------------------------------------- children

  @Test
  void should_useTheLiveOnlyLookup_when_readingTheSourcesChildren() {
    // given: findByRoutineId (unfiltered) returns tombstoned rows too; reading the source's
    // children through the live-only, already-ordered lookup instead is what makes "tombstoned
    // children are not copied" true without any filtering logic of its own
    Routine sourceRoutine = source(ROUTINE, "Push Day", USER, false, null);
    stubWriteThrough(sourceRoutine);

    // when
    service.duplicate(USER, ROUTINE);

    // then
    verify(routineExerciseRepository)
        .findByRoutineIdAndDeletedAtIsNullOrderByOrderIndexAsc(ROUTINE);
    verify(routineExerciseRepository, never()).findByRoutineId(any());
  }

  @Test
  void should_copyEveryLiveChildWithAFreshIdInDenseOrder_when_duplicating() {
    // given: two live children, already in dense order
    Routine sourceRoutine = source(ROUTINE, "Push Day", USER, false, null);
    RoutineExercise firstChild = child(FIRST, (short) 0);
    firstChild.setCustomName("Sled Push");
    RoutineExercise secondChild = child(SECOND, (short) 1);
    secondChild.setCustomName("Farmer Carry");
    stubWriteThrough(sourceRoutine, firstChild, secondChild);
    ArgumentCaptor<Routine> savedRoutine = ArgumentCaptor.forClass(Routine.class);
    @SuppressWarnings("unchecked")
    ArgumentCaptor<List<RoutineExercise>> savedChildren = ArgumentCaptor.forClass(List.class);

    // when
    service.duplicate(USER, ROUTINE);

    // then: fresh ids, none reused from the source
    verify(routineRepository).saveAndFlush(savedRoutine.capture());
    verify(routineExerciseRepository).saveAll(savedChildren.capture());
    List<RoutineExercise> copies = savedChildren.getValue();
    assertThat(copies).extracting(RoutineExercise::getId).doesNotContain(FIRST, SECOND);
    assertThat(copies).extracting(RoutineExercise::getId).doesNotHaveDuplicates();

    // and dense order and content survive, attached to the new parent
    UUID copyId = savedRoutine.getValue().getId();
    assertThat(copies)
        .extracting(
            RoutineExercise::getRoutineId,
            RoutineExercise::getOrderIndex,
            RoutineExercise::getCustomName)
        .containsExactly(
            tuple(copyId, (short) 0, "Sled Push"), tuple(copyId, (short) 1, "Farmer Carry"));
  }

  @Test
  void should_createTheRoutine_when_itHasNoLiveChildrenAtAll() {
    // given: a routine every exercise of which has been tombstoned, or one that never had any
    Routine sourceRoutine = source(ROUTINE, "Push Day", USER, false, null);
    stubWriteThrough(sourceRoutine);

    // when
    service.duplicate(USER, ROUTINE);

    // then
    verify(routineRepository).saveAndFlush(any(Routine.class));
    verify(routineExerciseRepository).saveAll(List.of());
  }

  // ------------------------------------------------------------------------ visibility

  @Test
  void should_notConsultVisibility_when_duplicating() {
    // given: every id copied here already lives in the caller's own routine and already passed
    // requireVisible once, when the source was created or replaced
    Routine sourceRoutine = source(ROUTINE, "Push Day", USER, false, null);
    stubWriteThrough(sourceRoutine, child(FIRST, (short) 0));

    // when
    service.duplicate(USER, ROUTINE);

    // then
    verifyNoInteractions(routineExerciseResolver);
  }

  // ------------------------------------------------------------------------------ response

  @Test
  void should_returnWhatTheMapperProduced_when_duplicating() {
    // given
    Routine sourceRoutine = source(ROUTINE, "Push Day", USER, false, null);
    stubWriteThrough(sourceRoutine);
    RoutineDetailResponse expected =
        new RoutineDetailResponse(
            COPY, "Push Day (copy)", null, null, false, ROUTINE, 0, null, List.of(), null);
    when(routineMapper.toDetail(any(Routine.class), anyList())).thenReturn(expected);

    // when / then
    assertThat(service.duplicate(USER, ROUTINE)).isSameAs(expected);
  }

  // ------------------------------------------------------------------------------ fixtures

  private void stubWriteThrough(Routine sourceRoutine, RoutineExercise... children) {
    when(routineRepository.findById(ROUTINE)).thenReturn(Optional.of(sourceRoutine));
    when(routineRepository.saveAndFlush(any(Routine.class)))
        .thenAnswer(call -> call.getArgument(0));
    when(routineExerciseRepository.findByRoutineIdAndDeletedAtIsNullOrderByOrderIndexAsc(ROUTINE))
        .thenReturn(List.of(children));
  }

  private static Routine source(
      UUID id, String name, UUID ownerId, boolean archived, Instant clientUpdatedAt) {
    Routine routine = new Routine();
    routine.setId(id);
    routine.setName(name);
    routine.setOwnerId(ownerId);
    routine.setArchived(archived);
    routine.setClientUpdatedAt(clientUpdatedAt);
    return routine;
  }

  private static RoutineExercise child(UUID id, short orderIndex) {
    RoutineExercise child = new RoutineExercise();
    child.setId(id);
    child.setRoutineId(ROUTINE);
    child.setOrderIndex(orderIndex);
    child.setKind(RoutineExerciseKind.STRENGTH);
    return child;
  }
}
