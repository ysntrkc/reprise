package com.reprise.routine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.tuple;

import java.sql.Timestamp;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.InvalidRequestException;
import com.reprise.exception.VersionConflictException;
import com.reprise.routine.dto.request.CreateRoutineRequest;
import com.reprise.routine.dto.request.ReplaceRoutineRequest;
import com.reprise.routine.dto.request.RoutineExerciseFields;
import com.reprise.routine.dto.response.RoutineDetailResponse;

/**
 * The replacement path against real PostgreSQL.
 *
 * <p>Every assertion reads {@code routine_exercises} <b>by column through {@link JdbcTemplate}</b>.
 * That is the whole point of this class: a dropped child that {@code findById} still returns proves
 * nothing about whether the row is tombstoned or merely cached, and a revival that returns one
 * entity proves nothing about how many rows carry that id. {@link EntityManager#clear()} precedes
 * the reads for the same reason it does in {@code RoutineMappingIT} — though note that jdbc never
 * consults the persistence context, so what the clear really buys here is that a later read through
 * an entity, if anyone adds one, cannot be served from memory.
 */
class RoutineReplaceIT extends AbstractIntegrationTest {

  @Autowired private RoutineService routineService;
  @Autowired private EntityManager entityManager;
  @Autowired private JdbcTemplate jdbc;

  @BeforeEach
  void truncateUsersBefore() {
    jdbc.execute("TRUNCATE users CASCADE");
  }

  @AfterEach
  void truncateUsersAfter() {
    jdbc.execute("TRUNCATE users CASCADE");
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
        "Routine Replace Probe");
    return id;
  }

  /**
   * {@code source} follows the owner: {@code chk_exercises_source} admits only these two values.
   */
  private UUID insertExercise(UUID ownerId, String name) {
    UUID id = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO exercises (id, owner_id, name, name_normalized, primary_muscles,
                               secondary_muscles, image_paths, source, created_at, updated_at)
        VALUES (?, ?, ?, ?, '{}', '{}', '{}', ?, now(), now())
        """,
        id,
        ownerId,
        name,
        name.toLowerCase(Locale.ROOT),
        ownerId == null ? "FREE_EXERCISE_DB" : "USER");
    return id;
  }

  @Test
  void should_tombstoneTheDroppedChildRatherThanRemovingIt() {
    // given: a routine with two exercises
    UUID owner = insertUser("routine-replace-drop@example.com");
    UUID routineId = UuidV7.generate();
    UUID kept = UuidV7.generate();
    UUID dropped = UuidV7.generate();
    routineService.create(
        owner,
        new CreateRoutineRequest(
            routineId,
            "Push Day",
            null,
            insertPlace(owner, "Gym"),
            null,
            List.of(
                entry(kept, null, "Sled Push", (short) 0),
                entry(dropped, null, "Farmer Carry", (short) 1))),
        null);

    // when: a replacement naming only one of them
    routineService.replace(
        owner,
        routineId,
        version(routineId),
        new ReplaceRoutineRequest(
            "Push Day",
            null,
            insertPlace(owner, "Gym"),
            null,
            null,
            List.of(entry(kept, null, "Sled Push", (short) 0)),
            null),
        null);
    entityManager.clear();

    // then: two rows still, one of them tombstoned. A hard delete would be resurrected by the next
    // sync from a device that still holds the row, which is what BR-08 exists to prevent.
    List<Map<String, Object>> rows =
        jdbc.queryForList(
            "SELECT id, order_index, deleted_at FROM routine_exercises WHERE routine_id = ?"
                + " ORDER BY order_index",
            routineId);
    assertThat(rows)
        .extracting(row -> row.get("id"), row -> row.get("deleted_at") != null)
        .containsExactlyInAnyOrder(tuple(kept, false), tuple(dropped, true));

    // and the survivor keeps its dense position, which the tombstone does not occupy
    assertThat(
            jdbc.queryForObject(
                "SELECT order_index FROM routine_exercises WHERE id = ?", Short.class, kept))
        .isEqualTo((short) 0);
  }

  /**
   * {@code RoutineExerciseReconciler.tombstoneAll}'s own javadoc argues at length that a whole-
   * routine delete must read the clock once and share the instant across every child, because two
   * reads of a real clock differ by microseconds and the sync feed would then replay a deletion
   * whose children left before their parent. {@code reconcile} drops children by the same mechanism
   * and needs the identical guarantee — a real {@code Clock.systemUTC()}, exactly as {@code
   * RoutineDeleteIT} uses, because {@code Clock.fixed} in the unit tests always answers the same
   * instant and could not tell one read from three.
   */
  @Test
  void should_tombstoneEveryDroppedChildAtOneInstant_when_replacingDropsSeveral() {
    // given: three exercises, all dropped by one replacement — reconcile tombstones each of them in
    // the same loop
    UUID owner = insertUser("routine-replace-shared-instant@example.com");
    UUID routineId = UuidV7.generate();
    UUID first = UuidV7.generate();
    UUID second = UuidV7.generate();
    UUID third = UuidV7.generate();
    routineService.create(
        owner,
        new CreateRoutineRequest(
            routineId,
            "Push Day",
            null,
            insertPlace(owner, "Gym"),
            null,
            List.of(
                entry(first, null, "Sled Push", (short) 0),
                entry(second, null, "Farmer Carry", (short) 1),
                entry(third, null, "Battle Ropes", (short) 2))),
        null);

    // when: a replacement naming none of them
    routineService.replace(
        owner,
        routineId,
        version(routineId),
        new ReplaceRoutineRequest(
            "Push Day", null, insertPlace(owner, "Gym"), null, null, List.of(), null),
        null);
    entityManager.clear();

    // then: every dropped child carries the very same instant, not three separate clock reads
    List<Timestamp> deletedAt =
        jdbc.queryForList(
            "SELECT deleted_at FROM routine_exercises WHERE routine_id = ?",
            Timestamp.class,
            routineId);
    assertThat(deletedAt).hasSize(3).doesNotContainNull();
    assertThat(deletedAt.stream().map(Timestamp::toInstant).distinct())
        .as("one replace tombstoning several children shares one instant across all of them")
        .hasSize(1);
  }

  @Test
  void should_reviveTheTombstonedRow_when_itsIdComesBackInThePayload() {
    // given: a routine whose second exercise has already been dropped once
    UUID owner = insertUser("routine-replace-revive@example.com");
    UUID catalogue = insertExercise(null, "Barbell Row");
    UUID routineId = UuidV7.generate();
    UUID kept = UuidV7.generate();
    UUID revived = UuidV7.generate();
    routineService.create(
        owner,
        new CreateRoutineRequest(
            routineId,
            "Pull Day",
            null,
            null,
            null,
            List.of(
                entry(kept, null, "Chin Up", (short) 0),
                entry(revived, null, "Face Pull", (short) 1))),
        null);
    routineService.replace(
        owner,
        routineId,
        version(routineId),
        new ReplaceRoutineRequest(
            "Pull Day",
            null,
            null,
            null,
            null,
            List.of(entry(kept, null, "Chin Up", (short) 0)),
            null),
        null);

    // when: the client sends that id again, now naming a catalogue exercise
    routineService.replace(
        owner,
        routineId,
        version(routineId),
        new ReplaceRoutineRequest(
            "Pull Day",
            null,
            null,
            null,
            null,
            List.of(
                entry(kept, null, "Chin Up", (short) 0),
                entry(revived, catalogue, null, (short) 1)),
            null),
        null);
    entityManager.clear();

    // then: one row under that id, not two. Two rows carrying one client id would leave the sync
    // feed unable to say which of them the client means — and an insert would meet the primary key
    // long before the feed had the chance.
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM routine_exercises WHERE id = ?", Integer.class, revived))
        .isEqualTo(1);

    Map<String, Object> row =
        jdbc.queryForMap("SELECT * FROM routine_exercises WHERE id = ?", revived);
    assertThat(row.get("deleted_at")).isNull();
    assertThat(row.get("exercise_id")).isEqualTo(catalogue);
    assertThat(row.get("custom_name")).isNull();
    assertThat(((Number) row.get("order_index")).shortValue()).isEqualTo((short) 1);
  }

  @Test
  void should_refuseTheReplacement_when_anEntryNamesASecondUsersCustomExercise() {
    // given: the routine is legitimately the caller's, so no ownership check on it catches this.
    // fk_routine_exercises_exercise accepts any row in `exercises`, so without the visibility call
    // the stranger's exercise id lands in the caller's routine — a foreign key into another user's
    // private data that no ON DELETE action can clean up, and an oracle saying the id is real.
    // Not the exercise's name: no routine response carries one. See
    // RoutineExerciseResolver.requireVisible.
    UUID owner = insertUser("routine-replace-visible@example.com");
    UUID stranger = insertUser("routine-replace-stranger@example.com");
    UUID theirs = insertExercise(stranger, "Their Secret Lift");
    UUID routineId = UuidV7.generate();
    UUID original = UuidV7.generate();
    routineService.create(
        owner,
        new CreateRoutineRequest(
            routineId,
            "Leg Day",
            null,
            null,
            null,
            List.of(entry(original, null, "Sled Push", (short) 0))),
        null);

    // when
    Throwable thrown =
        catchThrowableOfType(
            InvalidRequestException.class,
            () ->
                routineService.replace(
                    owner,
                    routineId,
                    version(routineId),
                    new ReplaceRoutineRequest(
                        "Leg Day",
                        null,
                        null,
                        null,
                        null,
                        List.of(entry(UuidV7.generate(), theirs, null, (short) 0)),
                        null),
                    null));
    entityManager.clear();

    // then: the stranger's id never reached the table. This is asserted before the refusal itself
    // because it is the assertion that names the harm — a service that skips the visibility call
    // throws nothing, and a message assertion against a null throwable would report only that.
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM routine_exercises WHERE exercise_id = ?",
                Integer.class,
                theirs))
        .isZero();
    assertThat(thrown).hasMessageContaining("exercises[0].exerciseId");

    // and nothing else moved either — the original child is neither tombstoned nor replaced
    Map<String, Object> row =
        jdbc.queryForMap("SELECT * FROM routine_exercises WHERE routine_id = ?", routineId);
    assertThat(row.get("id")).isEqualTo(original);
    assertThat(row.get("deleted_at")).isNull();
  }

  @Test
  void should_answerAConflictCarryingTheServerVersion_when_theIfMatchIsStale() {
    // given: a routine already written once, so its version has moved past what the client holds
    UUID owner = insertUser("routine-replace-stale@example.com");
    UUID routineId = UuidV7.generate();
    routineService.create(owner, minimal(routineId, "Mobility"), null);
    routineService.replace(
        owner,
        routineId,
        version(routineId),
        new ReplaceRoutineRequest("Mobility II", null, null, null, null, List.of(), null),
        null);
    int current = version(routineId);

    // when / then: the version on the wire is the one the client must re-read, and it is read here
    // from the row rather than from a constant, so a service that reported the wrong number would
    // still be caught
    assertThat(
            catchThrowableOfType(
                VersionConflictException.class,
                () ->
                    routineService.replace(
                        owner,
                        routineId,
                        current - 1,
                        new ReplaceRoutineRequest(
                            "Mobility III", null, null, null, null, List.of(), null),
                        null)))
        .extracting(VersionConflictException::serverVersion)
        .isEqualTo(current);
  }

  /**
   * A child id belonging to a routine the caller cannot see is refused by the primary key, and the
   * refusal surfaces <em>inside</em> {@code replace} rather than at commit: the routine's own
   * {@code saveAndFlush} flushes the whole persistence context, the pending child insert with it.
   *
   * <p>This is the evidence behind not flushing per child to improve the message. The status is
   * already 409 and the round trip is already spent; what a per-child flush would add is the index
   * of the offending entry — and naming it would tell the caller that this id exists on a row they
   * cannot see, which is the disclosure the 404 in {@code require} exists to prevent.
   */
  @Test
  void should_refuseTheChildId_when_itAlreadyBelongsToAnotherUsersRoutine() {
    // given: two users, each with a routine, and the second one's child id
    UUID owner = insertUser("routine-replace-thief@example.com");
    UUID stranger = insertUser("routine-replace-victim@example.com");
    UUID theirRoutine = UuidV7.generate();
    UUID theirChild = UuidV7.generate();
    routineService.create(
        stranger,
        new CreateRoutineRequest(
            theirRoutine,
            "Their Day",
            null,
            null,
            null,
            List.of(entry(theirChild, null, "Their Lift", (short) 0))),
        null);
    UUID routineId = UuidV7.generate();
    routineService.create(owner, minimal(routineId, "My Day"), null);

    // when
    assertThatThrownBy(
            () ->
                routineService.replace(
                    owner,
                    routineId,
                    version(routineId),
                    new ReplaceRoutineRequest(
                        "My Day",
                        null,
                        null,
                        null,
                        null,
                        List.of(entry(theirChild, null, "Mine Now", (short) 0)),
                        null),
                    null))
        .isInstanceOf(DataIntegrityViolationException.class);
    entityManager.clear();

    // then: the row is still theirs, under their routine, with their name. The reconciliation never
    // looked outside the caller's own routine, so this could only ever be an insert.
    Map<String, Object> row =
        jdbc.queryForMap("SELECT * FROM routine_exercises WHERE id = ?", theirChild);
    assertThat(row.get("routine_id")).isEqualTo(theirRoutine);
    assertThat(row.get("custom_name")).isEqualTo("Their Lift");
  }

  /**
   * The routine's own {@code version} has to move even when the replacement changed nothing but the
   * exercise list — otherwise the aggregate's single {@code If-Match} does not guard the list it is
   * supposed to guard. Hibernate has nothing dirty on {@code routines} in that case and would leave
   * the version standing, so two clients holding the same version could both rewrite the list and
   * neither would be told.
   *
   * <p>The response's version is asserted against the row's, because that is the number the client
   * sends back next. A forced increment applied after the response was built would hand the client
   * a value already stale.
   */
  @Test
  void should_spendTheCallersVersion_when_onlyTheExerciseListChanged() {
    // given: a routine the replacement will re-send field for field, unchanged
    UUID owner = insertUser("routine-replace-version@example.com");
    UUID routineId = UuidV7.generate();
    UUID placeId = insertPlace(owner, "Gym");
    routineService.create(
        owner,
        new CreateRoutineRequest(
            routineId, "Same Name", "Same description", placeId, null, List.of()),
        null);
    int held = version(routineId);

    // when: only the exercise list differs
    RoutineDetailResponse response =
        routineService.replace(
            owner,
            routineId,
            held,
            new ReplaceRoutineRequest(
                "Same Name",
                "Same description",
                placeId,
                false,
                null,
                List.of(entry(UuidV7.generate(), null, "Sled Push", (short) 0)),
                null),
            null);

    // then
    assertThat(version(routineId)).isEqualTo(held + 1);
    assertThat(response.version()).isEqualTo(version(routineId));

    // and the version the client came in with is spent — a replay of it is the promised 409
    assertThatThrownBy(
            () ->
                routineService.replace(
                    owner,
                    routineId,
                    held,
                    new ReplaceRoutineRequest(
                        "Same Name", "Same description", placeId, false, null, List.of(), null),
                    null))
        .isInstanceOf(VersionConflictException.class);
  }

  /**
   * The other half of the increment, and the reason it is pinned rather than left to be discovered:
   * a replacement that <em>does</em> change a routine field moves the version by <b>two</b>, not
   * one. The forced increment and the dirty entity's own flush-time increment both apply — {@code
   * DefaultFlushEntityEventListener.isVersionIncrementRequired} has no exclusion for a forced lock.
   * That is not a correctness problem, because the response is mapped after the flush and carries
   * the row's value either way, which is what the second assertion here holds down.
   */
  @Test
  void should_moveTheVersionByTwo_when_aRoutineFieldChangedAsWell() {
    // given
    UUID owner = insertUser("routine-replace-dirty@example.com");
    UUID routineId = UuidV7.generate();
    routineService.create(owner, minimal(routineId, "Before"), null);
    int held = version(routineId);

    // when: the name changes, so Hibernate has a dirty field of its own to write
    RoutineDetailResponse response =
        routineService.replace(
            owner,
            routineId,
            held,
            new ReplaceRoutineRequest("After", null, null, null, null, List.of(), null),
            null);

    // then
    assertThat(version(routineId)).isEqualTo(held + 2);
    assertThat(response.version()).isEqualTo(version(routineId));
  }

  private int version(UUID routineId) {
    return jdbc.queryForObject(
        "SELECT version FROM routines WHERE id = ?", Integer.class, routineId);
  }

  private static CreateRoutineRequest minimal(UUID routineId, String name) {
    return new CreateRoutineRequest(routineId, name, null, null, null, List.of());
  }

  private static RoutineExerciseFields entry(
      UUID id, UUID exerciseId, String customName, Short orderIndex) {
    return new RoutineExerciseFields(
        id,
        exerciseId,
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
