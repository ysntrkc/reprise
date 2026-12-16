package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Predicate;

import org.hibernate.cfg.AvailableSettings;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.session.dto.request.CreateSessionRequest;
import com.reprise.session.dto.request.ExerciseSetFields;
import com.reprise.session.dto.request.ReplaceSessionRequest;
import com.reprise.session.dto.request.SessionExerciseFields;

/**
 * <b>The lock ordering that keeps {@code replace} and {@code delete} from deadlocking each other,
 * asserted against the SQL actually sent</b> — the session analogue of {@code RoutineLockOrderIT},
 * one level deeper: this aggregate has {@code session_exercises} <em>and</em> {@code exercise_sets}
 * beneath {@code workout_sessions}, so the invariant is checked against both child tables, not one.
 *
 * <p>Both methods touch the parent and at least one child table in one transaction. If one took
 * {@code workout_sessions} before a child and the other took them the other way round, two
 * concurrent requests on one session would be an ABBA deadlock: PostgreSQL breaks it with {@code
 * 40P01}, which no handler in {@code GlobalExceptionHandler} claims, so a legitimate request gets a
 * 500.
 *
 * <p><b>Neither half of that invariant can be expressed as a call order</b>, which is why this
 * class exists beside the unit tests, for the identical reason {@code RoutineLockOrderIT}'s own
 * javadoc gives:
 *
 * <ul>
 *   <li>{@code delete} calls {@code entityManager.lock} before it touches a child, and {@code
 *       WorkoutSessionServiceWriteTest} pins call order with an {@code InOrder} chain for {@code
 *       replace} — but a call order is not a statement order, and only this class can say the
 *       {@code SELECT … FOR UPDATE} really precedes the child writes.
 *   <li><b>{@code replace}'s lock precedes {@code reconcile} in call order</b> — unlike {@code
 *       RoutineService.replace}, where it comes after — but call order is not statement order: with
 *       {@code PESSIMISTIC_FORCE_INCREMENT} the version bump defers to the flush and lands after
 *       both child tables (measured).
 * </ul>
 *
 * <p><b>{@code hibernate.order_updates} never gets a chance to sort this aggregate's children
 * against its parent, and the same is true of {@code RoutineService.delete}.</b> Both call {@code
 * saveAndFlush} on the parent before the reconciler is invoked at all, so at that flush only the
 * parent is dirty and its {@code UPDATE} is issued in program order — measured, by deleting the
 * lock and finding the coarse ordering assertion below still green. The entity-name explanation
 * this paragraph once gave — {@code "Routine"} sorting before {@code "RoutineExercise"} because it
 * is a prefix — was never exercised by either method and does not hold. What the coarse assertion
 * cannot catch, only {@code should_lockTheSessionBeforeItWritesAChild_when_deleting}'s specific
 * {@code SELECT … FOR UPDATE} assertion below does: with the lock removed, that one assertion reds
 * while the coarse one stays green.
 *
 * <p>Single-threaded and deterministic: it reads the statement stream rather than staging a race,
 * so there is nothing to flake.
 */
@Import(SessionLockOrderIT.InspectedStatements.class)
class SessionLockOrderIT extends AbstractIntegrationTest {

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

  @Autowired private WorkoutSessionService workoutSessionService;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private IssuedStatements statements;

  @Test
  void should_lockTheSessionBeforeItWritesAChild_when_deleting() {
    // given: a session with two exercises, each carrying one set, all of it already written and
    // out of the way
    UUID owner = insertUser(uniqueEmail("session-lock-delete"));
    UUID sessionId = UuidV7.generate();
    workoutSessionService.create(
        owner,
        new CreateSessionRequest(
            sessionId,
            LocalDate.parse("2026-08-15"),
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            List.of(
                entry(UuidV7.generate(), "Sled Push", (short) 0, oneSet()),
                entry(UuidV7.generate(), "Farmer Carry", (short) 1, oneSet()))),
        null);
    int held = version(sessionId);
    statements.reset();

    // when
    workoutSessionService.delete(owner, sessionId, held);

    // then
    List<String> issued = statements.issued();
    assertSessionLockedFirst(issued);

    // and it is the explicit lock, not the session's own UPDATE arriving first by luck, that this
    // assertion pins — see the class javadoc: saveAndFlush already keeps the coarse order green
    // without it, in both this aggregate and the routine one.
    String lock = issued.get(firstMatch(issued, SessionLockOrderIT::locksTheSession));
    assertThat(lock).startsWith("select");
    assertThat(takesARowWriteLock(lock))
        .withFailMessage("the first locking statement takes no row lock: %s", lock)
        .isTrue();
  }

  @Test
  void should_lockTheSessionBeforeItWritesAChild_when_replacingOnlyTheExerciseList() {
    // given: a replacement that re-sends every session field unchanged and rewrites only the
    // exercise list — the strictest case for ordering, since no dirty session field leaves an
    // UPDATE of its own to take the lock; the forced increment is the only statement that can, and
    // only if it runs eagerly.
    UUID owner = insertUser(uniqueEmail("session-lock-replace"));
    UUID placeId = insertPlace(owner, "Gym");
    UUID sessionId = UuidV7.generate();
    UUID dropped = UuidV7.generate();
    workoutSessionService.create(
        owner,
        new CreateSessionRequest(
            sessionId,
            LocalDate.parse("2026-08-15"),
            placeId,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            List.of(entry(dropped, "Chin Up", (short) 0, oneSet()))),
        null);
    int held = version(sessionId);
    statements.reset();

    // when: same place — only the children differ
    workoutSessionService.replace(
        owner,
        sessionId,
        held,
        new ReplaceSessionRequest(
            LocalDate.parse("2026-08-15"),
            placeId,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            List.of(entry(UuidV7.generate(), "Face Pull", (short) 0, oneSet())),
            null),
        null);

    // then
    assertSessionLockedFirst(statements.issued());
  }

  /**
   * The invariant itself: the first statement that takes a lock on the {@code workout_sessions} row
   * comes before the first statement that writes <em>either</em> child table — {@code
   * session_exercises} and {@code exercise_sets} both, unlike {@code RoutineLockOrderIT}'s single
   * child.
   *
   * <p>Reading the children is not what deadlocks — a plain {@code SELECT} takes no row lock — so
   * the two child sides of this comparison are deliberately the first {@code UPDATE}, not the first
   * mention of the table. The session side is not UPDATE-only: {@link #locksTheSession} also
   * accepts a {@code SELECT … FOR UPDATE}, which is what the delete test below requires it to be.
   */
  private static void assertSessionLockedFirst(List<String> issued) {
    int sessionLock = firstMatch(issued, SessionLockOrderIT::locksTheSession);
    int exerciseWrite = firstMatch(issued, sql -> sql.startsWith("update session_exercises"));
    int setWrite = firstMatch(issued, sql -> sql.startsWith("update exercise_sets"));

    assertThat(sessionLock)
        .withFailMessage(
            "no statement locked the workout_sessions row; issued:%n%s", String.join("%n", issued))
        .isNotNegative();
    assertThat(exerciseWrite)
        .withFailMessage(
            "no statement wrote session_exercises, so this proves nothing; issued:%n%s",
            String.join("%n", issued))
        .isNotNegative();
    assertThat(setWrite)
        .withFailMessage(
            "no statement wrote exercise_sets, so this proves nothing; issued:%n%s",
            String.join("%n", issued))
        .isNotNegative();
    assertThat(sessionLock)
        .withFailMessage(
            "the workout_sessions row was locked at statement %d, after session_exercises was"
                + " written at %d:%n%s",
            sessionLock, exerciseWrite, String.join("%n", issued))
        .isLessThan(exerciseWrite);
    assertThat(sessionLock)
        .withFailMessage(
            "the workout_sessions row was locked at statement %d, after exercise_sets was written"
                + " at %d:%n%s",
            sessionLock, setWrite, String.join("%n", issued))
        .isLessThan(setWrite);
  }

  /**
   * A locking {@code SELECT} — what {@code PESSIMISTIC_WRITE} emits — or any {@code UPDATE
   * workout_sessions}, which is what {@code PESSIMISTIC_FORCE_INCREMENT} emits and what a dirty
   * session field writes. Both take the row's write lock for the rest of the transaction.
   *
   * <p>{@code RoutineLockOrderIT.locksTheRoutine} carries a third clause matching {@code select id
   * from routines ... for update} specifically; that pattern already satisfies this method's second
   * clause, so the third clause is redundant there too and is not repeated here.
   */
  private static boolean locksTheSession(String sql) {
    return sql.startsWith("update workout_sessions")
        || (sql.contains("from workout_sessions") && takesARowWriteLock(sql));
  }

  /**
   * Both spellings, and the second one is not a weakening of this test. Hibernate 6 rendered {@code
   * PESSIMISTIC_WRITE} on PostgreSQL as {@code FOR UPDATE}; Hibernate 7 — the version Boot 4 brings
   * — renders it {@code FOR NO KEY UPDATE}, which is the strength a plain {@code UPDATE} of a
   * non-key column takes anyway. What this class is about is unaffected: PostgreSQL's row-lock
   * conflict matrix has {@code FOR NO KEY UPDATE} conflicting with itself, with {@code FOR UPDATE}
   * and with {@code FOR SHARE}, so two concurrent writers on one session still exclude each other
   * and the ABBA ordering the class javadoc describes is still the thing being pinned. Matching
   * only the old spelling would not have failed loudly — {@code locksTheSession}'s first clause
   * would quietly have matched the session's own {@code UPDATE} instead, which is precisely the
   * "arriving first by luck" case the delete test exists to rule out.
   */
  private static boolean takesARowWriteLock(String sql) {
    return sql.contains("for update") || sql.contains("for no key update");
  }

  private static int firstMatch(List<String> issued, Predicate<String> match) {
    for (int i = 0; i < issued.size(); i++) {
      if (match.test(issued.get(i))) {
        return i;
      }
    }
    return -1;
  }

  private int version(UUID sessionId) {
    return jdbc.queryForObject(
        "SELECT version FROM workout_sessions WHERE id = ?", Integer.class, sessionId);
  }

  // Copied from SessionReplaceIT, itself copied from CustomExerciseIT:604 — AbstractIntegrationTest
  // supplies neither jdbc nor this helper. Promoting both to AbstractIntegrationTest was attempted
  // and reverted — see SessionDeleteIT's own copy of this comment for why.
  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Session Lock Order Probe");
    return id;
  }

  private UUID insertPlace(UUID ownerId, String name) {
    UUID id = UuidV7.generate();
    jdbc.update("INSERT INTO places (id, owner_id, name) VALUES (?, ?, ?)", id, ownerId, name);
    return id;
  }

  private static SessionExerciseFields entry(
      UUID id, String customName, Short orderIndex, List<ExerciseSetFields> sets) {
    return new SessionExerciseFields(
        id,
        null,
        customName,
        orderIndex,
        SessionExerciseKind.STRENGTH,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        sets);
  }

  /**
   * One set is enough to prove exercise_sets is written too — the second child table this aggregate
   * has that a routine does not.
   */
  private static List<ExerciseSetFields> oneSet() {
    return List.of(
        new ExerciseSetFields(
            UuidV7.generate(),
            (short) 0,
            SetType.WORKING,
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
            null,
            null));
  }
}
