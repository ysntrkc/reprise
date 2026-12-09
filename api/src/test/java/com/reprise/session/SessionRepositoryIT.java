package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;

/**
 * Owner-scoped lookups, the filtered/unfiltered child lookups reconciliation needs, and the
 * cursor-paginated history query, proved against real rows in PostgreSQL rather than against the
 * entities alone.
 *
 * <p>{@code @Transactional}, matching {@code SessionMappingIT} rather than {@code
 * RoutineRepositoryIT}: this class inserts real rows into {@code users} through {@link
 * #insertUser(String)}, and one Postgres container serves every IT class in a run. Left
 * uncommitted, those rows would corrupt an absolute-count assertion elsewhere in the suite — see
 * {@code SessionMappingIT}'s javadoc for the reproduction. The rollback this annotation buys keeps
 * the shared container clean of this class's fixtures once each test method ends.
 */
@Transactional
class SessionRepositoryIT extends AbstractIntegrationTest {

  @Autowired private WorkoutSessionRepository workoutSessionRepository;
  @Autowired private SessionExerciseRepository sessionExerciseRepository;
  @Autowired private ExerciseSetRepository exerciseSetRepository;
  @Autowired private JdbcTemplate jdbc;

  private static final Sort HISTORY_ORDER =
      Sort.by(Sort.Order.desc("performedOn"), Sort.Order.desc("id"));

  // Copied from RoutineRepositoryIT / SessionMappingIT — AbstractIntegrationTest supplies
  // neither jdbc nor this helper.
  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Session Repository Probe");
    return id;
  }

  // session_exercises.exercise_id is a real FK to exercises, which has
  // chk_exercises_source CHECK (source IN ('FREE_EXERCISE_DB','USER')) — 'USER' is legal.
  private UUID insertExercise(String name) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO exercises (id, name, name_normalized, source) VALUES (?, ?, ?, 'USER')",
        id,
        name,
        name.toLowerCase());
    return id;
  }

  private WorkoutSession insertSession(UUID userId, LocalDate performedOn) {
    WorkoutSession session = new WorkoutSession();
    session.setId(UuidV7.generate());
    session.setUserId(userId);
    session.setPerformedOn(performedOn);
    session.setStatus(SessionStatus.DRAFT);
    return workoutSessionRepository.saveAndFlush(session);
  }

  private void tombstone(WorkoutSession session) {
    session.setDeletedAt(Instant.parse("2026-08-01T00:00:00Z"));
    workoutSessionRepository.saveAndFlush(session);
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

  private ExerciseSet insertSet(UUID sessionExerciseId, int setIndex) {
    ExerciseSet set = new ExerciseSet();
    set.setId(UuidV7.generate());
    set.setSessionExerciseId(sessionExerciseId);
    set.setSetIndex((short) setIndex);
    set.setSetType(SetType.WORKING);
    set.setCompleted(true);
    return exerciseSetRepository.saveAndFlush(set);
  }

  private void tombstone(ExerciseSet set) {
    set.setDeletedAt(Instant.parse("2026-08-01T00:00:00Z"));
    exerciseSetRepository.saveAndFlush(set);
  }

  // workout_sessions.routine_id is a real FK to routines; a minimal row is enough to satisfy it.
  private UUID insertRoutine(UUID ownerId, String name) {
    UUID id = UuidV7.generate();
    jdbc.update("INSERT INTO routines (id, owner_id, name) VALUES (?, ?, ?)", id, ownerId, name);
    return id;
  }

  // workout_sessions.place_id is a real FK to places; a minimal row is enough to satisfy it.
  private UUID insertPlace(UUID ownerId, String name) {
    UUID id = UuidV7.generate();
    jdbc.update("INSERT INTO places (id, owner_id, name) VALUES (?, ?, ?)", id, ownerId, name);
    return id;
  }

  /**
   * The full-attribute variant {@link SessionSpecifications#atPlace}, {@link
   * SessionSpecifications#fromRoutine} and {@link SessionSpecifications#withStatus} need — {@link
   * #insertSession(UUID, LocalDate)} above only ever writes {@code DRAFT} with no place or routine.
   * {@code chk_sessions_completed} requires {@code completed_at} for {@code COMPLETED}, so this
   * sets one whenever the caller asks for that status.
   */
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

  // ---------------------------------------------------------------------------------------------
  // WorkoutSessionRepository.findByIdAndUserIdAndDeletedAtIsNull — the owner scope
  // ---------------------------------------------------------------------------------------------

  @Test
  void should_returnTheSession_when_callerIsItsOwnerAndItIsLive() {
    // given
    UUID owner = insertUser("owner-scope-hit@example.com");
    WorkoutSession session = insertSession(owner, LocalDate.parse("2026-08-10"));

    // when
    Optional<WorkoutSession> found =
        workoutSessionRepository.findByIdAndUserIdAndDeletedAtIsNull(session.getId(), owner);

    // then
    assertThat(found).isPresent();
    assertThat(found.get().getId()).isEqualTo(session.getId());
  }

  @Test
  void should_returnNothing_when_theSessionBelongsToAnotherUser() {
    // given
    UUID owner = insertUser("owner-scope-owner@example.com");
    UUID stranger = insertUser("owner-scope-stranger@example.com");
    WorkoutSession session = insertSession(owner, LocalDate.parse("2026-08-10"));

    // when
    Optional<WorkoutSession> found =
        workoutSessionRepository.findByIdAndUserIdAndDeletedAtIsNull(session.getId(), stranger);

    // then
    assertThat(found).isEmpty();
  }

  @Test
  void should_returnNothing_when_theSessionIsTombstoned() {
    // given
    UUID owner = insertUser("owner-scope-tombstone@example.com");
    WorkoutSession session = insertSession(owner, LocalDate.parse("2026-08-10"));
    tombstone(session);

    // when
    Optional<WorkoutSession> found =
        workoutSessionRepository.findByIdAndUserIdAndDeletedAtIsNull(session.getId(), owner);

    // then
    assertThat(found).isEmpty();
  }

  // ---------------------------------------------------------------------------------------------
  // SessionExerciseRepository — the filtered/unfiltered pair, and the bulk lookup
  // ---------------------------------------------------------------------------------------------

  @Test
  void should_excludeTombstonedAndOrderByOrderIndex_when_theFilteredLookupIsUsed() {
    // given — inserted out of display order, on purpose
    UUID owner = insertUser("session-exercises-filtered@example.com");
    UUID exerciseId = insertExercise("Bench Press");
    WorkoutSession session = insertSession(owner, LocalDate.parse("2026-08-10"));
    SessionExercise second = insertSessionExercise(session.getId(), exerciseId, 2);
    SessionExercise first = insertSessionExercise(session.getId(), exerciseId, 1);
    SessionExercise deleted = insertSessionExercise(session.getId(), exerciseId, 3);
    tombstone(deleted);

    // when
    List<SessionExercise> live =
        sessionExerciseRepository.findBySessionIdAndDeletedAtIsNullOrderByOrderIndexAsc(
            session.getId());

    // then
    assertThat(live)
        .extracting(SessionExercise::getId)
        .containsExactly(first.getId(), second.getId());
  }

  @Test
  void should_returnTheTombstonedRow_when_theUnfilteredLookupIsUsed() {
    // given — reconciling a replacement must see this row to revive it, not insert a duplicate
    UUID owner = insertUser("session-exercises-unfiltered@example.com");
    UUID exerciseId = insertExercise("Deadlift");
    WorkoutSession session = insertSession(owner, LocalDate.parse("2026-08-10"));
    SessionExercise live = insertSessionExercise(session.getId(), exerciseId, 1);
    SessionExercise deleted = insertSessionExercise(session.getId(), exerciseId, 2);
    tombstone(deleted);

    // when
    List<SessionExercise> all = sessionExerciseRepository.findBySessionId(session.getId());

    // then
    assertThat(all)
        .extracting(SessionExercise::getId)
        .containsExactlyInAnyOrder(live.getId(), deleted.getId());
  }

  @Test
  void
      should_returnChildrenOfSeveralSessions_when_findBySessionIdInAndDeletedAtIsNullIsCalledOnce() {
    // given — two sessions, each with one live exercise, plus a tombstone that must not appear
    UUID owner = insertUser("session-exercises-bulk@example.com");
    UUID exerciseId = insertExercise("Overhead Press");
    WorkoutSession sessionA = insertSession(owner, LocalDate.parse("2026-08-10"));
    WorkoutSession sessionB = insertSession(owner, LocalDate.parse("2026-08-11"));
    SessionExercise exerciseA = insertSessionExercise(sessionA.getId(), exerciseId, 1);
    SessionExercise exerciseB = insertSessionExercise(sessionB.getId(), exerciseId, 1);
    SessionExercise deletedInA = insertSessionExercise(sessionA.getId(), exerciseId, 2);
    tombstone(deletedInA);

    // when
    List<SessionExercise> children =
        sessionExerciseRepository.findBySessionIdInAndDeletedAtIsNull(
            List.of(sessionA.getId(), sessionB.getId()));

    // then
    assertThat(children)
        .extracting(SessionExercise::getId)
        .containsExactlyInAnyOrder(exerciseA.getId(), exerciseB.getId());
  }

  // ---------------------------------------------------------------------------------------------
  // ExerciseSetRepository — the filtered/unfiltered pair, at the leaf level
  // ---------------------------------------------------------------------------------------------

  @Test
  void should_excludeTombstonedAndOrderBySetIndex_when_theFilteredLookupIsUsed() {
    // given — inserted out of display order, on purpose
    UUID owner = insertUser("sets-filtered@example.com");
    UUID exerciseId = insertExercise("Barbell Row");
    WorkoutSession session = insertSession(owner, LocalDate.parse("2026-08-10"));
    SessionExercise sessionExercise = insertSessionExercise(session.getId(), exerciseId, 1);
    ExerciseSet second = insertSet(sessionExercise.getId(), 2);
    ExerciseSet first = insertSet(sessionExercise.getId(), 1);
    ExerciseSet deleted = insertSet(sessionExercise.getId(), 3);
    tombstone(deleted);

    // when
    List<ExerciseSet> live =
        exerciseSetRepository.findBySessionExerciseIdInAndDeletedAtIsNullOrderBySetIndexAsc(
            List.of(sessionExercise.getId()));

    // then
    assertThat(live).extracting(ExerciseSet::getId).containsExactly(first.getId(), second.getId());
  }

  @Test
  void should_returnTheTombstonedRow_when_theUnfilteredSetLookupIsUsed() {
    // given — reconciling a replacement must see this row to revive it, not insert a duplicate
    UUID owner = insertUser("sets-unfiltered@example.com");
    UUID exerciseId = insertExercise("Farmer Carry");
    WorkoutSession session = insertSession(owner, LocalDate.parse("2026-08-10"));
    SessionExercise sessionExercise = insertSessionExercise(session.getId(), exerciseId, 1);
    ExerciseSet live = insertSet(sessionExercise.getId(), 1);
    ExerciseSet deleted = insertSet(sessionExercise.getId(), 2);
    tombstone(deleted);

    // when
    List<ExerciseSet> all =
        exerciseSetRepository.findBySessionExerciseIdIn(List.of(sessionExercise.getId()));

    // then
    assertThat(all)
        .extracting(ExerciseSet::getId)
        .containsExactlyInAnyOrder(live.getId(), deleted.getId());
  }

  /**
   * A deferred item from Task 3's review: {@link SessionExerciseRepository}'s javadoc for {@code
   * findBySessionIdInAndDeletedAtIsNull} documents at length that Spring Data's derived {@code
   * …In(…)} binds an empty collection to a single {@code NULL} parameter ({@code
   * org.springframework.data.jpa.repository.query.ParameterMetadataProvider$ParameterMetadata
   * #toCollection}), so it becomes {@code session_exercise_id IN (NULL)} and matches zero rows —
   * but until Task 5 (the first task that calls these methods with a possibly-empty collection) no
   * test exercised it. Both the filtered and unfiltered lookups are checked here, against a table
   * that is not already empty, so a wrong implementation that matched everything would be caught
   * rather than hidden behind an empty result either way would produce.
   */
  @Test
  void should_matchNoRows_when_theFilteredSetLookupIsGivenAnEmptyCollection() {
    // given
    UUID owner = insertUser("sets-empty-filtered@example.com");
    UUID exerciseId = insertExercise("Empty Filtered Probe");
    WorkoutSession session = insertSession(owner, LocalDate.parse("2026-08-10"));
    SessionExercise sessionExercise = insertSessionExercise(session.getId(), exerciseId, 1);
    insertSet(sessionExercise.getId(), 1);

    // when
    List<ExerciseSet> matched =
        exerciseSetRepository.findBySessionExerciseIdInAndDeletedAtIsNullOrderBySetIndexAsc(
            List.of());

    // then: zero rows, not an exception and not every row in the table
    assertThat(matched).isEmpty();
  }

  @Test
  void should_matchNoRows_when_theUnfilteredSetLookupIsGivenAnEmptyCollection() {
    // given
    UUID owner = insertUser("sets-empty-unfiltered@example.com");
    UUID exerciseId = insertExercise("Empty Unfiltered Probe");
    WorkoutSession session = insertSession(owner, LocalDate.parse("2026-08-10"));
    SessionExercise sessionExercise = insertSessionExercise(session.getId(), exerciseId, 1);
    insertSet(sessionExercise.getId(), 1);

    // when
    List<ExerciseSet> matched = exerciseSetRepository.findBySessionExerciseIdIn(List.of());

    // then
    assertThat(matched).isEmpty();
  }

  // ---------------------------------------------------------------------------------------------
  // The history query — Specifications, ordering, keyset continuation and containment
  // ---------------------------------------------------------------------------------------------

  /**
   * Three sessions across two dates: {@code newest} on its own day, and {@code tieHigh} / {@code
   * tieLow} sharing the older day — the case the id half of the keyset predicate exists for. {@code
   * tieHigh} is the one Postgres itself orders first under {@code id DESC}; only {@code tieHigh}
   * holds the probe exercise, and holds it twice.
   *
   * <p><b>Which of the two rows that is is not decided by which one was inserted first.</b> {@code
   * UuidV7} sets its within-millisecond tie-break with {@code RANDOM.nextInt(RAND_A_BOUND)} — a
   * random draw, not a monotonic counter — so two ids minted in the same millisecond have no
   * guaranteed relative order; creation order only happened to predict it often enough to look
   * reliable. {@link #insertHistoryFixture} asks Postgres which id it considers higher, the same
   * authority {@code id DESC} itself queries against, rather than assuming.
   */
  private record HistoryFixture(
      UUID owner,
      UUID exerciseId,
      WorkoutSession newest,
      WorkoutSession tieHigh,
      WorkoutSession tieLow) {}

  private HistoryFixture insertHistoryFixture() {
    UUID owner = insertUser("history-" + UuidV7.generate() + "@example.com");
    UUID exerciseId = insertExercise("Back Squat");
    WorkoutSession newest = insertSession(owner, LocalDate.parse("2026-08-14"));
    WorkoutSession sessionA = insertSession(owner, LocalDate.parse("2026-08-12"));
    WorkoutSession sessionB = insertSession(owner, LocalDate.parse("2026-08-12"));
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
    return new HistoryFixture(owner, exerciseId, newest, tieHigh, tieLow);
  }

  private List<WorkoutSession> page(Specification<WorkoutSession> spec, int size) {
    return workoutSessionRepository
        .findAll(spec, PageRequest.of(0, size, HISTORY_ORDER))
        .getContent();
  }

  @Test
  void should_orderNewestFirstTieBrokenByIdDescending_when_aPageIsRequested() {
    // given
    HistoryFixture fixture = insertHistoryFixture();
    Specification<WorkoutSession> spec =
        Specification.allOf(
            SessionSpecifications.ownedBy(fixture.owner()), SessionSpecifications.notDeleted());

    // when
    List<WorkoutSession> firstPage = page(spec, 10);

    // then
    assertThat(firstPage)
        .extracting(WorkoutSession::getId)
        .containsExactly(
            fixture.newest().getId(), fixture.tieHigh().getId(), fixture.tieLow().getId());
  }

  @Test
  void should_continueRatherThanRestart_when_theCursorCrossesASameDayTie() {
    // given
    HistoryFixture fixture = insertHistoryFixture();
    Specification<WorkoutSession> base =
        Specification.allOf(
            SessionSpecifications.ownedBy(fixture.owner()), SessionSpecifications.notDeleted());

    // when — page size 1 from the start, then continuing past the newest session
    List<WorkoutSession> firstPage = page(base, 1);
    Specification<WorkoutSession> afterNewest =
        Specification.allOf(
            base,
            SessionSpecifications.after(
                fixture.newest().getPerformedOn(), fixture.newest().getId()));
    List<WorkoutSession> secondPage = page(afterNewest, 1);
    // and — continuing again, now crossing the same-day tie between tieHigh and tieLow
    Specification<WorkoutSession> afterTieHigh =
        Specification.allOf(
            base,
            SessionSpecifications.after(
                fixture.tieHigh().getPerformedOn(), fixture.tieHigh().getId()));
    List<WorkoutSession> thirdPage = page(afterTieHigh, 1);

    // then — every row appears exactly once, in the newest-first order, none skipped or repeated
    assertThat(firstPage)
        .extracting(WorkoutSession::getId)
        .containsExactly(fixture.newest().getId());
    assertThat(secondPage)
        .extracting(WorkoutSession::getId)
        .containsExactly(fixture.tieHigh().getId());
    assertThat(thirdPage)
        .extracting(WorkoutSession::getId)
        .containsExactly(fixture.tieLow().getId());
  }

  @Test
  void should_returnTheSessionExactlyOnce_when_itHoldsTheFilteredExerciseTwice() {
    // given
    HistoryFixture fixture = insertHistoryFixture();
    Specification<WorkoutSession> spec =
        Specification.allOf(
            SessionSpecifications.ownedBy(fixture.owner()),
            SessionSpecifications.notDeleted(),
            SessionSpecifications.containsExercise(fixture.exerciseId()));

    // when
    List<WorkoutSession> matched = page(spec, 10);

    // then — tieHigh holds the exercise twice (two session_exercises rows); a join would double it
    assertThat(matched)
        .extracting(WorkoutSession::getId)
        .containsExactly(fixture.tieHigh().getId());
  }

  // ---------------------------------------------------------------------------------------------
  // The remaining optional filters: date range, place, routine, status — and their null branches
  // ---------------------------------------------------------------------------------------------

  @Test
  void should_filterByPerformedOnRangeInclusive_when_fromAndToAreGiven() {
    // given — one session on each bound and one outside, all owned by the same caller
    UUID owner = insertUser("history-range@example.com");
    WorkoutSession before = insertSession(owner, LocalDate.parse("2026-08-01"));
    WorkoutSession lowerBound = insertSession(owner, LocalDate.parse("2026-08-05"));
    WorkoutSession within = insertSession(owner, LocalDate.parse("2026-08-10"));
    WorkoutSession upperBound = insertSession(owner, LocalDate.parse("2026-08-15"));
    WorkoutSession after = insertSession(owner, LocalDate.parse("2026-08-20"));
    Specification<WorkoutSession> spec =
        Specification.allOf(
            SessionSpecifications.ownedBy(owner),
            SessionSpecifications.notDeleted(),
            SessionSpecifications.performedOnOrAfter(LocalDate.parse("2026-08-05")),
            SessionSpecifications.performedOnOrBefore(LocalDate.parse("2026-08-15")));

    // when
    List<WorkoutSession> matched = page(spec, 10);

    // then — both bounds are inclusive, and both sessions outside the range are excluded
    assertThat(matched)
        .extracting(WorkoutSession::getId)
        .containsExactlyInAnyOrder(lowerBound.getId(), within.getId(), upperBound.getId());
    assertThat(matched)
        .extracting(WorkoutSession::getId)
        .doesNotContain(before.getId(), after.getId());
  }

  @Test
  void should_filterByPlace_when_placeIsGiven() {
    // given
    UUID owner = insertUser("history-place@example.com");
    UUID gym = insertPlace(owner, "Gym");
    UUID home = insertPlace(owner, "Home");
    WorkoutSession atGym =
        insertSession(owner, LocalDate.parse("2026-08-10"), gym, SessionStatus.DRAFT, null);
    insertSession(owner, LocalDate.parse("2026-08-11"), home, SessionStatus.DRAFT, null);
    Specification<WorkoutSession> spec =
        Specification.allOf(
            SessionSpecifications.ownedBy(owner),
            SessionSpecifications.notDeleted(),
            SessionSpecifications.atPlace(gym));

    // when
    List<WorkoutSession> matched = page(spec, 10);

    // then
    assertThat(matched).extracting(WorkoutSession::getId).containsExactly(atGym.getId());
  }

  @Test
  void should_filterByRoutine_when_routineIdIsGiven() {
    // given
    UUID owner = insertUser("history-routine@example.com");
    UUID routineId = insertRoutine(owner, "Push Day");
    WorkoutSession fromRoutine =
        insertSession(owner, LocalDate.parse("2026-08-10"), null, SessionStatus.DRAFT, routineId);
    insertSession(owner, LocalDate.parse("2026-08-11"), null, SessionStatus.DRAFT, null);
    Specification<WorkoutSession> spec =
        Specification.allOf(
            SessionSpecifications.ownedBy(owner),
            SessionSpecifications.notDeleted(),
            SessionSpecifications.fromRoutine(routineId));

    // when
    List<WorkoutSession> matched = page(spec, 10);

    // then
    assertThat(matched).extracting(WorkoutSession::getId).containsExactly(fromRoutine.getId());
  }

  @Test
  void should_filterByStatus_when_statusIsGiven() {
    // given
    UUID owner = insertUser("history-status@example.com");
    WorkoutSession completed =
        insertSession(owner, LocalDate.parse("2026-08-10"), null, SessionStatus.COMPLETED, null);
    insertSession(owner, LocalDate.parse("2026-08-11"), null, SessionStatus.DRAFT, null);
    Specification<WorkoutSession> spec =
        Specification.allOf(
            SessionSpecifications.ownedBy(owner),
            SessionSpecifications.notDeleted(),
            SessionSpecifications.withStatus(SessionStatus.COMPLETED));

    // when
    List<WorkoutSession> matched = page(spec, 10);

    // then
    assertThat(matched).extracting(WorkoutSession::getId).containsExactly(completed.getId());
  }

  /**
   * Every optional filter method returns {@code null} rather than an always-true predicate — see
   * {@code SessionSpecifications}'s own javadoc. This proves the contract for all seven at once:
   * passing every one of them {@code null} must leave the caller's other predicates as the only
   * ones in effect, and must not silently exclude everything.
   *
   * <p>The nulls are dropped before {@code Specification.allOf(...)} because that is what {@code
   * SessionPageReader.specification} does. It did not have to: {@code allOf} used to ignore a null
   * member, and the Spring Data JPA that ships with Boot 4 throws on one instead. The convention
   * these factories follow is unchanged — the filtering just has an owner now, and both this test
   * and the production reader go through it.
   */
  @Test
  void should_returnEverythingUnfiltered_when_everyOptionalFilterIsNull() {
    // given
    HistoryFixture fixture = insertHistoryFixture();
    Specification<WorkoutSession> spec =
        Specification.allOf(
            Stream.of(
                    SessionSpecifications.ownedBy(fixture.owner()),
                    SessionSpecifications.notDeleted(),
                    SessionSpecifications.performedOnOrAfter(null),
                    SessionSpecifications.performedOnOrBefore(null),
                    SessionSpecifications.atPlace(null),
                    SessionSpecifications.fromRoutine(null),
                    SessionSpecifications.withStatus(null),
                    SessionSpecifications.containsExercise(null),
                    SessionSpecifications.after(null, null))
                .filter(Objects::nonNull)
                .toList());

    // when
    List<WorkoutSession> matched = page(spec, 10);

    // then — every session in the fixture, none dropped by a filter that should be a no-op
    assertThat(matched)
        .extracting(WorkoutSession::getId)
        .containsExactlyInAnyOrder(
            fixture.newest().getId(), fixture.tieHigh().getId(), fixture.tieLow().getId());
  }
}
