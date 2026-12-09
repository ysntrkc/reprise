package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.dto.CursorPage;
import com.reprise.common.util.UuidV7;
import com.reprise.session.dto.response.WorkoutSessionSummary;

/**
 * {@code WorkoutSessionService.list} against real rows: cursor continuation across a same-day tie,
 * every optional filter, and the {@code exerciseId} exists-not-join contract. {@code
 * SessionRepositoryIT} proves the same {@link SessionSpecifications} and ordering directly against
 * the repository; this class proves the whole read path — {@link SessionSearchCriteria}'s cursor
 * encode/decode round trip included — the way a controller will eventually call it.
 *
 * <p>Not {@code @Transactional}, matching {@code SessionReadIT}: {@code WorkoutSessionService.list}
 * is transactional on its own, and every fixture row here is written directly rather than through a
 * nested transaction that class's own annotation would otherwise create.
 */
class SessionHistoryIT extends AbstractIntegrationTest {

  @Autowired private WorkoutSessionService workoutSessionService;
  @Autowired private WorkoutSessionRepository workoutSessionRepository;
  @Autowired private SessionExerciseRepository sessionExerciseRepository;
  @Autowired private JdbcTemplate jdbc;

  // Copied from SessionRepositoryIT — AbstractIntegrationTest supplies neither jdbc nor these
  // helpers.
  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Session History Probe");
    return id;
  }

  private UUID insertExercise(String name) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO exercises (id, name, name_normalized, source) VALUES (?, ?, ?, 'USER')",
        id,
        name,
        name.toLowerCase());
    return id;
  }

  private UUID insertRoutine(UUID ownerId, String name) {
    UUID id = UuidV7.generate();
    jdbc.update("INSERT INTO routines (id, owner_id, name) VALUES (?, ?, ?)", id, ownerId, name);
    return id;
  }

  private UUID insertPlace(UUID ownerId, String name) {
    UUID id = UuidV7.generate();
    jdbc.update("INSERT INTO places (id, owner_id, name) VALUES (?, ?, ?)", id, ownerId, name);
    return id;
  }

  private WorkoutSession insertSession(
      UUID userId, LocalDate performedOn, UUID placeId, SessionStatus status, UUID routineId) {
    WorkoutSession session = new WorkoutSession();
    session.setId(UuidV7.generate());
    session.setUserId(userId);
    session.setRoutineId(routineId);
    session.setPerformedOn(performedOn);
    session.setPlaceId(placeId);
    session.setStatus(status);
    if (status == SessionStatus.COMPLETED) {
      session.setCompletedAt(Instant.parse("2026-08-10T12:00:00Z"));
    }
    return workoutSessionRepository.saveAndFlush(session);
  }

  private SessionExercise insertSessionExercise(UUID sessionId, UUID exerciseId, int orderIndex) {
    SessionExercise exercise = new SessionExercise();
    exercise.setId(UuidV7.generate());
    exercise.setSessionId(sessionId);
    exercise.setExerciseId(exerciseId);
    exercise.setOrderIndex((short) orderIndex);
    exercise.setKind(SessionExerciseKind.STRENGTH);
    return sessionExerciseRepository.saveAndFlush(exercise);
  }

  private void tombstone(SessionExercise exercise) {
    exercise.setDeletedAt(Instant.parse("2026-08-01T00:00:00Z"));
    sessionExerciseRepository.saveAndFlush(exercise);
  }

  /**
   * Four sessions across three dates: {@code newest} on its own day, {@code tieHigh}/{@code tieLow}
   * sharing the middle day, and {@code oldest} on its own day — the id tie-break falls exactly on
   * the boundary a {@code limit=2} page cuts at, so continuation and the tie-break are exercised by
   * the same fixture rather than two separate ones.
   *
   * <p>Which of the two same-day sessions sorts first is not decided by insertion order — {@code
   * UuidV7} breaks a within-millisecond tie with a random draw, not a counter, matching {@code
   * SessionRepositoryIT}'s own {@code insertHistoryFixture}. Postgres itself, the same authority
   * {@code id DESC} queries against, is asked which id it considers higher.
   */
  private record HistoryFixture(
      UUID owner,
      UUID exerciseId,
      WorkoutSession newest,
      WorkoutSession tieHigh,
      WorkoutSession tieLow,
      WorkoutSession oldest) {}

  private HistoryFixture insertHistoryFixture() {
    UUID owner = insertUser(uniqueEmail("history"));
    UUID exerciseId = insertExercise("Back Squat");
    WorkoutSession newest =
        insertSession(owner, LocalDate.parse("2026-08-15"), null, SessionStatus.DRAFT, null);
    WorkoutSession sessionA =
        insertSession(owner, LocalDate.parse("2026-08-12"), null, SessionStatus.DRAFT, null);
    WorkoutSession sessionB =
        insertSession(owner, LocalDate.parse("2026-08-12"), null, SessionStatus.DRAFT, null);
    WorkoutSession oldest =
        insertSession(owner, LocalDate.parse("2026-08-10"), null, SessionStatus.DRAFT, null);
    UUID higherId =
        jdbc.queryForObject(
            "SELECT id FROM workout_sessions WHERE id IN (?, ?) ORDER BY id DESC LIMIT 1",
            UUID.class,
            sessionA.getId(),
            sessionB.getId());
    WorkoutSession tieHigh = sessionA.getId().equals(higherId) ? sessionA : sessionB;
    WorkoutSession tieLow = tieHigh == sessionA ? sessionB : sessionA;
    insertSessionExercise(tieHigh.getId(), exerciseId, 1);
    insertSessionExercise(tieHigh.getId(), exerciseId, 2);
    return new HistoryFixture(owner, exerciseId, newest, tieHigh, tieLow, oldest);
  }

  @Test
  void should_continueRatherThanRestart_when_pagingAcrossASameDayTie() {
    // given
    HistoryFixture fixture = insertHistoryFixture();

    // when — first page of two, then the second page following its own cursor. Both criteria are
    // built through from(Map) rather than the builder, the same path a controller would take from
    // a real query string — this is the path Step 5's mutation targets, and the builder call
    // elsewhere in this class would not have noticed it forcing cursor to null.
    CursorPage<WorkoutSessionSummary> firstPage =
        workoutSessionService.list(
            fixture.owner(), SessionSearchCriteria.from(Map.of("limit", new String[] {"2"})));
    CursorPage<WorkoutSessionSummary> secondPage =
        workoutSessionService.list(
            fixture.owner(),
            SessionSearchCriteria.from(
                Map.of(
                    "limit", new String[] {"2"},
                    "cursor", new String[] {firstPage.nextCursor()})));

    // then — the first page holds the newest session and the higher-sorting half of the tie
    assertThat(firstPage.items())
        .extracting(WorkoutSessionSummary::id)
        .containsExactly(fixture.newest().getId(), fixture.tieHigh().getId());
    assertThat(firstPage.hasMore()).isTrue();
    assertThat(firstPage.nextCursor()).isNotNull();

    // and — the second page continues with the other half of the tie and the oldest session,
    // rather than restarting at the newest session again
    assertThat(secondPage.items())
        .extracting(WorkoutSessionSummary::id)
        .containsExactly(fixture.tieLow().getId(), fixture.oldest().getId());
    assertThat(secondPage.hasMore()).isFalse();
    assertThat(secondPage.nextCursor()).isNull();

    // and — every session in the fixture appears exactly once across both pages
    List<UUID> allIds =
        List.of(
            firstPage.items().get(0).id(),
            firstPage.items().get(1).id(),
            secondPage.items().get(0).id(),
            secondPage.items().get(1).id());
    assertThat(allIds)
        .containsExactlyInAnyOrder(
            fixture.newest().getId(),
            fixture.tieHigh().getId(),
            fixture.tieLow().getId(),
            fixture.oldest().getId());
  }

  @Test
  void should_returnTheSessionExactlyOnce_when_itHoldsTheFilteredExerciseTwice() {
    // given
    HistoryFixture fixture = insertHistoryFixture();

    // when
    CursorPage<WorkoutSessionSummary> page =
        workoutSessionService.list(
            fixture.owner(),
            SessionSearchCriteria.builder().exerciseId(fixture.exerciseId()).build());

    // then — tieHigh holds the exercise twice (two session_exercises rows); a join would double it
    assertThat(page.items())
        .extracting(WorkoutSessionSummary::id)
        .containsExactly(fixture.tieHigh().getId());
  }

  @Test
  void should_reportTwoLiveExercises_when_theSessionHasTwoAndOneTombstoned() {
    // given: tieHigh has two live session_exercises rows from the fixture, plus a third that is
    // tombstoned and must not be counted
    HistoryFixture fixture = insertHistoryFixture();
    SessionExercise deleted =
        insertSessionExercise(fixture.tieHigh().getId(), fixture.exerciseId(), 3);
    tombstone(deleted);

    // when
    CursorPage<WorkoutSessionSummary> page =
        workoutSessionService.list(
            fixture.owner(),
            SessionSearchCriteria.builder().exerciseId(fixture.exerciseId()).build());

    // then
    assertThat(page.items()).extracting(WorkoutSessionSummary::exerciseCount).containsExactly(2);
  }

  @Test
  void should_filterByPerformedOnRangeInclusive_when_fromAndToAreGiven() {
    // given — one session on each bound and one outside, all owned by the same caller
    UUID owner = insertUser(uniqueEmail("session-history-range"));
    insertSession(owner, LocalDate.parse("2026-08-01"), null, SessionStatus.DRAFT, null);
    WorkoutSession lowerBound =
        insertSession(owner, LocalDate.parse("2026-08-05"), null, SessionStatus.DRAFT, null);
    WorkoutSession upperBound =
        insertSession(owner, LocalDate.parse("2026-08-15"), null, SessionStatus.DRAFT, null);
    insertSession(owner, LocalDate.parse("2026-08-20"), null, SessionStatus.DRAFT, null);

    // when
    CursorPage<WorkoutSessionSummary> page =
        workoutSessionService.list(
            owner,
            SessionSearchCriteria.builder()
                .from(LocalDate.parse("2026-08-05"))
                .to(LocalDate.parse("2026-08-15"))
                .build());

    // then — both bounds are inclusive, and both sessions outside the range are excluded
    assertThat(page.items())
        .extracting(WorkoutSessionSummary::id)
        .containsExactlyInAnyOrder(lowerBound.getId(), upperBound.getId());
  }

  @Test
  void should_filterByPlace_when_placeIsGiven() {
    // given
    UUID owner = insertUser(uniqueEmail("session-history-place"));
    UUID gym = insertPlace(owner, "Gym");
    UUID home = insertPlace(owner, "Home");
    WorkoutSession atGym =
        insertSession(owner, LocalDate.parse("2026-08-10"), gym, SessionStatus.DRAFT, null);
    insertSession(owner, LocalDate.parse("2026-08-11"), home, SessionStatus.DRAFT, null);

    // when
    CursorPage<WorkoutSessionSummary> page =
        workoutSessionService.list(owner, SessionSearchCriteria.builder().placeId(gym).build());

    // then
    assertThat(page.items()).extracting(WorkoutSessionSummary::id).containsExactly(atGym.getId());
  }

  @Test
  void should_filterByRoutine_when_routineIdIsGiven() {
    // given
    UUID owner = insertUser(uniqueEmail("session-history-routine"));
    UUID routineId = insertRoutine(owner, "Push Day");
    WorkoutSession fromRoutine =
        insertSession(owner, LocalDate.parse("2026-08-10"), null, SessionStatus.DRAFT, routineId);
    insertSession(owner, LocalDate.parse("2026-08-11"), null, SessionStatus.DRAFT, null);

    // when
    CursorPage<WorkoutSessionSummary> page =
        workoutSessionService.list(
            owner, SessionSearchCriteria.builder().routineId(routineId).build());

    // then
    assertThat(page.items())
        .extracting(WorkoutSessionSummary::id)
        .containsExactly(fromRoutine.getId());
  }

  @Test
  void should_filterByStatus_when_statusIsGiven() {
    // given
    UUID owner = insertUser(uniqueEmail("session-history-status"));
    WorkoutSession completed =
        insertSession(owner, LocalDate.parse("2026-08-10"), null, SessionStatus.COMPLETED, null);
    insertSession(owner, LocalDate.parse("2026-08-11"), null, SessionStatus.DRAFT, null);

    // when
    CursorPage<WorkoutSessionSummary> page =
        workoutSessionService.list(
            owner, SessionSearchCriteria.builder().status(SessionStatus.COMPLETED).build());

    // then
    assertThat(page.items())
        .extracting(WorkoutSessionSummary::id)
        .containsExactly(completed.getId());
  }

  @Test
  void should_excludeAnotherUsersSessions_when_listingHistory() {
    // given
    UUID owner = insertUser(uniqueEmail("session-history-owner-scope-owner"));
    UUID stranger = insertUser(uniqueEmail("session-history-owner-scope-stranger"));
    WorkoutSession mine =
        insertSession(owner, LocalDate.parse("2026-08-10"), null, SessionStatus.DRAFT, null);
    insertSession(stranger, LocalDate.parse("2026-08-11"), null, SessionStatus.DRAFT, null);

    // when
    CursorPage<WorkoutSessionSummary> page =
        workoutSessionService.list(owner, SessionSearchCriteria.builder().build());

    // then
    assertThat(page.items()).extracting(WorkoutSessionSummary::id).containsExactly(mine.getId());
  }
}
