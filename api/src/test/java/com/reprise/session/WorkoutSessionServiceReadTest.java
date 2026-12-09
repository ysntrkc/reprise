package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.reprise.exception.ResourceNotFoundException;
import com.reprise.place.PlaceLinkResolver;
import com.reprise.session.dto.response.WorkoutSessionResponse;

/**
 * {@code WorkoutSessionService.get}, with every repository and the mapper mocked.
 *
 * <p>{@code require}'s three refusal cases — missing, tombstoned, another user's session — collapse
 * to one outcome here: {@link WorkoutSessionRepository#findByIdAndUserIdAndDeletedAtIsNull} already
 * folds owner scoping and the tombstone filter into its {@code WHERE} clause, so from this
 * service's own vantage point all three look identical, an empty {@link Optional}. That collapse is
 * the point — it is what keeps a stranger's session indistinguishable from one that never existed.
 * The three cases are told apart in {@code SessionReadIT}, against real rows.
 */
@ExtendWith(MockitoExtension.class)
class WorkoutSessionServiceReadTest {

  private static final UUID USER = UUID.fromString("018f2c00-0000-7000-8000-0000000000aa");
  private static final UUID SESSION = UUID.fromString("018f2c00-0000-7000-8000-0000000000d1");
  private static final UUID EXERCISE_ONE = UUID.fromString("018f2c00-0000-7000-8000-0000000000c1");
  private static final UUID EXERCISE_TWO = UUID.fromString("018f2c00-0000-7000-8000-0000000000c2");

  private static final Instant NOW = Instant.parse("2026-08-15T10:15:00Z");

  @Mock private WorkoutSessionRepository workoutSessionRepository;
  @Mock private SessionExerciseRepository sessionExerciseRepository;
  @Mock private ExerciseSetRepository exerciseSetRepository;
  @Mock private SessionExerciseReconciler reconciler;
  @Mock private SessionMapper sessionMapper;
  @Mock private EntityManager entityManager;
  @Mock private LastValuesReader lastValuesReader;

  /**
   * Never invoked here: this class exercises only {@code get}, {@code list} and {@code lastValues}.
   */
  @Mock private SessionWritePipeline sessionWritePipeline;

  /** Never invoked here, for the same reason {@link #sessionWritePipeline} is not. */
  @Mock private SessionFromRoutineDrafter sessionFromRoutineDrafter;

  /** Never invoked here, for the same reason {@link #sessionWritePipeline} is not. */
  @Mock private SessionReplaceWriter sessionReplaceWriter;

  @Mock private SessionRoutineLinkResolver sessionRoutineLinkResolver;
  @Mock private ExportRowRepository exportRowRepository;
  @Mock private PlaceLinkResolver placeLinkResolver;

  private WorkoutSessionService service;

  @BeforeEach
  void setUp() {
    service =
        new WorkoutSessionService(
            workoutSessionRepository,
            sessionExerciseRepository,
            exerciseSetRepository,
            reconciler,
            sessionMapper,
            entityManager,
            Clock.fixed(NOW, ZoneOffset.UTC),
            lastValuesReader,
            sessionWritePipeline,
            sessionFromRoutineDrafter,
            sessionReplaceWriter,
            sessionRoutineLinkResolver,
            exportRowRepository,
            placeLinkResolver);
  }

  @Test
  void should_returnWhatTheMapperProducedFromTheStoredExercisesAndSets_when_found() {
    // given: a session with two exercises, each carrying one set
    WorkoutSession session = new WorkoutSession();
    session.setId(SESSION);
    when(workoutSessionRepository.findByIdAndUserIdAndDeletedAtIsNull(SESSION, USER))
        .thenReturn(Optional.of(session));
    SessionExercise first = new SessionExercise();
    first.setId(EXERCISE_ONE);
    SessionExercise second = new SessionExercise();
    second.setId(EXERCISE_TWO);
    List<SessionExercise> exercises = List.of(first, second);
    when(sessionExerciseRepository.findBySessionIdAndDeletedAtIsNullOrderByOrderIndexAsc(SESSION))
        .thenReturn(exercises);
    ExerciseSet setOne = new ExerciseSet();
    setOne.setId(UUID.fromString("018f2c00-0000-7000-8000-0000000000e1"));
    setOne.setSessionExerciseId(EXERCISE_ONE);
    ExerciseSet setTwo = new ExerciseSet();
    setTwo.setId(UUID.fromString("018f2c00-0000-7000-8000-0000000000e2"));
    setTwo.setSessionExerciseId(EXERCISE_TWO);
    when(exerciseSetRepository.findBySessionExerciseIdInAndDeletedAtIsNullOrderBySetIndexAsc(
            List.of(EXERCISE_ONE, EXERCISE_TWO)))
        .thenReturn(List.of(setOne, setTwo));
    WorkoutSessionResponse expected =
        new WorkoutSessionResponse(
            SESSION,
            null,
            LocalDate.parse("2026-08-15"),
            null,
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
            session,
            exercises,
            Map.of(EXERCISE_ONE, List.of(setOne), EXERCISE_TWO, List.of(setTwo))))
        .thenReturn(expected);

    // when
    WorkoutSessionResponse result = service.get(USER, SESSION);

    // then: exactly what the mapper built, and nothing this method touches along the way
    assertThat(result).isSameAs(expected);
  }

  @Test
  void should_queryTheSetsExactlyOnce_when_theSessionHasSeveralExercises() {
    // given: the no-N+1 claim — one call to the batched finder carrying every exercise's id,
    // never one call per exercise
    WorkoutSession session = new WorkoutSession();
    session.setId(SESSION);
    when(workoutSessionRepository.findByIdAndUserIdAndDeletedAtIsNull(SESSION, USER))
        .thenReturn(Optional.of(session));
    SessionExercise first = new SessionExercise();
    first.setId(EXERCISE_ONE);
    SessionExercise second = new SessionExercise();
    second.setId(EXERCISE_TWO);
    List<SessionExercise> exercises = List.of(first, second);
    when(sessionExerciseRepository.findBySessionIdAndDeletedAtIsNullOrderByOrderIndexAsc(SESSION))
        .thenReturn(exercises);
    when(exerciseSetRepository.findBySessionExerciseIdInAndDeletedAtIsNullOrderBySetIndexAsc(
            List.of(EXERCISE_ONE, EXERCISE_TWO)))
        .thenReturn(List.of());
    when(sessionMapper.toDetail(session, exercises, Map.of())).thenReturn(null);

    // when
    service.get(USER, SESSION);

    // then: exactly one call to the repository method regardless of how many exercises it covers
    verify(exerciseSetRepository, times(1))
        .findBySessionExerciseIdInAndDeletedAtIsNullOrderBySetIndexAsc(
            List.of(EXERCISE_ONE, EXERCISE_TWO));
  }

  @Test
  void should_skipTheSetsLookupAndPassTheMapperAnEmptyList_when_theSessionHasNoExercises() {
    // given: a session with no exercises at all
    WorkoutSession session = new WorkoutSession();
    session.setId(SESSION);
    when(workoutSessionRepository.findByIdAndUserIdAndDeletedAtIsNull(SESSION, USER))
        .thenReturn(Optional.of(session));
    when(sessionExerciseRepository.findBySessionIdAndDeletedAtIsNullOrderByOrderIndexAsc(SESSION))
        .thenReturn(List.of());

    // when
    service.get(USER, SESSION);

    // then: no round trip for sets when there are no exercises to load them for, and the mapper
    // is handed an empty list, never a null
    verify(exerciseSetRepository, never())
        .findBySessionExerciseIdInAndDeletedAtIsNullOrderBySetIndexAsc(List.of());
    verify(sessionMapper).toDetail(session, List.of(), Map.of());
  }

  @Test
  void should_throwResourceNotFound_when_noVisibleSessionMatches() {
    // given: findByIdAndUserIdAndDeletedAtIsNull already answers "missing", "tombstoned" and
    // "someone else's" identically — an empty Optional
    when(workoutSessionRepository.findByIdAndUserIdAndDeletedAtIsNull(SESSION, USER))
        .thenReturn(Optional.empty());

    // when
    Throwable thrown = catchThrowable(() -> service.get(USER, SESSION));

    // then: 404, and nothing past the lookup is touched
    assertThat(thrown).isInstanceOf(ResourceNotFoundException.class);
    verifyNoInteractions(sessionExerciseRepository, exerciseSetRepository, sessionMapper);
  }
}
