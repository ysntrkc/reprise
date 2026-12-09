package com.reprise.routine;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.dto.CursorPage;
import com.reprise.common.util.UuidV7;
import com.reprise.routine.dto.response.RoutineDetailResponse;
import com.reprise.routine.dto.response.RoutineExerciseResponse;
import com.reprise.routine.dto.response.RoutineSummaryResponse;

/**
 * The two read paths against real rows.
 *
 * <p>Three things no unit test can reach. A cursor is only proved by the query that consumes it,
 * and {@code RoutineServiceReadTest} mocks the repository that runs it — so a cursor carrying the
 * right value into the wrong predicate is invisible there. A tombstoned child is excluded by a
 * {@code WHERE} clause, which a stubbed lookup cannot demonstrate; behind a mock the filter is a
 * method name. And the number of statements a page costs is a property of Hibernate, not of the
 * service's call graph.
 *
 * <p>Named for the list because that is the larger half; the detail read is here too rather than in
 * a second {@code @SpringBootTest} class, which would buy two assertions their own file and nothing
 * else — the context is the same one either way.
 */
@Transactional
class RoutineListIT extends AbstractIntegrationTest {

  private static final Instant TOMBSTONED_AT = Instant.parse("2026-08-12T09:00:00Z");

  /** Wide enough that every fixture below fits on one page unless the test says otherwise. */
  private static final int WHOLE_PAGE = 50;

  private static final int PAGE_OF_TWO = 2;

  /** One statement for the page of routines, one for that page's children. Nothing else. */
  private static final long STATEMENTS_PER_PAGE = 2;

  @Autowired private RoutineService routineService;
  @Autowired private RoutineRepository routineRepository;
  @Autowired private RoutineExerciseRepository routineExerciseRepository;
  @Autowired private EntityManager entityManager;
  @Autowired private JdbcTemplate jdbc;

  @AfterEach
  void stopCountingStatements() {
    // The SessionFactory is a singleton in a context the whole suite shares, so statistics left on
    // would be paid for by every test class that runs after this one.
    statistics().setStatisticsEnabled(false);
  }

  // Copied from CustomExerciseIT:604, with only the probe's display name changed —
  // AbstractIntegrationTest supplies neither jdbc nor this helper, and lifting it into a shared
  // fixture waits on a forcing change, not to be done here. See RoutineMappingIT.
  private UUID insertPlace(UUID ownerId, String name) {
    UUID id = UuidV7.generate();
    jdbc.update("INSERT INTO places (id, owner_id, name) VALUES (?, ?, ?)", id, ownerId, name);
    return id;
  }

  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Routine List Probe");
    return id;
  }

  private UUID insertRoutine(UUID ownerId, String name) {
    Routine routine = new Routine();
    routine.setId(UuidV7.generate());
    routine.setOwnerId(ownerId);
    routine.setName(name);
    routine.setPlaceId(insertPlace(ownerId, "Gym"));
    return routineRepository.save(routine).getId();
  }

  private UUID insertChild(UUID routineId, int orderIndex, boolean tombstoned) {
    RoutineExercise child = new RoutineExercise();
    child.setId(UuidV7.generate());
    child.setRoutineId(routineId);
    child.setCustomName("Entry " + orderIndex);
    child.setOrderIndex((short) orderIndex);
    child.setKind(RoutineExerciseKind.STRENGTH);
    if (tombstoned) {
      child.setDeletedAt(TOMBSTONED_AT);
    }
    return routineExerciseRepository.save(child).getId();
  }

  /**
   * Sends the fixture to the database and empties the persistence context, so that what the reads
   * below see is what PostgreSQL returned rather than the instances this test just built.
   */
  private void settle() {
    entityManager.flush();
    entityManager.clear();
  }

  @Test
  void should_returnTheRestOfTheListExactlyOnce_when_theCursorIsFollowed() {
    // given: inserted out of order, so a page that comes back alphabetical came back from the
    // query's ORDER BY and not from the order of insertion
    UUID owner = insertUser("routine-list-page@example.com");
    insertRoutine(owner, "Charlie Day");
    insertRoutine(owner, "Alpha Day");
    insertRoutine(owner, "Bravo Day");
    settle();

    // when
    CursorPage<RoutineSummaryResponse> first =
        routineService.list(owner, new RoutineSearchCriteria(false, null, PAGE_OF_TWO));

    // then
    assertThat(first.items())
        .extracting(RoutineSummaryResponse::name)
        .containsExactly("Alpha Day", "Bravo Day");
    assertThat(first.hasMore()).isTrue();
    assertThat(first.nextCursor()).isNotNull();

    // when: the client hands back what it was given
    CursorPage<RoutineSummaryResponse> second =
        routineService.list(
            owner, new RoutineSearchCriteria(false, first.nextCursor(), PAGE_OF_TWO));

    // then: the third routine, once — neither the boundary row repeated nor skipped
    assertThat(second.items())
        .extracting(RoutineSummaryResponse::name)
        .containsExactly("Charlie Day");
    assertThat(second.hasMore()).isFalse();
    assertThat(second.nextCursor()).isNull();
  }

  @Test
  void should_countOnlyTheLiveChildren_when_listing() {
    // given: two live entries and a tombstone. A count over the raw rows would say three, and a
    // list screen would promise an exercise the routine no longer has.
    UUID owner = insertUser("routine-list-count@example.com");
    UUID routineId = insertRoutine(owner, "Leg Day");
    insertChild(routineId, 0, false);
    insertChild(routineId, 1, false);
    insertChild(routineId, 2, true);
    settle();

    // when
    CursorPage<RoutineSummaryResponse> page =
        routineService.list(owner, new RoutineSearchCriteria(false, null, WHOLE_PAGE));

    // then
    assertThat(page.items())
        .singleElement()
        .extracting(RoutineSummaryResponse::exerciseCount)
        .isEqualTo(2);
  }

  @Test
  void should_leaveOutATombstonedChild_when_readingOneRoutine() {
    // given: the tombstone sits between the two live entries, so a detail response that returned
    // it would be visible in the order as well as in the count
    UUID owner = insertUser("routine-detail-tombstone@example.com");
    UUID routineId = insertRoutine(owner, "Push Day");
    UUID firstLive = insertChild(routineId, 0, false);
    insertChild(routineId, 1, true);
    UUID secondLive = insertChild(routineId, 2, false);
    settle();

    // when
    RoutineDetailResponse detail = routineService.get(owner, routineId);

    // then
    assertThat(detail.exercises())
        .extracting(RoutineExerciseResponse::id)
        .containsExactly(firstLive, secondLive);
    assertThat(detail.exercises())
        .extracting(RoutineExerciseResponse::orderIndex)
        .containsExactly((short) 0, (short) 2);
  }

  /**
   * The N+1 this page's children lookup exists to avoid, measured rather than argued: a per-routine
   * lookup would cost one statement per row, so the count would rise with the page.
   */
  @Test
  void should_costTheSameNumberOfStatements_when_thePageHoldsFiveRoutinesInsteadOfOne() {
    // given
    UUID oneRoutine = insertUser("routine-list-one@example.com");
    insertChild(insertRoutine(oneRoutine, "Solo Day"), 0, false);
    UUID fiveRoutines = insertUser("routine-list-five@example.com");
    for (int i = 0; i < 5; i++) {
      UUID routineId = insertRoutine(fiveRoutines, "Day " + i);
      insertChild(routineId, 0, false);
      insertChild(routineId, 1, false);
    }
    settle();

    // when
    long forOne = statementsWhileListing(oneRoutine, 1);
    long forFive = statementsWhileListing(fiveRoutines, 5);

    // then
    assertThat(forOne).isEqualTo(STATEMENTS_PER_PAGE);
    assertThat(forFive).isEqualTo(forOne);
  }

  /**
   * Statements issued by one call to {@code list}, with the page size it returned checked on the
   * way past. A fixture that seeded nothing would measure a page that never reaches the children
   * lookup at all, and two equal counts of one statement each would look like the bound holding.
   */
  private long statementsWhileListing(UUID owner, int expectedRoutines) {
    Statistics statistics = statistics();
    statistics.setStatisticsEnabled(true);
    statistics.clear();
    CursorPage<RoutineSummaryResponse> page =
        routineService.list(owner, new RoutineSearchCriteria(false, null, WHOLE_PAGE));
    long statements = statistics.getPrepareStatementCount();
    assertThat(page.items()).hasSize(expectedRoutines);
    return statements;
  }

  private Statistics statistics() {
    return entityManager.getEntityManagerFactory().unwrap(SessionFactory.class).getStatistics();
  }
}
