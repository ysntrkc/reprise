package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;

import com.reprise.common.dto.CursorPage;
import com.reprise.common.util.CursorCodec;
import com.reprise.common.util.CursorCodec.Position;
import com.reprise.common.util.UuidV7;
import com.reprise.session.dto.response.WorkoutSessionSummary;

/**
 * {@code SessionPageReader.list}, with the repositories and mapper mocked — the overfetch, the bulk
 * exercise count and the delegation to the mapper, none of which needs a real database. The
 * Specification composition itself is proved against real rows in {@code SessionRepositoryIT}, and
 * the whole path end to end in {@code SessionHistoryIT}. This class exists deliberately where
 * {@code com.reprise.routine.RoutinePageReader} has no unit test of its own — {@code
 * RoutineSearchCriteria}'s own javadoc notes that every test still reaches it through {@code
 * RoutineService}'s delegation.
 */
@ExtendWith(MockitoExtension.class)
class SessionPageReaderTest {

  private static final UUID USER = UUID.fromString("018f2c00-0000-7000-8000-0000000000aa");
  private static final Sort HISTORY_ORDER =
      Sort.by(Sort.Order.desc("performedOn"), Sort.Order.desc("id"));

  @Mock private WorkoutSessionRepository workoutSessionRepository;
  @Mock private SessionExerciseRepository sessionExerciseRepository;
  @Mock private SessionMapper sessionMapper;

  private static WorkoutSession session(UUID id, LocalDate performedOn) {
    WorkoutSession session = new WorkoutSession();
    session.setId(id);
    session.setPerformedOn(performedOn);
    return session;
  }

  private static UUID newId() {
    return UuidV7.generate();
  }

  @Test
  void should_requestOneMoreRowThanTheLimit_when_queryingTheRepository() {
    // given: a criteria with an explicit limit of 2 — the repository must be asked for 3, in the
    // fixed history order, so the extra row can prove another page exists without being returned
    SessionSearchCriteria criteria = SessionSearchCriteria.builder().limit(2).build();
    when(workoutSessionRepository.findAll(
            any(Specification.class), eq(PageRequest.of(0, 3, HISTORY_ORDER))))
        .thenReturn(new PageImpl<>(List.of()));

    // when
    SessionPageReader.list(
        workoutSessionRepository, sessionExerciseRepository, sessionMapper, USER, criteria);

    // then
    verify(workoutSessionRepository)
        .findAll(any(Specification.class), eq(PageRequest.of(0, 3, HISTORY_ORDER)));
  }

  @Test
  void should_returnHasMoreFalseAndNoCursor_when_thePageFitsWithinTheLimit() {
    // given: exactly one row, under any limit — no overfetch was needed to fill the page
    WorkoutSession only = session(newId(), LocalDate.parse("2026-08-15"));
    SessionSearchCriteria criteria = SessionSearchCriteria.builder().limit(5).build();
    when(workoutSessionRepository.findAll(any(Specification.class), any(PageRequest.class)))
        .thenReturn(new PageImpl<>(List.of(only)));
    when(sessionExerciseRepository.findBySessionIdInAndDeletedAtIsNull(List.of(only.getId())))
        .thenReturn(List.of());
    WorkoutSessionSummary summary =
        new WorkoutSessionSummary(only.getId(), only.getPerformedOn(), null, null, 0, 0, null);
    when(sessionMapper.toSummary(only, 0)).thenReturn(summary);

    // when
    CursorPage<WorkoutSessionSummary> page =
        SessionPageReader.list(
            workoutSessionRepository, sessionExerciseRepository, sessionMapper, USER, criteria);

    // then
    assertThat(page.items()).containsExactly(summary);
    assertThat(page.hasMore()).isFalse();
    assertThat(page.nextCursor()).isNull();
  }

  @Test
  void should_dropTheOverfetchedRowAndEncodeItsPredecessorAsTheCursor_when_moreRowsExist() {
    // given: limit 1, but the repository (mocked as if PostgreSQL over-fetched) returns 2 rows —
    // the second is the proof of another page and must not reach the caller
    WorkoutSession first = session(newId(), LocalDate.parse("2026-08-15"));
    WorkoutSession second = session(newId(), LocalDate.parse("2026-08-10"));
    SessionSearchCriteria criteria = SessionSearchCriteria.builder().limit(1).build();
    when(workoutSessionRepository.findAll(any(Specification.class), any(PageRequest.class)))
        .thenReturn(new PageImpl<>(List.of(first, second)));
    when(sessionExerciseRepository.findBySessionIdInAndDeletedAtIsNull(List.of(first.getId())))
        .thenReturn(List.of());
    WorkoutSessionSummary summary =
        new WorkoutSessionSummary(first.getId(), first.getPerformedOn(), null, null, 0, 0, null);
    when(sessionMapper.toSummary(first, 0)).thenReturn(summary);

    // when
    CursorPage<WorkoutSessionSummary> page =
        SessionPageReader.list(
            workoutSessionRepository, sessionExerciseRepository, sessionMapper, USER, criteria);

    // then: only the first row is returned, and the second (dropped) row is never asked about
    assertThat(page.items()).containsExactly(summary);
    assertThat(page.hasMore()).isTrue();
    assertThat(page.nextCursor()).isNotNull();
    // and: the cursor encodes the predecessor's own position, not the dropped row's — decoding it
    // and asserting on the raw string both prove the same thing, but decoding is what an
    // implementation that encoded the dropped row instead would actually fail on
    assertThat(CursorCodec.decode(page.nextCursor()))
        .isEqualTo(new Position(first.getPerformedOn(), first.getId()));
    verify(sessionExerciseRepository, never())
        .findBySessionIdInAndDeletedAtIsNull(List.of(second.getId()));
  }

  @Test
  void should_countLiveExercisesForTheWholePageInOneQuery_when_severalSessionsAreReturned() {
    // given: two sessions on the page — the bulk count must be one call carrying both ids, not
    // one call per session
    WorkoutSession sessionA = session(newId(), LocalDate.parse("2026-08-15"));
    WorkoutSession sessionB = session(newId(), LocalDate.parse("2026-08-14"));
    SessionSearchCriteria criteria = SessionSearchCriteria.builder().limit(5).build();
    when(workoutSessionRepository.findAll(any(Specification.class), any(PageRequest.class)))
        .thenReturn(new PageImpl<>(List.of(sessionA, sessionB)));
    SessionExercise childOfA = new SessionExercise();
    childOfA.setSessionId(sessionA.getId());
    SessionExercise firstChildOfB = new SessionExercise();
    firstChildOfB.setSessionId(sessionB.getId());
    SessionExercise secondChildOfB = new SessionExercise();
    secondChildOfB.setSessionId(sessionB.getId());
    when(sessionExerciseRepository.findBySessionIdInAndDeletedAtIsNull(
            List.of(sessionA.getId(), sessionB.getId())))
        .thenReturn(List.of(childOfA, firstChildOfB, secondChildOfB));
    when(sessionMapper.toSummary(any(WorkoutSession.class), anyInt()))
        .thenAnswer(
            invocation ->
                new WorkoutSessionSummary(
                    invocation.<WorkoutSession>getArgument(0).getId(),
                    null,
                    null,
                    null,
                    invocation.getArgument(1),
                    0,
                    null));

    // when
    SessionPageReader.list(
        workoutSessionRepository, sessionExerciseRepository, sessionMapper, USER, criteria);

    // then: exactly one call to the bulk finder, and the counts it fed the mapper are 1 and 2
    verify(sessionExerciseRepository, times(1))
        .findBySessionIdInAndDeletedAtIsNull(List.of(sessionA.getId(), sessionB.getId()));
    verify(sessionMapper).toSummary(sessionA, 1);
    verify(sessionMapper).toSummary(sessionB, 2);
  }

  @Test
  void should_skipTheCountQuery_when_thePageIsEmpty() {
    // given: no sessions matched at all
    SessionSearchCriteria criteria = SessionSearchCriteria.builder().limit(5).build();
    when(workoutSessionRepository.findAll(any(Specification.class), any(PageRequest.class)))
        .thenReturn(new PageImpl<>(List.of()));

    // when
    CursorPage<WorkoutSessionSummary> page =
        SessionPageReader.list(
            workoutSessionRepository, sessionExerciseRepository, sessionMapper, USER, criteria);

    // then: no round trip spent counting the children of a page that has none
    assertThat(page.items()).isEmpty();
    verifyNoInteractions(sessionExerciseRepository);
  }
}
