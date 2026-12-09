package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.session.dto.request.ExerciseSetFields;
import com.reprise.session.dto.request.SessionExerciseFields;

/**
 * {@code SessionExerciseReconciler} and {@link ExerciseSetReconciler} against a real flush, not a
 * mock. {@link SessionExerciseReconcilerTest} mocks both repositories and the leaf, so nothing in
 * that suite ever issues SQL — it cannot tell a correct write order from a broken one, and it
 * cannot prove a two-level cascade actually lands on both tables. This class is the layer that can.
 *
 * <p>{@code @Transactional}, matching {@code SessionMappingIT}/{@code SessionRepositoryIT}: this
 * class inserts real rows into {@code users}, and one Postgres container serves every IT class in a
 * run. The rollback keeps the shared container clean of this class's fixtures once each test method
 * ends — see {@code SessionMappingIT}'s javadoc for the reproduced absolute-count failure this
 * avoids.
 *
 * <p>Reads are through {@link JdbcTemplate} rather than the repositories, after {@link
 * EntityManager#clear()} — the same discipline {@code SessionMappingIT} uses — so an assertion
 * reads the row a real flush wrote, not the in-memory instance this test already holds a reference
 * to.
 */
@Transactional
class SessionExerciseReconcilerIT extends AbstractIntegrationTest {

  @Autowired private SessionExerciseReconciler reconciler;
  @Autowired private WorkoutSessionRepository workoutSessionRepository;
  @Autowired private SessionExerciseRepository sessionExerciseRepository;
  @Autowired private ExerciseSetRepository exerciseSetRepository;
  @Autowired private EntityManager entityManager;
  @Autowired private JdbcTemplate jdbc;

  private static final Instant NOW = Instant.parse("2026-08-15T10:15:00Z");
  private static final Instant EARLIER = Instant.parse("2026-08-01T00:00:00Z");
  private static final Instant DELETED_AT = Instant.parse("2026-08-20T08:00:00Z");

  // Copied from SessionMappingIT/SessionRepositoryIT — AbstractIntegrationTest supplies
  // neither jdbc nor this helper.
  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Session Exercise Reconciler Probe");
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

  private UUID insertSession(UUID userId) {
    WorkoutSession session = new WorkoutSession();
    session.setId(UuidV7.generate());
    session.setUserId(userId);
    session.setPerformedOn(LocalDate.parse("2026-08-15"));
    session.setStatus(SessionStatus.DRAFT);
    return workoutSessionRepository.saveAndFlush(session).getId();
  }

  private SessionExercise insertSessionExercise(UUID sessionId, UUID exerciseId) {
    SessionExercise exercise = new SessionExercise();
    exercise.setId(UuidV7.generate());
    exercise.setSessionId(sessionId);
    exercise.setExerciseId(exerciseId);
    exercise.setOrderIndex((short) 0);
    exercise.setKind(SessionExerciseKind.STRENGTH);
    return sessionExerciseRepository.saveAndFlush(exercise);
  }

  private void tombstoneExercise(SessionExercise exercise, Instant at) {
    exercise.setDeletedAt(at);
    sessionExerciseRepository.saveAndFlush(exercise);
  }

  private ExerciseSet insertSet(UUID sessionExerciseId) {
    ExerciseSet set = new ExerciseSet();
    set.setId(UuidV7.generate());
    set.setSessionExerciseId(sessionExerciseId);
    set.setSetIndex((short) 0);
    set.setSetType(SetType.WORKING);
    set.setCompleted(true);
    return exerciseSetRepository.saveAndFlush(set);
  }

  private void tombstoneSet(ExerciseSet set, Instant at) {
    set.setDeletedAt(at);
    exerciseSetRepository.saveAndFlush(set);
  }

  private static SessionExerciseFields entry(
      UUID id, UUID exerciseId, List<ExerciseSetFields> sets) {
    return new SessionExerciseFields(
        id,
        exerciseId,
        null,
        (short) 0,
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

  private static ExerciseSetFields setEntry(UUID id) {
    return new ExerciseSetFields(
        id,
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
        null);
  }

  /** One entry, with its place in the list and its pairing stated. */
  private static SessionExerciseFields paired(UUID id, short orderIndex, UUID group) {
    return new SessionExerciseFields(
        id,
        null,
        "Paired " + orderIndex,
        orderIndex,
        SessionExerciseKind.STRENGTH,
        group,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        List.of());
  }

  /**
   * Unpairing by removing one half must not leave the other holding a key nothing shares. The
   * survivor is not merely "harmlessly stale": a later reorder could put an unrelated exercise
   * beside it and recreate a pairing the user never asked for.
   */
  @Test
  void should_clearTheSupersetKey_when_itsOnlyPartnerIsRemoved() {
    // given: two adjacent exercises paired by one group
    UUID userId = insertUser("superset-dangling@example.com");
    UUID sessionId = insertSession(userId);
    UUID group = UuidV7.generate();
    UUID first = UuidV7.generate();
    reconciler.reconcile(
        sessionId,
        List.of(paired(first, (short) 0, group), paired(UuidV7.generate(), (short) 1, group)),
        null,
        Map.of());
    entityManager.flush();
    entityManager.clear();

    // when: a replace sends only the first of the pair, still naming the group
    reconciler.reconcile(sessionId, List.of(paired(first, (short) 0, group)), NOW, Map.of());
    entityManager.flush();
    entityManager.clear();

    // then: the survivor's key is cleared — it is nobody's partner now
    UUID stored =
        jdbc.queryForObject(
            "SELECT superset_group FROM session_exercises WHERE id = ?", UUID.class, first);
    assertThat(stored).isNull();
  }

  /**
   * The other way a pairing comes apart: both halves stay, but a reorder moves something between
   * them. Adjacency is the whole meaning of the key, so neither is a superset any more.
   */
  @Test
  void should_clearBothKeys_when_aReorderSeparatesThePair() {
    // given: a pair at 0 and 1, and a third exercise after them
    UUID userId = insertUser("superset-separated@example.com");
    UUID sessionId = insertSession(userId);
    UUID group = UuidV7.generate();
    UUID first = UuidV7.generate();
    UUID second = UuidV7.generate();
    UUID interloper = UuidV7.generate();
    reconciler.reconcile(
        sessionId,
        List.of(
            paired(first, (short) 0, group),
            paired(second, (short) 1, group),
            paired(interloper, (short) 2, null)),
        null,
        Map.of());
    entityManager.flush();
    entityManager.clear();

    // when: the third exercise is moved between the two halves
    reconciler.reconcile(
        sessionId,
        List.of(
            paired(first, (short) 0, group),
            paired(interloper, (short) 1, null),
            paired(second, (short) 2, group)),
        NOW,
        Map.of());
    entityManager.flush();
    entityManager.clear();

    // then: neither half keeps a key, so no later reorder can recreate the pairing
    assertThat(supersetGroup(first)).isNull();
    assertThat(supersetGroup(second)).isNull();
  }

  private UUID supersetGroup(UUID exerciseId) {
    return jdbc.queryForObject(
        "SELECT superset_group FROM session_exercises WHERE id = ?", UUID.class, exerciseId);
  }

  private Instant exerciseDeletedAt(UUID id) {
    return jdbc.queryForObject(
        "SELECT deleted_at FROM session_exercises WHERE id = ?", Instant.class, id);
  }

  private Instant setDeletedAt(UUID id) {
    return jdbc.queryForObject(
        "SELECT deleted_at FROM exercise_sets WHERE id = ?", Instant.class, id);
  }

  private int countRows(String table, UUID id) {
    Integer count =
        jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE id = ?", Integer.class, id);
    return count == null ? 0 : count;
  }

  // ------------------------------------------------- the critical case: insert unmatched

  /**
   * The case the review reproduced against a real flush: a brand-new session exercise carrying a
   * brand-new set, in one {@code reconcile} call. {@code SessionExercise} and {@code ExerciseSet}
   * are joined by a plain {@code UUID} column, not a JPA association (deliberately — see {@code
   * SessionExercise}'s own javadoc), so Hibernate has no association from which to infer that the
   * set depends on the exercise.
   *
   * <p>Measured directly with a temporary probe — persist one exercise, persist a set naming a
   * second, not-yet-persisted exercise, persist that second exercise, flush — the flush succeeds:
   * {@code hibernate.order_inserts: true} does not preserve {@code persist()} call order here. It
   * groups {@code INSERT}s by entity type and orders the groups by each type's first {@code
   * persist()} call in the flush, regardless of where any individual row's own {@code persist()}
   * fell. {@code reconcile} still has to call {@code sessionExerciseRepository.saveAll} — the
   * flow's first {@code SessionExercise} persist — before driving {@link
   * ExerciseSetReconciler#reconcile}: that call decides which type's group goes first, and {@code
   * SessionExercise} has to be it — mirroring {@code RoutineService.create}'s own rule, "parent
   * before children so the foreign key is satisfiable".
   */
  @Test
  void should_persistTheNewExerciseBeforeItsNewSet_when_reconcilingAnUnmatchedEntry() {
    // given
    UUID owner = insertUser("insert-order@example.com");
    UUID catalogueExerciseId = insertExercise("Bench Press");
    UUID sessionId = insertSession(owner);
    UUID newExerciseId = UuidV7.generate();
    UUID newSetId = UuidV7.generate();
    SessionExerciseFields payload =
        entry(newExerciseId, catalogueExerciseId, List.of(setEntry(newSetId)));

    // when
    reconciler.reconcile(sessionId, List.of(payload), NOW, Map.of());
    entityManager.flush();
    entityManager.clear();

    // then: both rows exist, correctly linked — this flush is exactly where
    // fk_sets_session_exercise rejected the write before the fix
    assertThat(countRows("session_exercises", newExerciseId)).isEqualTo(1);
    assertThat(countRows("exercise_sets", newSetId)).isEqualTo(1);
    assertThat(
            jdbc.queryForObject(
                "SELECT session_exercise_id FROM exercise_sets WHERE id = ?", UUID.class, newSetId))
        .isEqualTo(newExerciseId);
  }

  // ------------------------------------------------- a set moved between two live exercises

  /**
   * A set's id appears exactly <b>once</b> in the payload, under a different exercise than it is
   * currently stored under — a set dragged from one exercise to another, not a repeat. {@code
   * requireDistinctIds} does not and should not refuse this: nothing repeats. Proves the move
   * actually lands: the row survives under its new parent, is not tombstoned, and is not
   * duplicated.
   */
  @Test
  void should_moveTheSetBetweenExercises_when_theSetIdAppearsOnlyOnceUnderTheNewParent() {
    // given: two live exercises, and a set currently stored under the first
    UUID owner = insertUser("moved-set@example.com");
    UUID catalogueExerciseId = insertExercise("Barbell Row");
    UUID sessionId = insertSession(owner);
    SessionExercise exerciseA = insertSessionExercise(sessionId, catalogueExerciseId);
    SessionExercise exerciseB = insertSessionExercise(sessionId, catalogueExerciseId);
    ExerciseSet movedSet = insertSet(exerciseA.getId());

    // when: a replacement whose payload lists the set once, now under B; A carries none
    reconciler.reconcile(
        sessionId,
        List.of(
            entry(exerciseA.getId(), catalogueExerciseId, List.of()),
            entry(exerciseB.getId(), catalogueExerciseId, List.of(setEntry(movedSet.getId())))),
        NOW,
        Map.of());
    entityManager.flush();
    entityManager.clear();

    // then: the same row, re-pointed — not tombstoned, not duplicated
    assertThat(
            jdbc.queryForObject(
                "SELECT session_exercise_id FROM exercise_sets WHERE id = ?",
                UUID.class,
                movedSet.getId()))
        .isEqualTo(exerciseB.getId());
    assertThat(setDeletedAt(movedSet.getId())).isNull();
    assertThat(countRows("exercise_sets", movedSet.getId())).isEqualTo(1);
  }

  /**
   * The same move, payload order reversed — the new parent listed before the old one. The test
   * above alone cannot tell {@link SessionExerciseReconciler#reconcile}'s slice removal from a
   * no-op: with the old parent listed first, that exercise's abandon-tombstone runs before the new
   * parent's claim, and {@code apply}'s unconditional {@code deletedAt = null} papers over a
   * missing removal regardless of which slice the row is still filed under. Reversed, the new
   * parent's claim runs first and the old parent's abandon-check runs second — if the row were
   * still filed in the old parent's slice too, that second pass would tombstone the row the new
   * parent just claimed, and nothing runs afterward to revive it.
   *
   * <p>Verified directly, not assumed: deleting {@code moveIfElsewhere}'s slice-removal line
   * ({@code storedSets.get(set.getSessionExerciseId()).remove(set)}) reds this test — {@code
   * expected: null but was: 2026-08-15T10:15:00Z} on the {@code setDeletedAt(...)).isNull()}
   * assertion below — while leaving the test above this one green, then restored.
   */
  @Test
  void should_moveTheSetBetweenExercises_when_theNewParentIsListedBeforeTheOldOne() {
    // given: two live exercises, and a set currently stored under the first
    UUID owner = insertUser("moved-set-reversed@example.com");
    UUID catalogueExerciseId = insertExercise("Barbell Row");
    UUID sessionId = insertSession(owner);
    SessionExercise exerciseA = insertSessionExercise(sessionId, catalogueExerciseId);
    SessionExercise exerciseB = insertSessionExercise(sessionId, catalogueExerciseId);
    ExerciseSet movedSet = insertSet(exerciseA.getId());

    // when: the payload lists B (the new parent) first, A (the old parent, now empty) second
    reconciler.reconcile(
        sessionId,
        List.of(
            entry(exerciseB.getId(), catalogueExerciseId, List.of(setEntry(movedSet.getId()))),
            entry(exerciseA.getId(), catalogueExerciseId, List.of())),
        NOW,
        Map.of());
    entityManager.flush();
    entityManager.clear();

    // then: still re-pointed, still live — the old parent's later pass must not tombstone what
    // the new parent already claimed
    assertThat(
            jdbc.queryForObject(
                "SELECT session_exercise_id FROM exercise_sets WHERE id = ?",
                UUID.class,
                movedSet.getId()))
        .isEqualTo(exerciseB.getId());
    assertThat(setDeletedAt(movedSet.getId())).isNull();
    assertThat(countRows("exercise_sets", movedSet.getId())).isEqualTo(1);
  }

  // ------------------------------------------------- revival across both levels

  /**
   * A tombstoned exercise and its own tombstoned set, both named again by the payload. Proves what
   * no mock can: that the real, freshly-loaded persistence context finds the existing rows (not a
   * cached in-memory reference) and revives them in place rather than producing a second row under
   * either id.
   */
  @Test
  void should_reviveBothTheExerciseAndItsSet_when_thePayloadNamesBothTombstonedIds() {
    // given
    UUID owner = insertUser("revive-both@example.com");
    UUID catalogueExerciseId = insertExercise("Deadlift");
    UUID sessionId = insertSession(owner);
    SessionExercise exercise = insertSessionExercise(sessionId, catalogueExerciseId);
    ExerciseSet set = insertSet(exercise.getId());
    tombstoneSet(set, EARLIER);
    tombstoneExercise(exercise, EARLIER);
    SessionExerciseFields payload =
        entry(exercise.getId(), catalogueExerciseId, List.of(setEntry(set.getId())));

    // when
    reconciler.reconcile(sessionId, List.of(payload), NOW, Map.of());
    entityManager.flush();
    entityManager.clear();

    // then: revived, not duplicated
    assertThat(exerciseDeletedAt(exercise.getId())).isNull();
    assertThat(setDeletedAt(set.getId())).isNull();
    assertThat(countRows("session_exercises", exercise.getId())).isEqualTo(1);
    assertThat(countRows("exercise_sets", set.getId())).isEqualTo(1);
  }

  // ------------------------------------------------- drop cascade within reconcile

  /**
   * A live exercise with a live set, dropped by a replacement that omits it. Proves the two-level
   * cascade a mock can only prove was *called*: that a real save actually writes {@code deleted_at}
   * to both tables, at the one instant this call was given.
   */
  @Test
  void should_tombstoneTheDroppedExercisesSetToo_when_reconcileDropsItFromThePayload() {
    // given
    UUID owner = insertUser("drop-cascade@example.com");
    UUID catalogueExerciseId = insertExercise("Overhead Press");
    UUID sessionId = insertSession(owner);
    SessionExercise exercise = insertSessionExercise(sessionId, catalogueExerciseId);
    ExerciseSet set = insertSet(exercise.getId());

    // when — a replacement naming no exercises at all
    reconciler.reconcile(sessionId, List.of(), NOW, Map.of());
    entityManager.flush();
    entityManager.clear();

    // then
    assertThat(exerciseDeletedAt(exercise.getId())).isEqualTo(NOW);
    assertThat(setDeletedAt(set.getId())).isEqualTo(NOW);
  }

  // ------------------------------------------------- the whole session goes

  /** The session-wide delete path, proved the same way: both levels, one real flush. */
  @Test
  void should_tombstoneEveryExerciseAndSet_when_theWholeSessionIsDeleted() {
    // given
    UUID owner = insertUser("whole-session-delete@example.com");
    UUID catalogueExerciseId = insertExercise("Lat Pulldown");
    UUID sessionId = insertSession(owner);
    SessionExercise exercise = insertSessionExercise(sessionId, catalogueExerciseId);
    ExerciseSet set = insertSet(exercise.getId());

    // when
    reconciler.tombstoneAll(sessionId, DELETED_AT);
    entityManager.flush();
    entityManager.clear();

    // then
    assertThat(exerciseDeletedAt(exercise.getId())).isEqualTo(DELETED_AT);
    assertThat(setDeletedAt(set.getId())).isEqualTo(DELETED_AT);
  }
}
