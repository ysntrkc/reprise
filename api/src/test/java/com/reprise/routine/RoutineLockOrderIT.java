package com.reprise.routine;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.hibernate.cfg.AvailableSettings;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.routine.dto.request.CreateRoutineRequest;
import com.reprise.routine.dto.request.ReplaceRoutineRequest;
import com.reprise.routine.dto.request.RoutineExerciseFields;

/**
 * <b>The lock ordering that keeps {@code replace} and {@code delete} from deadlocking each other,
 * asserted against the SQL actually sent.</b>
 *
 * <p>Both methods touch the same two tables in one transaction. If one takes {@code routines}
 * before {@code routine_exercises} and the other takes them the other way round, two concurrent
 * requests on one routine are an ABBA deadlock: PostgreSQL breaks it with {@code 40P01}, which no
 * handler in {@code GlobalExceptionHandler} claims, so a legitimate request gets a 500.
 *
 * <p><b>Neither half of that invariant can be expressed as a call order</b>, which is why this
 * class exists beside the unit tests.
 *
 * <ul>
 *   <li>{@code delete} calls {@code entityManager.lock} before it touches a child, and {@code
 *       RoutineServicePatchDeleteTest} pins that with an {@code InOrder} chain — but a call order
 *       is not a statement order, and only this class can say the {@code SELECT … FOR UPDATE}
 *       really precedes the child writes.
 *   <li><b>{@code replace} is the harder half and had no guard on the ordering at all.</b> It calls
 *       {@code reconcile} — which reads the children and stages their writes — <em>before</em>
 *       {@code entityManager.lock}, so its call order is the wrong way round on purpose. Its safety
 *       rests entirely on {@code PESSIMISTIC_FORCE_INCREMENT} issuing its {@code UPDATE} eagerly
 *       rather than folding it into the flush.
 * </ul>
 *
 * <p>Measured, because the obvious thing to say here is not true: swapping that constant to {@code
 * OPTIMISTIC_FORCE_INCREMENT} does red four other tests — two in {@code RoutineServiceReplaceTest}
 * that pin the mode itself, and two in {@code RoutineReplaceIT} that pin the version deltas. None
 * of them fails <em>for the ordering</em>, though, and the mode assertions would stay green by
 * construction against any change that deferred the increment without touching the constant. This
 * class is the only test that reads the order, and under that swap it reports the child write
 * landing before the parent's lock.
 *
 * <p>Single-threaded and deterministic: it reads the statement stream rather than staging a race,
 * so there is nothing to flake. What it cannot prove is that PostgreSQL takes a row lock where we
 * think it does; that much is read from the statements themselves — {@code FOR UPDATE} and {@code
 * UPDATE} both lock the row they name.
 */
@Import(RoutineLockOrderIT.InspectedStatements.class)
class RoutineLockOrderIT extends AbstractIntegrationTest {

  /**
   * Registers the collector with Hibernate. A {@code StatementInspector} is the only hook that sees
   * every statement in issue order, including the {@code SELECT … FOR UPDATE} a lock request emits,
   * which no repository call and no log assertion can observe.
   */
  @TestConfiguration(proxyBeanMethods = false)
  static class InspectedStatements {

    @Bean
    IssuedStatements issuedStatements() {
      return new IssuedStatements();
    }

    @Bean
    HibernatePropertiesCustomizer inspectEveryStatement(IssuedStatements statements) {
      return properties -> properties.put(AvailableSettings.STATEMENT_INSPECTOR, statements);
    }
  }

  /** Every statement Hibernate issued, in order, since the last {@link #reset()}. */
  static class IssuedStatements implements StatementInspector {

    private final List<String> sql = Collections.synchronizedList(new ArrayList<>());

    @Override
    public String inspect(String statement) {
      sql.add(statement.toLowerCase(Locale.ROOT));
      return statement;
    }

    void reset() {
      sql.clear();
    }

    List<String> issued() {
      return List.copyOf(sql);
    }
  }

  @Autowired private RoutineService routineService;
  @Autowired private JdbcTemplate jdbc;

  @BeforeEach
  void truncateUsersBefore() {
    jdbc.execute("TRUNCATE users CASCADE");
  }

  @AfterEach
  void truncateUsersAfter() {
    jdbc.execute("TRUNCATE users CASCADE");
  }

  @Autowired private IssuedStatements statements;

  @Test
  void should_lockTheRoutineBeforeItWritesAChild_when_deleting() {
    // given: a routine with two exercises, all of it already written and out of the way
    UUID owner = insertUser("routine-lock-delete@example.com");
    UUID routineId = UuidV7.generate();
    routineService.create(
        owner,
        new CreateRoutineRequest(
            routineId,
            "Push Day",
            null,
            insertPlace(owner, "Gym"),
            null,
            List.of(
                entry(UuidV7.generate(), "Sled Push", (short) 0),
                entry(UuidV7.generate(), "Farmer Carry", (short) 1))),
        null);
    int held = version(routineId);
    statements.reset();

    // when
    routineService.delete(owner, routineId, held);

    // then
    List<String> issued = statements.issued();
    assertRoutineLockedFirst(issued);

    // and it is the explicit lock that does it, rather than the routine's own UPDATE arriving
    // first by luck — though not for the reason an earlier version of this comment gave. Measured,
    // with the lock deleted: `update routines` still precedes `update routine_exercises`, but not
    // because `order_updates: true` (application.yml) sorts them by entity name — `saveAndFlush`
    // on the routine runs before `tombstoneAll` stages any child write at all, so at that flush
    // only the routine is dirty and `order_updates` never gets a chance to sort it against a child.
    // That ordering is a property of the call sequence, not of the lock, which is exactly why the
    // lock's own contribution can only be shown by removing it and reading the SQL, as this test
    // does — a refactor that folds the flush and the tombstone together would remove the structural
    // reason too, silently, and only the FOR UPDATE assertion below would still catch it.
    String lock = issued.get(firstMatch(issued, RoutineLockOrderIT::locksTheRoutine));
    assertThat(lock).startsWith("select");
    assertThat(takesARowWriteLock(lock))
        .withFailMessage("the first locking statement takes no row lock: %s", lock)
        .isTrue();
  }

  @Test
  void should_lockTheRoutineBeforeItWritesAChild_when_replacingOnlyTheExerciseList() {
    // given: a replacement that re-sends every routine field unchanged and rewrites only the
    // exercise list. That is the case the forced increment exists for, and the strictest one for
    // ordering: with no dirty routine field there is no UPDATE of its own to take the lock, so the
    // forced increment is the only statement that can — and only if it runs eagerly.
    UUID owner = insertUser("routine-lock-replace@example.com");
    UUID routineId = UuidV7.generate();
    UUID dropped = UuidV7.generate();
    UUID placeId = insertPlace(owner, "Gym");
    routineService.create(
        owner,
        new CreateRoutineRequest(
            routineId,
            "Pull Day",
            "Back and biceps",
            placeId,
            null,
            List.of(entry(dropped, "Chin Up", (short) 0))),
        null);
    int held = version(routineId);
    statements.reset();

    // when: same name, same description, same place — only the children differ
    routineService.replace(
        owner,
        routineId,
        held,
        new ReplaceRoutineRequest(
            "Pull Day",
            "Back and biceps",
            placeId,
            false,
            null,
            List.of(entry(UuidV7.generate(), "Face Pull", (short) 0)),
            null),
        null);

    // then
    assertRoutineLockedFirst(statements.issued());
  }

  /**
   * The invariant itself: the first statement that takes a lock on the {@code routines} row comes
   * before the first statement that writes a child.
   *
   * <p>Reading the children is not what deadlocks — a plain {@code SELECT} takes no row lock — so
   * the child side of the comparison is deliberately the first {@code UPDATE}, not the first
   * mention of the table.
   */
  private static void assertRoutineLockedFirst(List<String> issued) {
    int routineLock = firstMatch(issued, RoutineLockOrderIT::locksTheRoutine);
    int childWrite = firstMatch(issued, sql -> sql.startsWith("update routine_exercises"));

    assertThat(routineLock)
        .withFailMessage(
            "no statement locked the routines row; issued:%n%s", String.join("%n", issued))
        .isNotNegative();
    assertThat(childWrite)
        .withFailMessage(
            "no statement wrote a child, so this proves nothing; issued:%n%s",
            String.join("%n", issued))
        .isNotNegative();
    assertThat(routineLock)
        .withFailMessage(
            "the routines row was locked at statement %d, after a child was written at %d:%n%s",
            routineLock, childWrite, String.join("%n", issued))
        .isLessThan(childWrite);
  }

  /**
   * A locking {@code SELECT} — what {@code PESSIMISTIC_WRITE} emits — or any {@code UPDATE
   * routines}, which is what {@code PESSIMISTIC_FORCE_INCREMENT} emits and what a dirty routine
   * field writes. Both take the row's write lock for the rest of the transaction.
   */
  private static boolean locksTheRoutine(String sql) {
    return sql.startsWith("update routines")
        || (sql.contains("from routines") && takesARowWriteLock(sql));
  }

  /**
   * Both spellings. Hibernate 6 rendered {@code PESSIMISTIC_WRITE} on PostgreSQL as {@code FOR
   * UPDATE}; Hibernate 7 — the version Boot 4 brings — renders it {@code FOR NO KEY UPDATE}, the
   * strength a plain {@code UPDATE} of a non-key column takes anyway, and one that still conflicts
   * with itself. {@code SessionLockOrderIT.takesARowWriteLock} carries the longer note.
   */
  private static boolean takesARowWriteLock(String sql) {
    return sql.contains("for update") || sql.contains("for no key update");
  }

  private static int firstMatch(List<String> issued, java.util.function.Predicate<String> match) {
    for (int i = 0; i < issued.size(); i++) {
      if (match.test(issued.get(i))) {
        return i;
      }
    }
    return -1;
  }

  private int version(UUID routineId) {
    return jdbc.queryForObject(
        "SELECT version FROM routines WHERE id = ?", Integer.class, routineId);
  }

  // Copied from RoutineReplaceIT, itself copied from CustomExerciseIT:604, with only the probe's
  // display name changed — AbstractIntegrationTest supplies neither jdbc nor this helper.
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
        "Routine Lock Order Probe");
    return id;
  }

  private static RoutineExerciseFields entry(UUID id, String customName, Short orderIndex) {
    return new RoutineExerciseFields(
        id,
        null,
        customName,
        orderIndex,
        null,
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
}
