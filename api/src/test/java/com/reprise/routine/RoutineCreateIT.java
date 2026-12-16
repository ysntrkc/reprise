package com.reprise.routine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.tuple;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.DuplicateResourceException;
import com.reprise.routine.dto.request.CreateRoutineRequest;
import com.reprise.routine.dto.request.RoutineExerciseFields;
import com.reprise.routine.dto.response.RoutineDetailResponse;
import com.reprise.routine.dto.response.RoutineExerciseResponse;

/**
 * The create path against real PostgreSQL.
 *
 * <p>Two things no unit test can reach. The first is the constraint name: {@code RoutineService}
 * translates {@code routines_pkey} into a 409 and rethrows everything else, and a unit test can
 * only feed it the same string the service already holds — the assertion is circular, and would
 * stay green if PostgreSQL named the key something else entirely. The second is the schema: the
 * service builds both rows by hand, and a {@code NOT NULL} column it forgets is a runtime failure
 * that mocked repositories accept without complaint.
 */
class RoutineCreateIT extends AbstractIntegrationTest {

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
        "Routine Create Probe");
    return id;
  }

  /** A global catalogue row, which every user may reference. */
  private UUID insertCatalogueExercise(String name) {
    UUID id = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO exercises (id, owner_id, name, name_normalized, primary_muscles,
                               secondary_muscles, image_paths, source, created_at, updated_at)
        VALUES (?, NULL, ?, ?, '{}', '{}', '{}', 'FREE_EXERCISE_DB', now(), now())
        """,
        id,
        name,
        name.toLowerCase(Locale.ROOT));
    return id;
  }

  @Test
  void should_storeTheRoutineAndItsChildren_when_created() {
    // given
    UUID owner = insertUser("routine-create-happy@example.com");
    UUID catalogue = insertCatalogueExercise("Barbell Bench Press");
    UUID routineId = UuidV7.generate();
    UUID referencing = UuidV7.generate();
    UUID freeText = UuidV7.generate();

    // when: the second entry sorts ahead of the first, so the stored order is the server's
    routineService.create(
        owner,
        new CreateRoutineRequest(
            routineId,
            "Push Day",
            "Chest and triceps",
            insertPlace(owner, "Gym"),
            null,
            List.of(
                entry(referencing, catalogue, null, (short) 9),
                entry(freeText, null, "Sled Push", (short) 2))),
        null);

    // then: read by column name, never through the entity
    Map<String, Object> routine =
        jdbc.queryForMap("SELECT * FROM routines WHERE id = ?", routineId);
    assertThat(routine.get("owner_id")).isEqualTo(owner);
    assertThat(routine.get("name")).isEqualTo("Push Day");
    assertThat(routine.get("is_archived")).isEqualTo(false);
    assertThat(routine.get("version")).isEqualTo(0);

    List<Map<String, Object>> children =
        jdbc.queryForList(
            "SELECT id, exercise_id, custom_name, order_index, kind FROM routine_exercises"
                + " WHERE routine_id = ? ORDER BY order_index",
            routineId);
    assertThat(children)
        .extracting(row -> row.get("id"), row -> ((Number) row.get("order_index")).shortValue())
        .containsExactly(tuple(freeText, (short) 0), tuple(referencing, (short) 1));
    assertThat(children.getFirst().get("custom_name")).isEqualTo("Sled Push");
    assertThat(children.getFirst().get("kind")).isEqualTo("STRENGTH");
    assertThat(children.getLast().get("exercise_id")).isEqualTo(catalogue);
  }

  @Test
  void should_refuseTheSecondCreate_when_thatIdIsAlreadyTaken() {
    // given: the same id twice, as a client retrying a request whose response it never saw
    UUID owner = insertUser("routine-create-dup@example.com");
    UUID routineId = UuidV7.generate();
    routineService.create(owner, minimal(routineId), null);

    // when / then: 409 rather than the advice's generic conflict, which is what proves the
    // constant in RoutineService is the name PostgreSQL and Hibernate really report
    assertThatThrownBy(() -> routineService.create(owner, minimal(routineId), null))
        .isInstanceOf(DuplicateResourceException.class);
  }

  /**
   * The same payload the unit test pins, but through the real write path against a real database —
   * because the resolver is mocked in {@code RoutineServiceCreateTest}, so no unit test of {@code
   * create} reaches the comparator at all. Two free-text entries with no order index is what a
   * client appending exercises sends, and it used to be a 500.
   */
  @Test
  void should_storeBothEntries_when_neitherCarriesAnIdOrAnOrderIndex() {
    // given
    UUID owner = insertUser("routine-create-unordered@example.com");
    UUID routineId = UuidV7.generate();

    // when
    routineService.create(
        owner,
        new CreateRoutineRequest(
            routineId,
            "Circuit",
            null,
            null,
            null,
            List.of(entry(null, null, "Sled Push", null), entry(null, null, "Farmer Carry", null))),
        null);

    // then
    assertThat(
            jdbc.queryForList(
                "SELECT custom_name, order_index FROM routine_exercises WHERE routine_id = ?"
                    + " ORDER BY order_index",
                routineId))
        .extracting(
            row -> row.get("custom_name"), row -> ((Number) row.get("order_index")).shortValue())
        .containsExactly(tuple("Sled Push", (short) 0), tuple("Farmer Carry", (short) 1));
  }

  /**
   * The failure {@code replace} already refuses at 400 through {@code
   * RoutineExerciseReconciler.requireDistinctIds}, reached here through {@code create} instead —
   * against a real database, because a unit test's mocked repository cannot reproduce what two
   * entries sharing one id actually do to the insert.
   */
  @Test
  void should_refuseThePayload_when_twoEntriesShareAChildId() {
    // given: the same child id twice, exactly as RoutineReplaceIT and RoutineServiceReplaceTest pin
    // for replace
    UUID owner = insertUser("routine-create-dup-child@example.com");
    UUID routineId = UuidV7.generate();
    UUID sharedId = UuidV7.generate();

    // when
    Throwable thrown =
        catchThrowable(
            () ->
                routineService.create(
                    owner,
                    new CreateRoutineRequest(
                        routineId,
                        "Push Day",
                        null,
                        null,
                        null,
                        List.of(
                            entry(sharedId, null, "Sled Push", (short) 0),
                            entry(sharedId, null, "Farmer Carry", (short) 1))),
                    null));

    // then: a 400 naming the repeat, not the 409 a re-used primary key would otherwise answer
    assertThat(thrown).hasMessageContaining("exercises[1].id");

    // and nothing was written at all — neither the parent nor either child
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM routines WHERE id = ?", Integer.class, routineId))
        .isZero();
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM routine_exercises WHERE routine_id = ?",
                Integer.class,
                routineId))
        .isZero();
  }

  /**
   * Finding 3: no test anywhere called {@code RoutineMapper.toResponse} and read {@code
   * .bodyweight()} off the result — every {@code bodyweight=true} assertion read straight from
   * Postgres via jdbc, bypassing the mapper entirely. MapStruct defaults to WARN on an unmapped
   * target field, so a mapping gap here would pass every other test in the suite silently. This
   * reads both: the stored column, and the value {@link RoutineMapper#toDetail} actually returns
   * through the real {@link RoutineService#create} path.
   */
  @Test
  void should_carryBodyweightThroughTheMapper_when_created() {
    // given
    UUID owner = insertUser("routine-create-bodyweight-mapper@example.com");
    UUID routineId = UuidV7.generate();
    UUID entryId = UuidV7.generate();

    // when
    RoutineDetailResponse response =
        routineService.create(
            owner,
            new CreateRoutineRequest(
                routineId,
                "Calisthenics",
                null,
                null,
                null,
                List.of(
                    new RoutineExerciseFields(
                        entryId, null, "Pull-Up", (short) 0, null, null, true, null, null, null,
                        null, null, null, null, null))),
            null);

    // then: the stored column
    assertThat(
            jdbc.queryForObject(
                "SELECT is_bodyweight FROM routine_exercises WHERE id = ?", Boolean.class, entryId))
        .isTrue();

    // and: the mapped response — not bypassed by reading straight from Postgres above
    assertThat(response.exercises())
        .extracting(RoutineExerciseResponse::bodyweight)
        .containsExactly(true);
  }

  private static CreateRoutineRequest minimal(UUID routineId) {
    return new CreateRoutineRequest(routineId, "Leg Day", null, null, null, List.of());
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
