package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.sql.Savepoint;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;

/**
 * {@code V25__add_non_negative_checks.sql}, proved from both sides. The twelve constraints exist,
 * validated and single-column, on the database Flyway actually migrated; each one refuses a
 * negative and accepts zero and null; and the real script, run against a database whose old rows
 * violate some of them, finishes, warns and leaves those constraints enforcing but unvalidated.
 *
 * <p>Not {@code @Transactional}: every rejection needs a transaction of its own, because a
 * PostgreSQL transaction that met a constraint violation is aborted and would poison the next
 * assertion. The rows this class seeds are removed by truncating {@code users} before and after
 * each test, as every seeding IT in this suite does.
 *
 * <p>The dirty-data case runs the production resource, intact, over one JDBC connection inside an
 * isolated schema and rolls back. The script is executed with {@link Statement#execute} rather than
 * Spring's {@code ScriptUtils}, which would split the dollar-quoted {@code DO} body on its inner
 * semicolons. Nothing in {@code public} or in Flyway's history is touched.
 */
class NumericBoundsMigrationIT extends AbstractIntegrationTest {

  private static final String SCRIPT = "db/migration/V25__add_non_negative_checks.sql";

  /** Constraint name, table, column. Immutable and exhaustive: the twelve the migration adds. */
  private static final List<Check> CHECKS =
      List.of(
          new Check("chk_sessions_duration", "workout_sessions", "duration_seconds"),
          new Check("chk_sets_reps", "exercise_sets", "reps"),
          new Check("chk_sets_duration", "exercise_sets", "duration_seconds"),
          new Check("chk_sets_distance", "exercise_sets", "distance_km"),
          new Check("chk_sets_rpm", "exercise_sets", "rpm"),
          new Check("chk_sets_rest", "exercise_sets", "rest_seconds"),
          new Check("chk_session_exercises_target_sets", "session_exercises", "target_sets"),
          new Check("chk_session_exercises_target_reps", "session_exercises", "target_reps"),
          new Check(
              "chk_session_exercises_target_duration",
              "session_exercises",
              "target_duration_seconds"),
          new Check(
              "chk_session_exercises_target_rest", "session_exercises", "target_rest_seconds"),
          new Check("chk_routine_exercises_target_sets", "routine_exercises", "target_sets"),
          new Check(
              "chk_routine_exercises_target_rest", "routine_exercises", "target_rest_seconds"));

  private record Check(String name, String table, String column) {}

  @Autowired private JdbcTemplate jdbc;
  @Autowired private DataSource dataSource;
  @Autowired private PlatformTransactionManager transactionManager;

  @BeforeEach
  void truncateUsersBefore() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @AfterEach
  void truncateUsersAfter() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  static Stream<Arguments> checks() {
    return CHECKS.stream().map(check -> Arguments.of(check.name(), check.table(), check.column()));
  }

  @Test
  void should_haveTwelveValidatedSingleColumnChecks_when_flywayHasMigrated() {
    // Given: the shared database, migrated by Flyway at context startup

    // When: the twelve names are read back from the catalogue, with the columns each one covers
    Map<String, String> tableOf = new TreeMap<>();
    Map<String, List<String>> columnsOf = new TreeMap<>();
    Map<String, Boolean> validatedOf = new TreeMap<>();
    Map<String, String> typeOf = new TreeMap<>();
    jdbc.query(
        "SELECT c.conname, t.relname, a.attname, c.convalidated, c.contype::text"
            + " FROM pg_constraint c"
            + " JOIN pg_class t ON t.oid = c.conrelid"
            + " JOIN pg_namespace n ON n.oid = t.relnamespace"
            + " JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = ANY (c.conkey)"
            + " WHERE n.nspname = 'public' AND c.conname IN ("
            + quotedNames()
            + ")",
        rs -> {
          String name = rs.getString(1);
          tableOf.put(name, rs.getString(2));
          columnsOf.computeIfAbsent(name, key -> new ArrayList<>()).add(rs.getString(3));
          validatedOf.put(name, rs.getBoolean(4));
          typeOf.put(name, rs.getString(5));
        });

    // Then: exactly twelve, each a CHECK on one table and one column, all validated
    assertThat(tableOf).hasSize(12);
    for (Check check : CHECKS) {
      assertThat(typeOf.get(check.name())).as(check.name()).isEqualTo("c");
      assertThat(tableOf.get(check.name())).as(check.name()).isEqualTo(check.table());
      assertThat(columnsOf.get(check.name())).as(check.name()).containsExactly(check.column());
      assertThat(validatedOf.get(check.name())).as(check.name()).isTrue();
    }
  }

  @ParameterizedTest(name = "{0} refuses a negative in {1}.{2}")
  @MethodSource("checks")
  void should_refuseTheRow_when_theColumnIsNegative(String name, String table, String column) {
    // Given: the minimal parents, and a negative for this column with every other floor column null
    Parents parents = seedParents();
    Object negative = "distance_km".equals(column) ? new BigDecimal("-0.001") : Integer.valueOf(-1);

    // When / Then: the database itself names the constraint, whatever the DTO layer would say
    assertThatThrownBy(() -> inTransaction(() -> insert(parents, table, column, negative)))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasMessageContaining(name);
  }

  @ParameterizedTest(name = "{0} accepts zero and null in {1}.{2}")
  @MethodSource("checks")
  void should_acceptZeroAndNull_when_theColumnIsAtItsFloor(
      String name, String table, String column) {
    // Given: the minimal parents
    Parents parents = seedParents();
    Object zero = "distance_km".equals(column) ? new BigDecimal("0.000") : Integer.valueOf(0);

    // When: one row carries zero and another carries null
    UUID zeroId = inTransactionReturning(() -> insert(parents, table, column, zero));
    UUID nullId = inTransactionReturning(() -> insert(parents, table, column, null));

    // Then: both are stored and read back by column name
    BigDecimal stored =
        jdbc.queryForObject(
            "SELECT " + column + " FROM " + table + " WHERE id = ?", BigDecimal.class, zeroId);
    assertThat(stored).as(name).isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(
            jdbc.queryForObject(
                "SELECT " + column + " IS NULL FROM " + table + " WHERE id = ?",
                Boolean.class,
                nullId))
        .as(name)
        .isTrue();
  }

  @Test
  void should_acceptANegativeWeight_when_theMovementIsAssisted() {
    // Given: the minimal parents; weight is deliberately signed, an assisted movement is negative
    Parents parents = seedParents();

    // When / Then: no CHECK refuses -20 on weight_kg
    assertThatNoException()
        .isThrownBy(
            () ->
                inTransaction(
                    () -> insert(parents, "exercise_sets", "weight_kg", new BigDecimal("-20.00"))));
    assertThat(
            jdbc.queryForObject(
                "SELECT weight_kg FROM exercise_sets WHERE session_exercise_id = ?",
                BigDecimal.class,
                parents.sessionExerciseId()))
        .isEqualByComparingTo("-20");
  }

  @Test
  void should_completeAndWarnWithoutRewriting_when_oldRowsViolateSomeChecks() throws Exception {
    // Given: isolated tables expose the exact columns referenced by the real V25 script
    String sql = new ClassPathResource(SCRIPT).getContentAsString(StandardCharsets.UTF_8);
    try (Connection connection = dataSource.getConnection()) {
      connection.setAutoCommit(false);
      try (Statement statement = connection.createStatement()) {
        createProbeTables(statement);
        statement.execute(
            "INSERT INTO workout_sessions(duration_seconds, deleted_at) "
                + "VALUES (-1, TIMESTAMPTZ '2026-09-01 00:00:00+00')");
        statement.execute("INSERT INTO exercise_sets(reps) VALUES (-1), (-2)");

        // When: run the exact production resource, not a recreated CHECK
        statement.execute(sql);

        // Then: inspect every emitted server warning BEFORE executing another statement
        List<String> warnings = collectWarnings(statement);
        assertThat(warnings)
            .anyMatch(w -> w.contains("chk_sessions_duration") && w.contains(": 1 violating"));
        assertThat(warnings)
            .anyMatch(w -> w.contains("chk_sets_reps") && w.contains(": 2 violating"));
        assertThat(warnings).hasSize(2);
        Map<String, Boolean> validation = validationInProbeSchema(statement);
        assertThat(validation).hasSize(12);
        assertThat(validation.get("chk_sessions_duration")).isFalse();
        assertThat(validation.get("chk_sets_reps")).isFalse();
        assertThat(validation.entrySet())
            .filteredOn(
                e -> !List.of("chk_sessions_duration", "chk_sets_reps").contains(e.getKey()))
            .allSatisfy(e -> assertThat(e.getValue()).isTrue());
        try (ResultSet result =
            statement.executeQuery("SELECT duration_seconds FROM workout_sessions")) {
          assertThat(result.next()).isTrue();
          assertThat(result.getInt(1)).isEqualTo(-1);
        }
        assertOldRowStaysRefusedUntilCorrected(connection, statement);
      } finally {
        connection.rollback(); // removes schema, restores search_path, leaves public/Flyway alone
        connection.setAutoCommit(true);
      }
    }
  }

  @Test
  void should_countANegativeFraction_when_distanceIsOnlyMinusOneThousandth() throws Exception {
    // Given: one old set whose distance is -0.001, which an integer cast would round to zero
    String sql = new ClassPathResource(SCRIPT).getContentAsString(StandardCharsets.UTF_8);
    try (Connection connection = dataSource.getConnection()) {
      connection.setAutoCommit(false);
      try (Statement statement = connection.createStatement()) {
        createProbeTables(statement);
        statement.execute("INSERT INTO exercise_sets(distance_km) VALUES (-0.001)");

        // When
        statement.execute(sql);

        // Then: the dynamic count saw it, so the constraint warns and stays unvalidated
        assertThat(collectWarnings(statement))
            .anyMatch(w -> w.contains("chk_sets_distance") && w.contains(": 1 violating"));
        assertThat(collectWarnings(statement)).hasSize(1);
        Map<String, Boolean> validation = validationInProbeSchema(statement);
        assertThat(validation.get("chk_sets_distance")).isFalse();
        assertThat(validation.entrySet())
            .filteredOn(e -> !"chk_sets_distance".equals(e.getKey()))
            .allSatisfy(e -> assertThat(e.getValue()).isTrue());
      } finally {
        connection.rollback();
        connection.setAutoCommit(true);
      }
    }
  }

  private static String quotedNames() {
    return CHECKS.stream().map(check -> "'" + check.name() + "'").collect(Collectors.joining(", "));
  }

  private static void createProbeTables(Statement statement) throws SQLException {
    statement.execute("CREATE SCHEMA numeric_bounds_probe");
    statement.execute("SET LOCAL search_path TO numeric_bounds_probe");
    statement.execute(
        "CREATE TABLE workout_sessions (duration_seconds integer, deleted_at timestamptz)");
    statement.execute(
        "CREATE TABLE exercise_sets (reps smallint, duration_seconds integer, "
            + "distance_km numeric(6,3), rpm smallint, rest_seconds smallint, "
            + "deleted_at timestamptz)");
    statement.execute(
        "CREATE TABLE session_exercises (target_sets smallint, target_reps smallint, "
            + "target_duration_seconds integer, target_rest_seconds smallint, "
            + "deleted_at timestamptz)");
    statement.execute(
        "CREATE TABLE routine_exercises (target_sets smallint, target_rest_seconds smallint, "
            + "deleted_at timestamptz)");
  }

  private static List<String> collectWarnings(Statement statement) throws SQLException {
    List<String> warnings = new ArrayList<>();
    for (SQLWarning warning = statement.getWarnings();
        warning != null;
        warning = warning.getNextWarning()) {
      warnings.add(warning.getMessage());
    }
    return warnings;
  }

  private static Map<String, Boolean> validationInProbeSchema(Statement statement)
      throws SQLException {
    Map<String, Boolean> validation = new TreeMap<>();
    try (ResultSet result =
        statement.executeQuery(
            "SELECT conname, convalidated FROM pg_constraint "
                + "WHERE connamespace = 'numeric_bounds_probe'::regnamespace ORDER BY conname")) {
      while (result.next()) {
        validation.put(result.getString(1), result.getBoolean(2));
      }
    }
    return validation;
  }

  /** A NOT VALID CHECK still refuses the write until the old row is corrected in the same write. */
  private static void assertOldRowStaysRefusedUntilCorrected(
      Connection connection, Statement statement) throws SQLException {
    Savepoint savepoint = connection.setSavepoint();
    assertThatThrownBy(
            () ->
                statement.executeUpdate(
                    "UPDATE workout_sessions SET deleted_at = TIMESTAMPTZ '2026-09-30 00:00:00+00'"))
        .isInstanceOf(SQLException.class)
        .hasMessageContaining("chk_sessions_duration");
    connection.rollback(savepoint);
    assertThat(
            statement.executeUpdate(
                "UPDATE workout_sessions SET duration_seconds = 0, "
                    + "deleted_at = TIMESTAMPTZ '2026-09-30 00:00:00+00'"))
        .isEqualTo(1);
  }

  private record Parents(
      UUID userId, UUID exerciseId, UUID sessionId, UUID sessionExerciseId, UUID routineId) {}

  /** A user with a session, a session exercise and a routine: the parents every table needs. */
  private Parents seedParents() {
    UUID userId = fixture.user().id();
    UUID exerciseId = fixture.exercise("Bounds Probe " + UuidV7.generate());
    UUID sessionId = fixture.session(userId, LocalDate.parse("2026-09-30")).id();
    UUID sessionExerciseId = UuidV7.generate();
    jdbc.update(
        "INSERT INTO session_exercises (id, session_id, exercise_id, order_index, kind)"
            + " VALUES (?, ?, ?, ?, 'STRENGTH')",
        sessionExerciseId,
        sessionId,
        exerciseId,
        (short) 0);
    UUID routineId = fixture.routine(userId, "Bounds Probe");
    return new Parents(userId, exerciseId, sessionId, sessionExerciseId, routineId);
  }

  /** Inserts one row into {@code table} with only {@code column} set beyond the required ones. */
  private UUID insert(Parents parents, String table, String column, Object value) {
    UUID id = UuidV7.generate();
    switch (table) {
      case "workout_sessions" ->
          jdbc.update(
              "INSERT INTO workout_sessions (id, user_id, performed_on, "
                  + column
                  + ") VALUES (?, ?, DATE '2026-09-30', ?)",
              id,
              parents.userId(),
              value);
      case "exercise_sets" ->
          jdbc.update(
              "INSERT INTO exercise_sets (id, session_exercise_id, set_index, set_type, "
                  + column
                  + ") VALUES (?, ?, 0, 'WORKING', ?)",
              id,
              parents.sessionExerciseId(),
              value);
      case "session_exercises" ->
          jdbc.update(
              "INSERT INTO session_exercises (id, session_id, exercise_id, order_index, kind, "
                  + column
                  + ") VALUES (?, ?, ?, 1, 'STRENGTH', ?)",
              id,
              parents.sessionId(),
              parents.exerciseId(),
              value);
      case "routine_exercises" ->
          jdbc.update(
              "INSERT INTO routine_exercises (id, routine_id, exercise_id, order_index, "
                  + column
                  + ") VALUES (?, ?, ?, 0, ?)",
              id,
              parents.routineId(),
              parents.exerciseId(),
              value);
      default -> throw new IllegalArgumentException(table);
    }
    return id;
  }

  private void inTransaction(Runnable work) {
    new TransactionTemplate(transactionManager).executeWithoutResult(status -> work.run());
  }

  private <T> T inTransactionReturning(Supplier<T> work) {
    return new TransactionTemplate(transactionManager).execute(status -> work.get());
  }
}
