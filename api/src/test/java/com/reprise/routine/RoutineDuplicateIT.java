package com.reprise.routine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.math.BigDecimal;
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
import com.reprise.routine.dto.request.CreateRoutineRequest;
import com.reprise.routine.dto.request.ReplaceRoutineRequest;
import com.reprise.routine.dto.request.RoutineExerciseFields;
import com.reprise.routine.dto.response.RoutineDetailResponse;

import tools.jackson.databind.json.JsonMapper;

/**
 * The duplicate path against real PostgreSQL: row facts no mock can see.
 *
 * <p>Every assertion reads {@code routines} and {@code routine_exercises} <b>by column name through
 * {@link JdbcTemplate}</b>, after {@link EntityManager#clear()}, for the reason {@code
 * RoutineMappingIT} states — an assertion made through a returned entity cannot detect a column
 * mapped to the wrong field, because the getter would read back from the same wrong column the
 * setter wrote. {@code origin_routine_id} and {@code deleted_at} are exactly this kind of column:
 * both are {@code uuid}/{@code timestamptz} neighbours of other columns on the same two tables.
 */
class RoutineDuplicateIT extends AbstractIntegrationTest {

  @Autowired private RoutineService routineService;
  @Autowired private EntityManager entityManager;
  @Autowired private JdbcTemplate jdbc;

  @BeforeEach
  void truncateBefore() {
    jdbc.execute("TRUNCATE users CASCADE");
  }

  @AfterEach
  void truncateAfter() {
    jdbc.execute("TRUNCATE users CASCADE");
  }

  @Test
  void should_keepBothPerSetArrays_when_duplicating() {
    UUID owner = insertUser("per-set-duplicate@example.com");
    var json = JsonMapper.builder().build();
    UUID id = UuidV7.generate();
    var request =
        json.readValue(
            """
        {"id":"%s","name":"Pyramid","exercises":[{"customName":"Press",
         "kind":"STRENGTH","targetSets":3,"targetSetReps":["12","10","8"],
         "targetSetWeightsKg":[60,null,80]}]}
        """
                .formatted(id),
            CreateRoutineRequest.class);
    routineService.create(owner, request, null);
    var copy = routineService.duplicate(owner, id);
    entityManager.clear();
    assertThat(
            jdbc.queryForObject(
                "SELECT target_set_reps::text FROM routine_exercises WHERE routine_id=?",
                String.class,
                copy.id()))
        .isEqualTo("{12,10,8}");
    assertThat(
            jdbc.queryForObject(
                "SELECT target_set_weights_kg::text FROM routine_exercises WHERE routine_id=?",
                String.class,
                copy.id()))
        .isEqualTo("{60.00,NULL,80.00}");
  }

  // Copied from RoutineReplaceIT, itself copied from CustomExerciseIT:604 — AbstractIntegrationTest
  // supplies neither jdbc nor this helper, and lifting it into a shared fixture waits on a forcing
  // change, not to be done here.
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
        "Routine Duplicate Probe");
    return id;
  }

  @Test
  void should_createACompleteCopyOfTheSourceRowByRow_when_duplicating() {
    // given: a routine with its own fields and one live child
    UUID owner = insertUser("routine-duplicate-happy@example.com");
    UUID sourceId = UuidV7.generate();
    UUID original = UuidV7.generate();
    routineService.create(
        owner,
        new CreateRoutineRequest(
            sourceId,
            "Push Day",
            "Chest and triceps",
            insertPlace(owner, "Gym"),
            Instant.parse("2026-08-01T00:00:00Z"),
            List.of(entry(original, null, "Sled Push", (short) 0, new BigDecimal("60.00")))),
        null);

    // when
    RoutineDetailResponse response = routineService.duplicate(owner, sourceId);
    entityManager.clear();

    // then: a new row, distinct from the source, read by column name rather than through the
    // response — origin_routine_id and deleted_at are exactly the kind of same-typed neighbour
    // column a mistaken @Column(name = ...) could cross-wire and still pass ddl-auto: validate
    assertThat(response.id()).isNotNull().isNotEqualTo(sourceId);
    Map<String, Object> copyRow =
        jdbc.queryForMap("SELECT * FROM routines WHERE id = ?", response.id());
    assertThat(copyRow.get("owner_id")).isEqualTo(owner);
    assertThat(copyRow.get("name")).isEqualTo("Push Day (copy)");
    assertThat(copyRow.get("description")).isEqualTo("Chest and triceps");
    assertThat(copyRow.get("is_archived")).isEqualTo(false);
    assertThat(copyRow.get("origin_routine_id")).isEqualTo(sourceId);
    assertThat(copyRow.get("client_updated_at")).isNull();
    assertThat(copyRow.get("deleted_at")).isNull();
    // and the copy's version starts exactly where a freshly inserted row's does, and the response
    // agrees with the row — replace on this branch once answered 0 while the row itself held 1
    assertThat(((Number) copyRow.get("version")).intValue()).isZero();
    assertThat(response.version()).isEqualTo(((Number) copyRow.get("version")).intValue());

    Map<String, Object> copyChildRow =
        jdbc.queryForMap("SELECT * FROM routine_exercises WHERE routine_id = ?", response.id());
    assertThat(copyChildRow.get("target_weight_kg")).isEqualTo(new BigDecimal("60.00"));
  }

  @Test
  void should_leaveTheSourceCompletelyUnmodified_when_duplicating() {
    // given: a routine with a version and an updated_at already set by its own creation
    UUID owner = insertUser("routine-duplicate-source-untouched@example.com");
    UUID sourceId = UuidV7.generate();
    routineService.create(owner, minimal(sourceId, "Leg Day"), null);
    entityManager.clear();
    int versionBefore = version(sourceId);
    Instant updatedAtBefore = updatedAt(sourceId);

    // when
    routineService.duplicate(owner, sourceId);
    entityManager.clear();

    // then: duplicate only creates — it never touches the row it read from
    assertThat(version(sourceId)).isEqualTo(versionBefore);
    assertThat(updatedAt(sourceId)).isEqualTo(updatedAtBefore);
  }

  @Test
  void should_copyEveryLiveChildWithAFreshIdInDenseOrder_when_duplicating() {
    // given: two live children, already in dense order
    UUID owner = insertUser("routine-duplicate-children@example.com");
    UUID sourceId = UuidV7.generate();
    UUID first = UuidV7.generate();
    UUID second = UuidV7.generate();
    routineService.create(
        owner,
        new CreateRoutineRequest(
            sourceId,
            "Pull Day",
            null,
            null,
            null,
            List.of(
                entry(first, null, "Chin Up", (short) 0),
                entry(second, null, "Face Pull", (short) 1))),
        null);

    // when
    RoutineDetailResponse response = routineService.duplicate(owner, sourceId);
    entityManager.clear();

    // then: two rows under the new parent, neither reusing a source child's id
    List<Map<String, Object>> copiedChildren = children(response.id());
    assertThat(copiedChildren).hasSize(2);
    assertThat(copiedChildren).extracting(row -> row.get("id")).doesNotContain(first, second);

    // and dense order and content survive
    assertThat(copiedChildren)
        .extracting(
            row -> ((Number) row.get("order_index")).shortValue(), row -> row.get("custom_name"))
        .containsExactly(tuple((short) 0, "Chin Up"), tuple((short) 1, "Face Pull"));
  }

  @Test
  void should_notCopyATombstonedChild_when_duplicating() {
    // given: a routine whose second exercise was dropped by an earlier replacement, so it now
    // carries a tombstone rather than being gone
    UUID owner = insertUser("routine-duplicate-tombstone@example.com");
    UUID sourceId = UuidV7.generate();
    UUID kept = UuidV7.generate();
    UUID dropped = UuidV7.generate();
    routineService.create(
        owner,
        new CreateRoutineRequest(
            sourceId,
            "Circuit",
            null,
            null,
            null,
            List.of(
                entry(kept, null, "Sled Push", (short) 0),
                entry(dropped, null, "Farmer Carry", (short) 1))),
        null);
    routineService.replace(
        owner,
        sourceId,
        version(sourceId),
        new ReplaceRoutineRequest(
            "Circuit",
            null,
            null,
            null,
            null,
            List.of(entry(kept, null, "Sled Push", (short) 0)),
            null),
        null);

    // when
    RoutineDetailResponse response = routineService.duplicate(owner, sourceId);
    entityManager.clear();

    // then: one child crosses, not two — the tombstoned one is left behind
    List<Map<String, Object>> copiedChildren = children(response.id());
    assertThat(copiedChildren).hasSize(1);
    assertThat(copiedChildren.getFirst().get("custom_name")).isEqualTo("Sled Push");
    assertThat(response.exercises()).hasSize(1);
  }

  @Test
  void should_refuseAnotherUsersRoutine_when_duplicating() {
    // given: 404 rather than 403, so a caller cannot learn that a stranger's routine exists — the
    // same require() gate get() uses
    UUID owner = insertUser("routine-duplicate-owner@example.com");
    UUID stranger = insertUser("routine-duplicate-stranger@example.com");
    UUID sourceId = UuidV7.generate();
    routineService.create(stranger, minimal(sourceId, "Their Day"), null);

    // when / then
    assertThatThrownBy(() -> routineService.duplicate(owner, sourceId))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  private int version(UUID routineId) {
    return jdbc.queryForObject(
        "SELECT version FROM routines WHERE id = ?", Integer.class, routineId);
  }

  private Instant updatedAt(UUID routineId) {
    Timestamp stamp =
        jdbc.queryForObject(
            "SELECT updated_at FROM routines WHERE id = ?", Timestamp.class, routineId);
    return stamp.toInstant();
  }

  private List<Map<String, Object>> children(UUID routineId) {
    return jdbc.queryForList(
        "SELECT id, exercise_id, custom_name, order_index FROM routine_exercises"
            + " WHERE routine_id = ? ORDER BY order_index",
        routineId);
  }

  private static CreateRoutineRequest minimal(UUID routineId, String name) {
    return new CreateRoutineRequest(routineId, name, null, null, null, List.of());
  }

  private static RoutineExerciseFields entry(
      UUID id, UUID exerciseId, String customName, Short orderIndex) {
    return entry(id, exerciseId, customName, orderIndex, null);
  }

  private static RoutineExerciseFields entry(
      UUID id, UUID exerciseId, String customName, Short orderIndex, BigDecimal targetWeightKg) {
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
        targetWeightKg,
        null,
        null,
        null);
  }
}
