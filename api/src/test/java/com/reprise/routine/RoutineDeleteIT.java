package com.reprise.routine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.tuple;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.exception.VersionConflictException;
import com.reprise.routine.dto.request.CreateRoutineRequest;
import com.reprise.routine.dto.request.ReplaceRoutineRequest;
import com.reprise.routine.dto.request.RoutineExerciseFields;
import com.reprise.routine.dto.response.RoutineSummaryResponse;

/**
 * The delete path against real PostgreSQL: the tombstone the routine gets, the one it hands to
 * every live child, and the single instant both carry.
 *
 * <p>Every assertion reads the columns <b>by name through {@link JdbcTemplate}</b>, after {@link
 * EntityManager#clear()}. That is not decoration. A delete that set {@code deletedAt} on the child
 * <em>entities</em> and never flushed them, or that set it on instances the transaction discarded,
 * would satisfy any assertion made through {@code findById} — the persistence context would answer
 * out of memory. Only the row can say whether the cascade happened. (The {@code clear()} itself
 * buys nothing for {@code jdbc}, which never consults the persistence context; it is here so that a
 * later assertion added through an entity cannot be served from memory either. Same reasoning as
 * {@code RoutineReplaceIT}.)
 */
class RoutineDeleteIT extends AbstractIntegrationTest {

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

  // Copied from RoutineReplaceIT, itself copied from CustomExerciseIT:604, with only the probe's
  // display name changed — AbstractIntegrationTest supplies neither jdbc nor this helper, and
  // lifting it into a shared fixture waits on a forcing change.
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
        "Routine Delete Probe");
    return id;
  }

  @Test
  void should_tombstoneTheRoutineAndEveryLiveChildAtOneInstant_when_deleting() {
    // given: a routine with two exercises
    UUID owner = insertUser("routine-delete-cascade@example.com");
    UUID routineId = UuidV7.generate();
    UUID first = UuidV7.generate();
    UUID second = UuidV7.generate();
    routineService.create(
        owner,
        new CreateRoutineRequest(
            routineId,
            "Push Day",
            null,
            insertPlace(owner, "Gym"),
            null,
            List.of(
                entry(first, "Sled Push", (short) 0), entry(second, "Farmer Carry", (short) 1))),
        null);

    // when
    routineService.delete(owner, routineId, version(routineId));
    entityManager.clear();

    // then: the routine carries a tombstone, and so does every child
    Instant routineDeletedAt = deletedAt("routines", routineId);
    assertThat(routineDeletedAt).isNotNull();

    List<Map<String, Object>> children =
        jdbc.queryForList(
            "SELECT id, deleted_at FROM routine_exercises WHERE routine_id = ? ORDER BY order_index",
            routineId);
    assertThat(children)
        .extracting(row -> row.get("id"), row -> row.get("deleted_at") != null)
        .containsExactly(tuple(first, true), tuple(second, true));

    // and it is one instant, not two. Two reads of a real clock differ by microseconds, and a sync
    // feed replaying this deletion would then see children deleted at a time their parent was not.
    assertThat(children)
        .extracting(row -> ((Timestamp) row.get("deleted_at")).toInstant())
        .containsOnly(routineDeletedAt);

    // and the rows are still there — a hard delete would be re-inserted by the next sync from a
    // device that still holds them, which is what BR-08's tombstone exists to prevent
    assertThat(children).hasSize(2);
  }

  @Test
  void should_leaveAnotherRoutinesChildrenAlone_when_deleting() {
    // given: two routines of the same owner, each with an exercise. The tombstone is scoped by
    // routine id; a cascade that swept every child of the user would pass the test above and
    // silently empty the routines they did not delete.
    UUID owner = insertUser("routine-delete-scope@example.com");
    UUID doomed = UuidV7.generate();
    UUID survivor = UuidV7.generate();
    UUID theirChild = UuidV7.generate();
    routineService.create(
        owner,
        new CreateRoutineRequest(
            doomed,
            "Doomed",
            null,
            null,
            null,
            List.of(entry(UuidV7.generate(), "Lift", (short) 0))),
        null);
    routineService.create(
        owner,
        new CreateRoutineRequest(
            survivor, "Survivor", null, null, null, List.of(entry(theirChild, "Carry", (short) 0))),
        null);

    // when
    routineService.delete(owner, doomed, version(doomed));
    entityManager.clear();

    // then
    assertThat(deletedAt("routines", survivor)).isNull();
    assertThat(deletedAt("routine_exercises", theirChild)).isNull();
  }

  @Test
  void should_keepTheOriginalTombstone_when_aChildWasAlreadyDeleted() {
    // given: a routine whose second exercise was dropped by an earlier replacement, so it already
    // carries a tombstone of its own. BR-08 measures retention in days from that timestamp; a
    // delete that re-stamped it would restart the 90-day clock on a row that has been gone for
    // weeks, and the row would never become collectable.
    UUID owner = insertUser("routine-delete-retention@example.com");
    UUID routineId = UuidV7.generate();
    UUID kept = UuidV7.generate();
    UUID dropped = UuidV7.generate();
    routineService.create(
        owner,
        new CreateRoutineRequest(
            routineId,
            "Pull Day",
            null,
            null,
            null,
            List.of(entry(kept, "Chin Up", (short) 0), entry(dropped, "Face Pull", (short) 1))),
        null);
    routineService.replace(
        owner,
        routineId,
        version(routineId),
        new ReplaceRoutineRequest(
            "Pull Day", null, null, null, null, List.of(entry(kept, "Chin Up", (short) 0)), null),
        null);
    entityManager.clear();
    Instant droppedAt = deletedAt("routine_exercises", dropped);

    // when
    routineService.delete(owner, routineId, version(routineId));
    entityManager.clear();

    // then: the old tombstone is untouched, and the one still live gets the parent's instant
    assertThat(deletedAt("routine_exercises", dropped)).isEqualTo(droppedAt);
    assertThat(deletedAt("routine_exercises", kept)).isEqualTo(deletedAt("routines", routineId));
  }

  @Test
  void should_answerNotFoundOnEveryLaterRead_when_theRoutineIsDeleted() {
    // given: the tombstone is what makes a deleted routine a 404 everywhere, which is the half of
    // the contract a column assertion cannot state
    UUID owner = insertUser("routine-delete-gone@example.com");
    UUID routineId = UuidV7.generate();
    routineService.create(owner, minimal(routineId, "Mobility"), null);

    // when
    routineService.delete(owner, routineId, version(routineId));

    // then
    assertThatThrownBy(() -> routineService.get(owner, routineId))
        .isInstanceOf(ResourceNotFoundException.class);
    assertThat(routineService.list(owner, new RoutineSearchCriteria(true, null, 0)).items())
        .extracting(RoutineSummaryResponse::id)
        .doesNotContain(routineId);

    // and deleting it again is a 404 too, not a second tombstone
    assertThatThrownBy(() -> routineService.delete(owner, routineId, version(routineId)))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void should_answerAConflictCarryingTheServerVersion_when_theIfMatchIsStale() {
    // given: a routine already written once, so its version has moved past what the client holds
    UUID owner = insertUser("routine-delete-stale@example.com");
    UUID routineId = UuidV7.generate();
    routineService.create(owner, minimal(routineId, "Mobility"), null);
    routineService.replace(
        owner,
        routineId,
        version(routineId),
        new ReplaceRoutineRequest("Mobility II", null, null, null, null, List.of(), null),
        null);
    int current = version(routineId);

    // when / then: the version on the wire is read from the row rather than from a constant, so a
    // service reporting the wrong number would still be caught
    assertThat(
            catchThrowableOfType(
                VersionConflictException.class,
                () -> routineService.delete(owner, routineId, current - 1)))
        .extracting(VersionConflictException::serverVersion)
        .isEqualTo(current);

    // and nothing was tombstoned on the way to the refusal
    entityManager.clear();
    assertThat(deletedAt("routines", routineId)).isNull();
  }

  /**
   * The delete's version delta, measured rather than assumed: <b>+1</b>. The tombstone is a real
   * field change on {@code routines}, so Hibernate's own dirty check raises {@code version} at the
   * flush and no forced increment is needed — unlike {@code replace}, whose entire effect can live
   * in the children and which therefore forces the increment and moves by +1 or +2.
   *
   * <p>The number matters even though the row is now unreadable: {@code version} is what the sync
   * change feed will carry for the tombstone, and a delete that spent two versions would describe
   * two writes where one happened.
   */
  @Test
  void should_moveTheVersionByOne_when_deleting() {
    // given
    UUID owner = insertUser("routine-delete-version@example.com");
    UUID routineId = UuidV7.generate();
    routineService.create(owner, minimal(routineId, "Mobility"), null);
    int held = version(routineId);

    // when
    routineService.delete(owner, routineId, held);
    entityManager.clear();

    // then
    assertThat(version(routineId)).isEqualTo(held + 1);
  }

  /**
   * The {@code deleted_at} column of one row, read as a {@link Timestamp} and converted here rather
   * than asked for as an {@code Instant}: the PostgreSQL driver's {@code getObject(int, Class)} has
   * no {@code Instant} branch, so the conversion has to happen on this side either way.
   */
  private Instant deletedAt(String table, UUID id) {
    Timestamp stamp =
        jdbc.queryForObject(
            "SELECT deleted_at FROM " + table + " WHERE id = ?", Timestamp.class, id);
    return stamp == null ? null : stamp.toInstant();
  }

  private int version(UUID routineId) {
    return jdbc.queryForObject(
        "SELECT version FROM routines WHERE id = ?", Integer.class, routineId);
  }

  private static CreateRoutineRequest minimal(UUID routineId, String name) {
    return new CreateRoutineRequest(routineId, name, null, null, null, List.of());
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
