package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;

/**
 * Proves the three session tables round-trip through PostgreSQL, not merely that the Java object
 * holds the values it was given. {@code exercise_sets} has four {@code smallint} columns — {@code
 * set_index}, {@code reps}, {@code rpm} and {@code rest_seconds} — of which {@code rpm} and {@code
 * rest_seconds} are adjacent in {@code V4__create_sessions.sql}. It also has a {@code numeric(3,1)}
 * <b>pair</b>, {@code rir} and {@code rpe}: V15 widened {@code rir} out of the smallint group and
 * created {@code rpe} beside it, so the group it left is not the end of the story — the pair is a
 * fresh instance of the same trap and is guarded here by name in its own right, in {@code
 * should_writeEachEffortScaleToItsOwnColumn_when_setsAreRatedInBothScales}. {@code
 * session_exercises.order_index} / {@code workout_sessions.perceived_effort} are further {@code
 * smallint}s. A symmetric swap between any two same-typed {@code @Column} names — adjacent or not —
 * leaves the setter and getter wrong in the same direction, so both {@code ddl-auto: validate} and
 * an assertion through the saved instance would accept it. Only a read by column name through
 * {@link JdbcTemplate}, after {@link EntityManager#clear()} evicts the persistence context,
 * actually exercises the mapping.
 *
 * <p>{@code @Transactional}, matching {@code ExerciseMappingIT} rather than {@code
 * RoutineMappingIT}: this class inserts real rows into {@code users} through {@link
 * #insertUser(String)}, and one Postgres container serves every IT class in a run. Left
 * uncommitted, those rows corrupt an unrelated absolute-count assertion in {@code
 * PersistenceSemanticsIT} for whichever class happens to run after this one — confirmed by running
 * {@code RoutineMappingIT} immediately before {@code PersistenceSemanticsIT} in isolation, which
 * reproduces the same assertion failure — {@code repository.count()} inflated by leaked rows — on
 * already-merged code, without this class existing at all. The rollback this annotation buys keeps
 * the shared container clean of this class's fixtures once each test method ends.
 */
@Transactional
class SessionMappingIT extends AbstractIntegrationTest {

  @Autowired private WorkoutSessionRepository workoutSessionRepository;
  @Autowired private SessionExerciseRepository sessionExerciseRepository;
  @Autowired private ExerciseSetRepository exerciseSetRepository;
  @Autowired private EntityManager entityManager;
  @Autowired private JdbcTemplate jdbc;

  // Copied verbatim from CustomExerciseIT:604 / RoutineMappingIT — AbstractIntegrationTest
  // supplies neither jdbc nor this helper.
  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Session Mapping Probe");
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

  private UUID insertSessionExercise(UUID sessionId, UUID exerciseId) {
    SessionExercise exercise = new SessionExercise();
    exercise.setId(UuidV7.generate());
    exercise.setSessionId(sessionId);
    exercise.setExerciseId(exerciseId);
    exercise.setOrderIndex((short) 1);
    exercise.setKind(SessionExerciseKind.STRENGTH);
    return sessionExerciseRepository.saveAndFlush(exercise).getId();
  }

  /**
   * Reads all four smallint columns BY NAME through jdbc, each with an explicit target type. An
   * assertion through the entity cannot detect a symmetric swap between any two of them: setter and
   * getter would be wrong in the same direction, and ddl-auto: validate accepts it because every
   * named column exists with a compatible type.
   */
  @Test
  void should_writeEachSmallintToItsOwnColumn_when_aSetIsSaved() {
    // given — distinct values, so a swap between any two surfaces as a wrong value in the
    // read-back below. The values are all positive, so V25's floors on reps, rpm and
    // rest_seconds cannot fail the insert instead: these assertions are the only thing that
    // catches a swap.
    // Verified: swapping rpm/rest_seconds reds here, on the rpm assertion. rir left this group
    // for the numeric pair below, which carries its own by-name guard — it is not unguarded.
    UUID userId = insertUser("sets-map@example.com");
    UUID exerciseId = insertExercise("Barbell Row");
    UUID sessionId = insertSession(userId);
    UUID sessionExerciseId = insertSessionExercise(sessionId, exerciseId);

    ExerciseSet set = new ExerciseSet();
    set.setId(UuidV7.generate());
    set.setSessionExerciseId(sessionExerciseId);
    set.setSetIndex((short) 1);
    set.setSetType(SetType.WORKING);
    set.setReps((short) 12);
    set.setRpm((short) 80);
    set.setRestSeconds((short) 90);
    set.setCompleted(true);

    // when
    exerciseSetRepository.saveAndFlush(set);
    entityManager.clear();

    // then
    assertThat(smallint("set_index", set.getId())).isEqualTo((short) 1);
    assertThat(smallint("reps", set.getId())).isEqualTo((short) 12);
    assertThat(smallint("rpm", set.getId())).isEqualTo((short) 80);
    assertThat(smallint("rest_seconds", set.getId())).isEqualTo((short) 90);
  }

  private Short smallint(String column, UUID setId) {
    return jdbc.queryForObject(
        "SELECT " + column + " FROM exercise_sets WHERE id = ?", Short.class, setId);
  }

  /**
   * rir is numeric(3,1) from V15: half-point ratings are standard on both effort scales, and a
   * smallint rir beside a numeric rpe would make the pair asymmetric and the RIR/RPE conversion
   * lossy in one direction only. Compares numerically — the scale the column applies is not
   * necessarily the scale the value was written with, the same reason {@code
   * should_roundTripWeightAndDistanceExactly_when_aSetCarriesBothMeasures} compares that way.
   */
  @Test
  void should_keepTheHalfPoint_when_aSetRecordsAFractionalRir() {
    // given
    UUID userId = insertUser("rir-half@example.com");
    UUID exerciseId = insertExercise("Romanian Deadlift");
    UUID sessionId = insertSession(userId);
    UUID sessionExerciseId = insertSessionExercise(sessionId, exerciseId);

    ExerciseSet set = new ExerciseSet();
    set.setId(UuidV7.generate());
    set.setSessionExerciseId(sessionExerciseId);
    set.setSetIndex((short) 0);
    set.setSetType(SetType.WORKING);
    set.setRir(new BigDecimal("2.5"));
    set.setCompleted(true);

    // when
    exerciseSetRepository.saveAndFlush(set);
    entityManager.clear();

    // then: the half point survived the round trip rather than truncating to 2
    BigDecimal stored =
        jdbc.queryForObject(
            "SELECT rir FROM exercise_sets WHERE id = ?", BigDecimal.class, set.getId());
    assertThat(stored).isEqualByComparingTo(new BigDecimal("2.5"));
  }

  /**
   * Reads the two {@code numeric(3,1)} effort columns BY NAME through jdbc. V15 created {@code rpe}
   * beside a widened {@code rir}, which is a fresh instance of exactly the trap the smallint test
   * above exists for: two same-typed, adjacent columns whose {@code @Column(name = …)} could be
   * swapped without {@code ddl-auto: validate} noticing and without any assertion made through the
   * entity noticing either — setter and getter would be wrong in the same direction.
   *
   * <p><b>Two rows, not one.</b> {@code chk_sets_effort_scale} refuses a row carrying both scales,
   * so the pair cannot be written together; each row asserts its own column holds the value and the
   * other column is null, which is what makes a swap visible.
   *
   * <p><b>Both values sit inside 6–10</b>, the overlap of {@code chk_sets_rir}'s 0–10 and {@code
   * chk_sets_rpe}'s 6–10. A RIR of 2.5 would be more typical, but a swap would then land it in
   * {@code rpe} and {@code chk_sets_rpe} would refuse the insert — the test would red on the
   * database's constraint rather than on the mapping, and would keep passing for a swap between two
   * columns whose ranges happened to agree. Values legal in either column mean these assertions are
   * the only thing standing between a swap and a green build. Verified by swapping the two
   * {@code @Column} names on {@link ExerciseSet}: this test reds while {@code ddl-auto: validate}
   * and every entity-level assertion still pass.
   *
   * <p>Compares numerically, for the reason {@code
   * should_roundTripWeightAndDistanceExactly_when_aSetCarriesBothMeasures} does: the scale the
   * column applies is not necessarily the scale the value was written with.
   */
  @Test
  void should_writeEachEffortScaleToItsOwnColumn_when_setsAreRatedInBothScales() {
    // given: one set rated RIR 7.5 and one rated RPE 8.5 — never both on a row
    UUID userId = insertUser("effort-map@example.com");
    UUID exerciseId = insertExercise("Incline Press");
    UUID sessionId = insertSession(userId);
    UUID sessionExerciseId = insertSessionExercise(sessionId, exerciseId);

    ExerciseSet ratedInRir = new ExerciseSet();
    ratedInRir.setId(UuidV7.generate());
    ratedInRir.setSessionExerciseId(sessionExerciseId);
    ratedInRir.setSetIndex((short) 0);
    ratedInRir.setSetType(SetType.WORKING);
    ratedInRir.setRir(new BigDecimal("7.5"));

    ExerciseSet ratedInRpe = new ExerciseSet();
    ratedInRpe.setId(UuidV7.generate());
    ratedInRpe.setSessionExerciseId(sessionExerciseId);
    ratedInRpe.setSetIndex((short) 1);
    ratedInRpe.setSetType(SetType.WORKING);
    ratedInRpe.setRpe(new BigDecimal("8.5"));

    // when
    exerciseSetRepository.saveAndFlush(ratedInRir);
    exerciseSetRepository.saveAndFlush(ratedInRpe);
    entityManager.clear();

    // then: each rating is in its own column, and the other column is null on that row
    assertThat(effort("rir", ratedInRir.getId())).isEqualByComparingTo(new BigDecimal("7.5"));
    assertThat(effort("rpe", ratedInRir.getId())).isNull();
    assertThat(effort("rpe", ratedInRpe.getId())).isEqualByComparingTo(new BigDecimal("8.5"));
    assertThat(effort("rir", ratedInRpe.getId())).isNull();
  }

  private BigDecimal effort(String column, UUID setId) {
    return jdbc.queryForObject(
        "SELECT " + column + " FROM exercise_sets WHERE id = ?", BigDecimal.class, setId);
  }

  /**
   * weight_kg is numeric(6,2), distance_km is numeric(6,3): the scale the column applies is not the
   * scale the value was written with, so this compares numerically rather than by equals.
   */
  @Test
  void should_roundTripWeightAndDistanceExactly_when_aSetCarriesBothMeasures() {
    // given
    UUID userId = insertUser("sets-measures@example.com");
    UUID exerciseId = insertExercise("Farmer Carry");
    UUID sessionId = insertSession(userId);
    UUID sessionExerciseId = insertSessionExercise(sessionId, exerciseId);

    ExerciseSet set = new ExerciseSet();
    set.setId(UuidV7.generate());
    set.setSessionExerciseId(sessionExerciseId);
    set.setSetIndex((short) 1);
    set.setSetType(SetType.WORKING);
    set.setWeightKg(new BigDecimal("29.00"));
    set.setDistanceKm(new BigDecimal("1.200"));
    set.setCompleted(true);

    // when
    exerciseSetRepository.saveAndFlush(set);
    entityManager.clear();

    // then
    assertThat(
            jdbc.queryForObject(
                "SELECT weight_kg FROM exercise_sets WHERE id = ?", BigDecimal.class, set.getId()))
        .isEqualByComparingTo(new BigDecimal("29.00"));
    assertThat(
            jdbc.queryForObject(
                "SELECT distance_km FROM exercise_sets WHERE id = ?",
                BigDecimal.class,
                set.getId()))
        .isEqualByComparingTo(new BigDecimal("1.200"));
  }

  @Test
  void should_mapOrderIndexToItsOwnColumn_when_aSessionExerciseIsSaved() {
    // given
    UUID userId = insertUser("order-index@example.com");
    UUID exerciseId = insertExercise("Lat Pulldown");
    UUID sessionId = insertSession(userId);

    SessionExercise exercise = new SessionExercise();
    exercise.setId(UuidV7.generate());
    exercise.setSessionId(sessionId);
    exercise.setExerciseId(exerciseId);
    exercise.setOrderIndex((short) 4);
    exercise.setKind(SessionExerciseKind.STRENGTH);

    // when
    sessionExerciseRepository.saveAndFlush(exercise);
    entityManager.clear();

    // then
    assertThat(
            jdbc.queryForObject(
                "SELECT order_index FROM session_exercises WHERE id = ?",
                Short.class,
                exercise.getId()))
        .isEqualTo((short) 4);
  }

  /**
   * Reads all four session_exercises smallints BY NAME through jdbc, with distinct values so a
   * symmetric swap between any two surfaces as a wrong value. The values are all positive, so V25's
   * floors on target_sets, target_reps and target_rest_seconds cannot fail the insert instead — the
   * by-name read is still the only thing that catches a swap.
   */
  @Test
  void should_writeEachSmallintToItsOwnColumn_when_aSessionExerciseIsSaved() {
    // given — four distinct values
    UUID userId = insertUser("targets-map@example.com");
    UUID exerciseId = insertExercise("Front Squat");
    UUID sessionId = insertSession(userId);

    SessionExercise exercise = new SessionExercise();
    exercise.setId(UuidV7.generate());
    exercise.setSessionId(sessionId);
    exercise.setExerciseId(exerciseId);
    exercise.setKind(SessionExerciseKind.STRENGTH);
    exercise.setOrderIndex((short) 2);
    exercise.setTargetSets((short) 4);
    exercise.setTargetReps((short) 6);
    exercise.setTargetRestSeconds((short) 120);

    // when
    sessionExerciseRepository.saveAndFlush(exercise);
    entityManager.clear();

    // then
    assertThat(exerciseSmallint("order_index", exercise.getId())).isEqualTo((short) 2);
    assertThat(exerciseSmallint("target_sets", exercise.getId())).isEqualTo((short) 4);
    assertThat(exerciseSmallint("target_reps", exercise.getId())).isEqualTo((short) 6);
    assertThat(exerciseSmallint("target_rest_seconds", exercise.getId())).isEqualTo((short) 120);
  }

  @Test
  void should_readTargetSetRepsByName_when_saved() throws java.sql.SQLException {
    UUID userId = insertUser("target-set-reps@example.com");
    UUID exerciseId = insertExercise("Pyramid Press");
    UUID sessionId = insertSession(userId);
    SessionExercise exercise = new SessionExercise();
    exercise.setId(UuidV7.generate());
    exercise.setSessionId(sessionId);
    exercise.setExerciseId(exerciseId);
    exercise.setOrderIndex((short) 0);
    exercise.setKind(SessionExerciseKind.STRENGTH);
    exercise.setTargetSetReps(List.of("12", "10", "AMRAP"));

    sessionExerciseRepository.saveAndFlush(exercise);
    entityManager.clear();

    java.sql.Array stored =
        jdbc.queryForObject(
            "SELECT target_set_reps FROM session_exercises WHERE id = ?",
            java.sql.Array.class,
            exercise.getId());
    assertThat((String[]) stored.getArray()).containsExactly("12", "10", "AMRAP");
  }

  private Short exerciseSmallint(String column, UUID exerciseId) {
    return jdbc.queryForObject(
        "SELECT " + column + " FROM session_exercises WHERE id = ?", Short.class, exerciseId);
  }

  /**
   * The flag is NOT NULL with a DEFAULT of false, and Hibernate names every mapped column in the
   * INSERT, so that default is unreachable — this asserts the mapping writes the value rather than
   * relying on a column default nothing consults.
   */
  @Test
  void should_writeBodyweightToItsOwnColumn_when_aSessionExerciseIsSaved() {
    // given
    UUID userId = insertUser("bodyweight-map@example.com");
    UUID exerciseId = insertExercise("Pull-Up");
    UUID sessionId = insertSession(userId);

    SessionExercise exercise = new SessionExercise();
    exercise.setId(UuidV7.generate());
    exercise.setSessionId(sessionId);
    exercise.setExerciseId(exerciseId);
    exercise.setOrderIndex((short) 0);
    exercise.setKind(SessionExerciseKind.STRENGTH);
    exercise.setBodyweight(true);

    // when
    sessionExerciseRepository.saveAndFlush(exercise);
    entityManager.clear();

    // then
    Boolean stored =
        jdbc.queryForObject(
            "SELECT is_bodyweight FROM session_exercises WHERE id = ?",
            Boolean.class,
            exercise.getId());
    assertThat(stored).isTrue();
  }

  @Test
  void should_mapPerceivedEffortToItsOwnColumn_when_aSessionIsSaved() {
    // given — chk_sessions_effort requires 1..10
    UUID userId = insertUser("perceived-effort@example.com");
    WorkoutSession session = new WorkoutSession();
    session.setId(UuidV7.generate());
    session.setUserId(userId);
    session.setPerformedOn(LocalDate.parse("2026-08-15"));
    session.setStatus(SessionStatus.DRAFT);
    session.setPerceivedEffort((short) 7);

    // when
    workoutSessionRepository.saveAndFlush(session);
    entityManager.clear();

    // then
    assertThat(
            jdbc.queryForObject(
                "SELECT perceived_effort FROM workout_sessions WHERE id = ?",
                Short.class,
                session.getId()))
        .isEqualTo((short) 7);
  }
}
