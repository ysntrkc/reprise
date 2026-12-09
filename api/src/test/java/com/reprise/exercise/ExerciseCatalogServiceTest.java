package com.reprise.exercise;

import static com.reprise.common.dto.CursorRequest.DEFAULT_LIMIT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.reprise.common.dto.CursorPage;
import com.reprise.common.util.CursorCodec;
import com.reprise.common.util.CursorCodec.NamePosition;
import com.reprise.exception.ForbiddenOperationException;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.exception.VersionConflictException;
import com.reprise.exercise.dto.request.CreateExerciseRequest;
import com.reprise.exercise.dto.request.UpdateExerciseRequest;
import com.reprise.exercise.dto.request.UpdateExerciseRequest.ClearableField;
import com.reprise.exercise.dto.response.ExerciseDetailResponse;
import com.reprise.exercise.dto.response.ExerciseResponse;

/**
 * The read service, with the repository mocked. The query itself is pinned against real PostgreSQL
 * in {@code ExerciseSearchIT}; what is left here is what the service decides — which overload it
 * calls, how many rows it asks for, what it puts in the cursor, and who is allowed to see a row.
 */
@ExtendWith(MockitoExtension.class)
class ExerciseCatalogServiceTest {

  private static final UUID USER = UUID.fromString("018f2c00-0000-7000-8000-0000000000aa");
  private static final UUID STRANGER = UUID.fromString("018f2c00-0000-7000-8000-0000000000bb");
  private static final UUID SQUAT = UUID.fromString("018f2c00-0000-7000-8000-0000000000b1");

  /** Two ids in ascending order, so the tie-break between two equal sort keys is known. */
  private static final UUID FIRST_CURL = UUID.fromString("018f2c00-0000-7000-8000-0000000000c1");

  private static final UUID SECOND_CURL = UUID.fromString("018f2c00-0000-7000-8000-0000000000c2");

  private static final Instant TOMBSTONED_AT = Instant.parse("2026-08-12T09:00:00Z");

  private static final int PAGE_OF_TWO = 2;

  @Mock private ExerciseRepository exerciseRepository;
  @Mock private ExerciseMapper exerciseMapper;
  @Mock private Clock clock;

  @InjectMocks private ExerciseCatalogService service;

  @Test
  void should_handTheRepositoryTheRawQuery_when_aQueryIsGiven() {
    // given: the fold from query to name_normalized lives in one place, the repository's own
    // overload, because q and its LIKE pattern have to come from a single derivation. A service
    // that normalises here would either call the other overload or hand this one a
    // pre-folded value, and both are the second derivation point that mismatch comes from.
    stubEmptySearch();
    ArgumentCaptor<String> q = ArgumentCaptor.forClass(String.class);

    // when
    service.search(USER, criteria("INCLINE Bench", 0));

    // then
    verify(exerciseRepository)
        .search(
            any(), anyBoolean(), q.capture(), any(), any(), any(), any(), any(), any(), anyInt());
    assertThat(q.getValue()).isEqualTo("INCLINE Bench");
  }

  @Test
  void should_forwardEveryFilterToItsOwnParameter_when_theyAreGiven() {
    // given: four adjacent String parameters that a transposition would swap without a compiler
    // complaint, so each carries a value only it can hold
    stubEmptySearch();
    ArgumentCaptor<UUID> userId = ArgumentCaptor.forClass(UUID.class);
    ArgumentCaptor<Boolean> ownedOnly = ArgumentCaptor.forClass(Boolean.class);
    ArgumentCaptor<String> equipment = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<String> muscle = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<String> category = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<String> level = ArgumentCaptor.forClass(String.class);

    // when
    service.search(
        USER,
        new ExerciseSearchCriteria(
            null, "barbell", "chest", "strength", "beginner", true, null, 0));

    // then
    verify(exerciseRepository)
        .search(
            userId.capture(),
            ownedOnly.capture(),
            any(),
            equipment.capture(),
            muscle.capture(),
            category.capture(),
            level.capture(),
            any(),
            any(),
            anyInt());
    assertThat(userId.getValue()).isEqualTo(USER);
    assertThat(ownedOnly.getValue()).isTrue();
    assertThat(equipment.getValue()).isEqualTo("barbell");
    assertThat(muscle.getValue()).isEqualTo("chest");
    assertThat(category.getValue()).isEqualTo("strength");
    assertThat(level.getValue()).isEqualTo("beginner");
  }

  @Test
  void should_overFetchByOne_when_searching() {
    // given: CursorPage.ofEncoded needs limit + 1 rows to know whether another page exists
    stubEmptySearch();
    ArgumentCaptor<Integer> limit = ArgumentCaptor.forClass(Integer.class);

    // when
    service.search(USER, criteria(null, 0));

    // then
    verify(exerciseRepository)
        .search(
            any(), anyBoolean(), any(), any(), any(), any(), any(), any(), any(), limit.capture());
    assertThat(limit.getValue()).isEqualTo(DEFAULT_LIMIT + 1);
  }

  @Test
  void should_resumeFromTheDecodedPosition_when_aCursorIsGiven() {
    // given
    stubEmptySearch();
    String cursor = CursorCodec.encode(new NamePosition("barbell squat", SQUAT));
    ArgumentCaptor<String> cursorName = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<UUID> cursorId = ArgumentCaptor.forClass(UUID.class);

    // when
    service.search(
        USER, new ExerciseSearchCriteria(null, null, null, null, null, false, cursor, 0));

    // then: both halves of the keyset predicate, or the tie-break between two equal names is lost
    verify(exerciseRepository)
        .search(
            any(),
            anyBoolean(),
            any(),
            any(),
            any(),
            any(),
            any(),
            cursorName.capture(),
            cursorId.capture(),
            anyInt());
    assertThat(cursorName.getValue()).isEqualTo("barbell squat");
    assertThat(cursorId.getValue()).isEqualTo(SQUAT);
  }

  @Test
  void should_putTheNormalisedNameInTheCursor_when_anotherPageExists() {
    // given: ExerciseSearchIT's fixture — two catalogue rows whose display names differ but fold
    // to one name_normalized. The query orders by name_normalized and the codec transports
    // whatever it is handed without being able to check it, so a cursor built from the display
    // name lands on the wrong side of the boundary between these two and silently repeats or
    // skips a row. Only the sort key can express where the page ended.
    Exercise squat = row(SQUAT, "Barbell Squat");
    Exercise firstCurl = row(FIRST_CURL, "Zottman Curl");
    Exercise overFetched = row(SECOND_CURL, "ZOTTMAN CURL");
    ExerciseResponse squatResponse = response(squat);
    ExerciseResponse curlResponse = response(firstCurl);
    when(exerciseRepository.search(
            any(), anyBoolean(), any(), any(), any(), any(), any(), any(), any(), anyInt()))
        .thenReturn(List.of(squat, firstCurl, overFetched));
    when(exerciseMapper.toResponse(squat)).thenReturn(squatResponse);
    when(exerciseMapper.toResponse(firstCurl)).thenReturn(curlResponse);

    // when
    CursorPage<ExerciseResponse> page = service.search(USER, criteria(null, PAGE_OF_TWO));

    // then: the over-fetched row is proof of a next page, not a row of this one — it is neither
    // returned nor mapped, which is why no stub exists for it
    assertThat(page.items()).containsExactly(squatResponse, curlResponse);
    assertThat(page.hasMore()).isTrue();
    assertThat(CursorCodec.decodeName(page.nextCursor()))
        .isEqualTo(new NamePosition("zottman curl", FIRST_CURL));
  }

  @Test
  void should_refuseAnotherUsersExercise_when_fetchingOne() {
    // given: 404 rather than 403, so the caller cannot learn that the row exists
    Exercise theirs = row(SQUAT, "Someone Elses Lift");
    theirs.setOwnerId(STRANGER);
    when(exerciseRepository.findById(theirs.getId())).thenReturn(Optional.of(theirs));

    // when / then
    assertThatThrownBy(() -> service.get(USER, theirs.getId()))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void should_returnAnOwnedExercise_when_fetchingOne() {
    // given: the other side of the ownership filter — without it, a filter that hid every owned
    // row would pass the test above
    Exercise mine = row(SQUAT, "My Sled Push");
    mine.setOwnerId(USER);
    ExerciseDetailResponse expected = detail(mine);
    when(exerciseRepository.findById(mine.getId())).thenReturn(Optional.of(mine));
    when(exerciseMapper.toDetail(mine)).thenReturn(expected);

    // when / then
    assertThat(service.get(USER, mine.getId())).isSameAs(expected);
  }

  @Test
  void should_refuseASoftDeletedExercise_when_fetchingOne() {
    // given
    Exercise tombstoned = row(SQUAT, "Barbell Squat");
    tombstoned.setDeletedAt(TOMBSTONED_AT);
    when(exerciseRepository.findById(tombstoned.getId())).thenReturn(Optional.of(tombstoned));

    // when / then
    assertThatThrownBy(() -> service.get(USER, tombstoned.getId()))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void should_refuseAnExerciseThatIsNotThere_when_fetchingOne() {
    // given
    when(exerciseRepository.findById(SQUAT)).thenReturn(Optional.empty());

    // when / then
    assertThatThrownBy(() -> service.get(USER, SQUAT))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void should_returnACatalogueExercise_when_fetchingOne() {
    // given
    Exercise global = row(SQUAT, "Seated Cable Rows");
    ExerciseDetailResponse expected = detail(global);
    when(exerciseRepository.findById(global.getId())).thenReturn(Optional.of(global));
    when(exerciseMapper.toDetail(global)).thenReturn(expected);

    // when
    ExerciseDetailResponse found = service.get(USER, global.getId());

    // then
    assertThat(found).isSameAs(expected);
  }

  @Test
  void should_stampTheTombstoneFromTheInjectedClock_when_anOwnExerciseIsDeleted() {
    // given: the row is a mock rather than a fixture because version has no setter — Hibernate
    // writes it, and the whole point of injecting a Clock is that this instant is knowable in
    // advance, which no assertion against a real one can be
    Exercise mine = mock(Exercise.class);
    when(mine.getOwnerId()).thenReturn(USER);
    when(mine.getVersion()).thenReturn(0);
    when(exerciseRepository.findById(SQUAT)).thenReturn(Optional.of(mine));
    when(clock.instant()).thenReturn(TOMBSTONED_AT);

    // when
    service.delete(USER, SQUAT, 0);

    // then: tombstoned at the instant the clock reported, and saved rather than removed
    verify(mine).setDeletedAt(TOMBSTONED_AT);
    verify(exerciseRepository).saveAndFlush(mine);
    verify(exerciseRepository, never()).delete(any());
  }

  @Test
  void should_defaultToStrength_when_createOmitsDefaultKind() {
    // Given
    ArgumentCaptor<Exercise> saved = ArgumentCaptor.forClass(Exercise.class);

    // When
    service.create(USER, createRequest(null));

    // Then
    verify(exerciseRepository).saveAndFlush(saved.capture());
    assertThat(saved.getValue().getDefaultKind()).isEqualTo(ExerciseKind.STRENGTH);
  }

  @Test
  void should_storeDefaultKind_when_createNamesIt() {
    // Given
    ArgumentCaptor<Exercise> saved = ArgumentCaptor.forClass(Exercise.class);

    // When
    service.create(USER, createRequest(ExerciseKind.CARDIO));

    // Then
    verify(exerciseRepository).saveAndFlush(saved.capture());
    assertThat(saved.getValue().getDefaultKind()).isEqualTo(ExerciseKind.CARDIO);
  }

  @Test
  void should_leaveDefaultKindAlone_when_patchOmitsIt() {
    // Given
    Exercise exercise = row(SQUAT, "Plank");
    exercise.setOwnerId(USER);
    exercise.setDefaultKind(ExerciseKind.HOLD);
    ReflectionTestUtils.setField(exercise, "version", 0);
    when(exerciseRepository.findById(SQUAT)).thenReturn(Optional.of(exercise));

    // When
    service.update(USER, SQUAT, 0, updateRequest("Long Plank", null));

    // Then
    assertThat(exercise.getDefaultKind()).isEqualTo(ExerciseKind.HOLD);
  }

  @Test
  void should_changeDefaultKind_when_patchNamesIt() {
    // Given
    Exercise exercise = row(SQUAT, "Plank");
    exercise.setOwnerId(USER);
    exercise.setDefaultKind(ExerciseKind.HOLD);
    ReflectionTestUtils.setField(exercise, "version", 0);
    when(exerciseRepository.findById(SQUAT)).thenReturn(Optional.of(exercise));

    // When
    service.update(USER, SQUAT, 0, updateRequest(null, ExerciseKind.CARDIO));

    // Then
    assertThat(exercise.getDefaultKind()).isEqualTo(ExerciseKind.CARDIO);
  }

  private void stubEmptySearch() {
    when(exerciseRepository.search(
            any(), anyBoolean(), any(), any(), any(), any(), any(), any(), any(), anyInt()))
        .thenReturn(List.of());
  }

  private static ExerciseSearchCriteria criteria(String q, int limit) {
    return new ExerciseSearchCriteria(q, null, null, null, null, false, null, limit);
  }

  private static CreateExerciseRequest createRequest(ExerciseKind defaultKind) {
    return new CreateExerciseRequest(
        null,
        "Tempo Run",
        null,
        null,
        null,
        null,
        null,
        null,
        List.of(),
        List.of(),
        null,
        defaultKind);
  }

  private static UpdateExerciseRequest updateRequest(String name, ExerciseKind defaultKind) {
    return new UpdateExerciseRequest(
        name, null, null, null, null, null, null, null, null, defaultKind, null);
  }

  private static Exercise row(UUID id, String name) {
    Exercise exercise = new Exercise();
    exercise.setId(id);
    exercise.setName(name);
    exercise.setNameNormalized(NameNormalizer.normalize(name));
    exercise.setSource(ExerciseSource.FREE_EXERCISE_DB);
    return exercise;
  }

  private static ExerciseResponse response(Exercise exercise) {
    return new ExerciseResponse(
        exercise.getId(),
        exercise.getName(),
        null,
        null,
        null,
        null,
        List.of(),
        List.of(),
        exercise.getSource());
  }

  private static ExerciseDetailResponse detail(Exercise exercise) {
    return new ExerciseDetailResponse(
        exercise.getId(),
        exercise.getName(),
        null,
        null,
        null,
        null,
        null,
        null,
        List.of(),
        List.of(),
        List.of(),
        List.of(),
        exercise.getSource(),
        exercise.getOwnerId(),
        null,
        null,
        null,
        0,
        null);
  }

  @ParameterizedTest
  @EnumSource(ClearableField.class)
  void should_clearNamedFieldAndWriteResponse_when_clearOnlyRequestIsGiven(ClearableField field) {
    // Given
    Exercise exercise = populatedOwnedRow();
    when(exerciseRepository.findById(SQUAT)).thenReturn(Optional.of(exercise));
    when(exerciseRepository.saveAndFlush(exercise)).thenReturn(exercise);
    ExerciseDetailResponse response = detail(exercise);
    when(exerciseMapper.toDetail(exercise)).thenReturn(response);

    // When
    ExerciseDetailResponse result = service.update(USER, SQUAT, 0, clearing(Set.of(field)));

    // Then
    assertThat(exercise.getForce()).isEqualTo(field == ClearableField.FORCE ? null : "pull");
    assertThat(exercise.getLevel()).isEqualTo(field == ClearableField.LEVEL ? null : "beginner");
    assertThat(exercise.getMechanic())
        .isEqualTo(field == ClearableField.MECHANIC ? null : "compound");
    assertThat(exercise.getEquipment())
        .isEqualTo(field == ClearableField.EQUIPMENT ? null : "cable");
    assertThat(exercise.getCategory())
        .isEqualTo(field == ClearableField.CATEGORY ? null : "strength");
    assertThat(exercise.getName()).isEqualTo("Custom Lift");
    assertThat(result).isSameAs(response);
    verify(exerciseRepository).saveAndFlush(exercise);
    verify(exerciseMapper).toDetail(exercise);
  }

  @Test
  void should_refuseStrangersRowWithoutWriting_when_clearOnlyRequestIsGiven() {
    // Given
    Exercise exercise = populatedOwnedRow();
    when(exerciseRepository.findById(SQUAT)).thenReturn(Optional.of(exercise));

    // When / Then
    assertThatThrownBy(
            () -> service.update(STRANGER, SQUAT, 0, clearing(Set.of(ClearableField.FORCE))))
        .isInstanceOf(ResourceNotFoundException.class);
    verify(exerciseRepository, never()).saveAndFlush(any());
    assertThat(exercise.getForce()).isEqualTo("pull");
  }

  @Test
  void should_refuseCatalogueWithoutWriting_when_clearOnlyRequestIsGiven() {
    // Given
    Exercise exercise = populatedOwnedRow();
    exercise.setOwnerId(null);
    when(exerciseRepository.findById(SQUAT)).thenReturn(Optional.of(exercise));

    // When / Then
    assertThatThrownBy(() -> service.update(USER, SQUAT, 0, clearing(Set.of(ClearableField.FORCE))))
        .isInstanceOf(ForbiddenOperationException.class);
    verify(exerciseRepository, never()).saveAndFlush(any());
    assertThat(exercise.getForce()).isEqualTo("pull");
  }

  @Test
  void should_refuseStaleVersionWithoutWriting_when_clearOnlyRequestIsGiven() {
    // Given
    Exercise exercise = populatedOwnedRow();
    when(exerciseRepository.findById(SQUAT)).thenReturn(Optional.of(exercise));

    // When / Then
    assertThatThrownBy(() -> service.update(USER, SQUAT, 1, clearing(Set.of(ClearableField.FORCE))))
        .isInstanceOf(VersionConflictException.class);
    verify(exerciseRepository, never()).saveAndFlush(any());
    assertThat(exercise.getForce()).isEqualTo("pull");
  }

  private static UpdateExerciseRequest clearing(Set<ClearableField> fields) {
    return new UpdateExerciseRequest(
        null, null, null, null, null, null, null, null, null, null, fields);
  }

  private static Exercise populatedOwnedRow() {
    Exercise exercise = row(SQUAT, "Custom Lift");
    exercise.setOwnerId(USER);
    exercise.setForce("pull");
    exercise.setLevel("beginner");
    exercise.setMechanic("compound");
    exercise.setEquipment("cable");
    exercise.setCategory("strength");
    ReflectionTestUtils.setField(exercise, "version", 0);
    return exercise;
  }
}
