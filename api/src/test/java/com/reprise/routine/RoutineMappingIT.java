package com.reprise.routine;

import static org.assertj.core.api.Assertions.assertThat;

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
import com.reprise.routine.dto.request.CreateRoutineRequest;
import com.reprise.routine.dto.request.ReplaceRoutineRequest;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Proves the entity mapping round-trips through PostgreSQL, not merely that the Java object holds
 * the values it was given. {@code order_index}, {@code target_sets} and {@code target_rest_seconds}
 * are all {@code smallint}: a symmetric swap between any two {@code @Column} names would leave the
 * setter and getter wrong in the same direction, so both {@code ddl-auto: validate} and an
 * assertion through the saved instance would accept it. Only a read by column name through {@link
 * JdbcTemplate}, after {@link EntityManager#clear()} evicts the persistence context, actually
 * exercises the mapping.
 */
class RoutineMappingIT extends AbstractIntegrationTest {

  @Autowired private RoutineService routineService;
  @Autowired private RoutineRepository routineRepository;
  @Autowired private RoutineExerciseRepository routineExerciseRepository;
  @Autowired private EntityManager entityManager;
  @Autowired private JdbcTemplate jdbc;

  @BeforeEach
  void truncateUsersBefore() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @AfterEach
  void truncateUsersAfter() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_mapBothPerSetColumnsByNameAndClearThemOnReplace() throws Exception {
    UUID owner = insertUser("per-set-mapping@example.com");
    JsonMapper json = JsonMapper.builder().build();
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
    var saved = routineService.create(owner, request, null);
    UUID child = saved.exercises().getFirst().id();
    entityManager.clear();
    assertThat(
            jdbc.queryForObject(
                "SELECT target_set_reps::text FROM routine_exercises WHERE id=?",
                String.class,
                child))
        .isEqualTo("{12,10,8}");
    assertThat(
            jdbc.queryForObject(
                "SELECT target_set_weights_kg::text FROM routine_exercises WHERE id=?",
                String.class,
                child))
        .isEqualTo("{60.00,NULL,80.00}");
    jdbc.update(
        "UPDATE routine_exercises SET target_set_reps=ARRAY['15','9','6'], target_set_weights_kg=ARRAY[62.5,NULL,82.5] WHERE id=?",
        child);
    entityManager.clear();
    JsonNode read = json.valueToTree(routineService.get(owner, id).exercises().getFirst());
    assertThat(read.path("targetSetReps")).isEqualTo(json.readTree("[\"15\",\"9\",\"6\"]"));
    assertThat(read.path("targetSetWeightsKg").get(0).decimalValue()).isEqualByComparingTo("62.50");
    assertThat(read.path("targetSetWeightsKg").get(1).isNull()).isTrue();
    assertThat(read.path("targetSetWeightsKg").get(2).decimalValue()).isEqualByComparingTo("82.50");
    var replacement =
        json.readValue(
            """
        {"name":"Uniform","perSetTargets":true,"exercises":[{"id":"%s","customName":"Press","targetSets":3,"targetReps":"8"}]}
        """
                .formatted(child),
            ReplaceRoutineRequest.class);
    routineService.replace(owner, id, saved.version(), replacement, null);
    assertThat(
            jdbc.queryForMap(
                    "SELECT target_set_reps,target_set_weights_kg FROM routine_exercises WHERE id=?",
                    child)
                .values())
        .containsOnlyNulls();
  }

  /**
   * A duplicated routine keeps its pairings. The key is copied verbatim rather than remapped: it is
   * parent-scoped — two rows are a superset only when they are adjacent within the same routine —
   * so the same value appearing under two routines is not an identity claim and no query crosses
   * parents to be confused by it.
   *
   * <p>Aimed at {@code copyChild}, which is a third write path beside {@code apply}'s insert and
   * update and shares nothing with them: a field added to the entity and wired into {@code apply}
   * alone is dropped here, silently, on every duplication.
   */
  @Test
  void should_keepTheSupersetKey_when_aRoutineIsDuplicated() {
    // given: two adjacent exercises sharing one group
    UUID ownerId = insertUser("superset-copy@example.com");
    UUID group = UuidV7.generate();
    UUID routineId = insertRoutineWithSuperset(ownerId, group);

    // when
    UUID copyId = routineService.duplicate(ownerId, routineId).id();
    entityManager.clear();

    // then: both copied children carry the pairing
    List<UUID> groups =
        jdbc.queryForList(
            "SELECT superset_group FROM routine_exercises WHERE routine_id = ? ORDER BY order_index",
            UUID.class,
            copyId);
    assertThat(groups).containsExactly(group, group);
  }

  /**
   * A duplicated routine keeps {@code isBodyweight}. Aimed at {@code copyChild} for the same reason
   * {@link #should_keepTheSupersetKey_when_aRoutineIsDuplicated} is: it is a third write path
   * beside {@code apply}'s insert and update and shares nothing with them, so a field wired into
   * {@code apply} alone is dropped here, silently, on every duplication.
   */
  @Test
  void should_keepBodyweight_when_aRoutineIsDuplicated() {
    // given: one bodyweight entry
    UUID ownerId = insertUser("bodyweight-copy@example.com");
    UUID routineId = insertRoutineWithBodyweightExercise(ownerId);

    // when
    UUID copyId = routineService.duplicate(ownerId, routineId).id();
    entityManager.clear();

    // then: the copied child still carries the flag
    Boolean stored =
        jdbc.queryForObject(
            "SELECT is_bodyweight FROM routine_exercises WHERE routine_id = ?",
            Boolean.class,
            copyId);
    assertThat(stored).isTrue();
  }

  /** A routine whose one entry is marked bodyweight. */
  private UUID insertRoutineWithBodyweightExercise(UUID ownerId) {
    Routine routine = new Routine();
    routine.setId(UuidV7.generate());
    routine.setOwnerId(ownerId);
    routine.setName("Pull-Up Day");
    routineRepository.saveAndFlush(routine);

    RoutineExercise child = new RoutineExercise();
    child.setId(UuidV7.generate());
    child.setRoutineId(routine.getId());
    child.setCustomName("Pull-Up");
    child.setOrderIndex((short) 0);
    child.setKind(RoutineExerciseKind.STRENGTH);
    child.setBodyweight(true);
    routineExerciseRepository.saveAndFlush(child);

    entityManager.clear();
    return routine.getId();
  }

  /** A routine whose two entries are one superset — adjacent, sharing a key. */
  private UUID insertRoutineWithSuperset(UUID ownerId, UUID group) {
    Routine routine = new Routine();
    routine.setId(UuidV7.generate());
    routine.setOwnerId(ownerId);
    routine.setName("Push Pair");
    routineRepository.saveAndFlush(routine);

    for (short index = 0; index < 2; index++) {
      RoutineExercise child = new RoutineExercise();
      child.setId(UuidV7.generate());
      child.setRoutineId(routine.getId());
      child.setCustomName("Paired " + index);
      child.setOrderIndex(index);
      child.setKind(RoutineExerciseKind.STRENGTH);
      child.setSupersetGroup(group);
      routineExerciseRepository.saveAndFlush(child);
    }
    entityManager.clear();
    return routine.getId();
  }

  // Copied verbatim from CustomExerciseIT:604 — AbstractIntegrationTest supplies neither jdbc nor
  // this helper, and lifting it into a shared fixture waits on a forcing change, not to be done
  // here.
  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Custom Exercise Probe");
    return id;
  }

  /**
   * Reads the three smallint columns BY NAME through jdbc. An assertion through the entity cannot
   * detect a symmetric swap between them: setter and getter would be wrong in the same direction,
   * and ddl-auto: validate accepts it because both columns exist with compatible types.
   */
  @Test
  void should_mapEachSmallintToItsOwnColumn_when_theChildIsStored() {
    // given
    UUID ownerId = insertUser("routines-map@example.com");
    Routine routine = new Routine();
    routine.setId(UuidV7.generate());
    routine.setOwnerId(ownerId);
    routine.setName("Lower Body");
    routineRepository.saveAndFlush(routine);

    RoutineExercise child = new RoutineExercise();
    child.setId(UuidV7.generate());
    child.setRoutineId(routine.getId());
    child.setCustomName("Standing Wall March");
    child.setOrderIndex((short) 3);
    child.setKind(RoutineExerciseKind.STRENGTH);
    child.setTargetSets((short) 5);
    child.setTargetRestSeconds((short) 7);
    routineExerciseRepository.saveAndFlush(child);

    // when
    entityManager.clear();

    // then — distinct values, so a swap between any two produces a mismatch
    assertThat(
            jdbc.queryForObject(
                "SELECT order_index FROM routine_exercises WHERE id = ?",
                Short.class,
                child.getId()))
        .isEqualTo((short) 3);
    assertThat(
            jdbc.queryForObject(
                "SELECT target_sets FROM routine_exercises WHERE id = ?",
                Short.class,
                child.getId()))
        .isEqualTo((short) 5);
    assertThat(
            jdbc.queryForObject(
                "SELECT target_rest_seconds FROM routine_exercises WHERE id = ?",
                Short.class,
                child.getId()))
        .isEqualTo((short) 7);
  }

  @Test
  void should_writeTargetDurationToItsOwnColumn_when_versionIsAlsoStored() {
    // given
    UUID ownerId = insertUser("routine-duration-map@example.com");
    Routine routine = new Routine();
    routine.setId(UuidV7.generate());
    routine.setOwnerId(ownerId);
    routine.setName("Timed Holds");
    routineRepository.saveAndFlush(routine);

    RoutineExercise child = new RoutineExercise();
    child.setId(UuidV7.generate());
    child.setRoutineId(routine.getId());
    child.setCustomName("Wall Sit");
    child.setOrderIndex((short) 0);
    child.setKind(RoutineExerciseKind.HOLD);
    child.setTargetDurationSeconds(90);
    routineExerciseRepository.saveAndFlush(child);

    // when
    entityManager.clear();

    // then: both integer columns are read by name, outside Hibernate's mapping
    Map<String, Object> row =
        jdbc.queryForMap(
            "SELECT target_duration_seconds, version FROM routine_exercises WHERE id = ?",
            child.getId());
    assertThat(row.get("target_duration_seconds")).isEqualTo(90);
    assertThat(row.get("version")).isEqualTo(child.getVersion());
  }

  @Test
  void should_writeTargetWeightToItsOwnColumn_when_theChildIsStored() {
    // given: a child with a starting weight and a different numeric beside it
    UUID ownerId = insertUser("routine-weight-map@example.com");
    Routine routine = new Routine();
    routine.setId(UuidV7.generate());
    routine.setOwnerId(ownerId);
    routine.setName("Weighted Routine");
    routineRepository.saveAndFlush(routine);

    RoutineExercise child = new RoutineExercise();
    child.setId(UuidV7.generate());
    child.setRoutineId(routine.getId());
    child.setCustomName("Bench Press");
    child.setOrderIndex((short) 0);
    child.setKind(RoutineExerciseKind.STRENGTH);
    child.setTargetWeightKg(new BigDecimal("62.50"));
    child.setTargetDurationSeconds(45);

    // when
    routineExerciseRepository.saveAndFlush(child);
    entityManager.clear();

    // then: read by column name, not through the entity
    assertThat(
            jdbc.queryForObject(
                "SELECT target_weight_kg FROM routine_exercises WHERE id = ?",
                BigDecimal.class,
                child.getId()))
        .isEqualByComparingTo("62.50");
  }

  /**
   * client_updated_at is declared by Routine itself. If it were moved to SyncableEntity the context
   * would fail to start on the six syncable tables that lack the column, so this test proves the
   * column is reachable from this entity rather than merely that a field exists.
   */
  @Test
  void should_persistClientUpdatedAt_when_theRootCarriesIt() {
    // given
    UUID ownerId = insertUser("routines-cua@example.com");
    Routine routine = new Routine();
    routine.setId(UuidV7.generate());
    routine.setOwnerId(ownerId);
    routine.setName("Upper Body");
    routine.setClientUpdatedAt(Instant.parse("2026-08-14T09:15:00Z"));

    // when
    routineRepository.saveAndFlush(routine);
    entityManager.clear();

    // then
    assertThat(
            jdbc.queryForObject(
                "SELECT client_updated_at FROM routines WHERE id = ?",
                Timestamp.class,
                routine.getId()))
        .isEqualTo(Timestamp.from(Instant.parse("2026-08-14T09:15:00Z")));
  }
}
