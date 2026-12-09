package com.reprise.place;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.reprise.common.util.UuidV7;

/**
 * {@code PlaceBackfillIT} (in this same package) asserts against a database that is already at
 * {@code V16} by the time any {@code @Test} method runs, because it shares the suite's one
 * long-lived {@code PostgreSQLContainer}: Flyway migrates that container during {@code
 * ApplicationContext} startup, which completes before any test-inserted row can exist. Every row
 * such a test can create therefore arrives strictly after {@code V16}'s one-time backfill already
 * ran — so a test built that way can prove {@code place_id} is null on a fresh row, but it cannot
 * tell "the backfill correctly skipped this row" apart from "nothing ever wrote {@code place_id} at
 * all". Deleting {@code V16}'s three backfill statements entirely would not fail such a test.
 *
 * <p>This class exists to close that gap by not inheriting the already-migrated shared context. It
 * starts its own, disposable {@link PostgreSQLContainer} and drives {@link Flyway} directly:
 * migrate to {@code V15}, insert rows in the shape {@code V15} actually had them (two users, so the
 * owner-scoping predicate in each {@code UPDATE} has a cross-owner row to mis-link if it is ever
 * dropped; three routines for the first user each carrying one of the three legal {@code place}
 * values, plus a second user's own {@code 'GYM'} routine; one session carrying a legal value and
 * one carrying a value outside all three — legal there, since {@code workout_sessions.place} never
 * had a CHECK), migrate the same database the rest of the way to {@code V16}, and only then assert.
 * Every row this test inserts genuinely predates {@code V16}, so the assertions below are the ones
 * that would fail if the backfill statements were deleted, or if either {@code UPDATE}'s owner
 * predicate were dropped — both proved by removing them, see the task report.
 */
@Testcontainers
class PlaceBackfillMigrationIT {

  private static final String MIGRATION_LOCATION = "classpath:db/migration";

  @Container
  private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18-alpine");

  @Test
  void should_backfillPlaceIdsAndDropTheCheck_when_v16MigratesOverV15ShapedData()
      throws SQLException {
    migrateTo(MigrationVersion.fromVersion("15"));

    UUID ownerId;
    UUID gymRoutineId;
    UUID homeRoutineId;
    UUID outdoorRoutineId;
    UUID gymSessionId;
    UUID junkSessionId;
    UUID secondOwnerId;
    UUID secondOwnerGymRoutineId;
    try (Connection connection = connect()) {
      ownerId = insertUser(connection);
      gymRoutineId = insertRoutineWithPlace(connection, ownerId, "GYM");
      homeRoutineId = insertRoutineWithPlace(connection, ownerId, "HOME");
      outdoorRoutineId = insertRoutineWithPlace(connection, ownerId, "OUTDOOR");
      gymSessionId = insertSessionWithPlace(connection, ownerId, "GYM");
      junkSessionId = insertSessionWithPlace(connection, ownerId, "VELODROME");

      // A second owner, so the UPDATEs' owner-scoping predicate has a cross-owner row to
      // mis-link if it is ever dropped: with one owner there is no wrong place to point at.
      secondOwnerId = insertUser(connection);
      secondOwnerGymRoutineId = insertRoutineWithPlace(connection, secondOwnerId, "GYM");
    }

    migrateTo(MigrationVersion.LATEST);

    try (Connection connection = connect()) {
      // then: exactly three places, named to match what initcap(lower(...)) produces from the
      // three legal enum values
      assertThat(placeCount(connection, ownerId)).isEqualTo(3);
      UUID gymPlaceId = placeIdNamed(connection, ownerId, "Gym");
      UUID homePlaceId = placeIdNamed(connection, ownerId, "Home");
      UUID outdoorPlaceId = placeIdNamed(connection, ownerId, "Outdoor");

      // and: each pre-existing routine's place_id now points at the matching place
      assertThat(routinePlaceId(connection, gymRoutineId)).isEqualTo(gymPlaceId);
      assertThat(routinePlaceId(connection, homeRoutineId)).isEqualTo(homePlaceId);
      assertThat(routinePlaceId(connection, outdoorRoutineId)).isEqualTo(outdoorPlaceId);

      // and: the session carrying a legal value backfills the same way routines do
      assertThat(sessionPlaceId(connection, gymSessionId)).isEqualTo(gymPlaceId);

      // and: the session carrying a value outside the three keeps its varchar and gets no
      // place_id — the recovery path a bad backfill relies on, not a bug
      assertThat(sessionPlaceId(connection, junkSessionId)).isNull();
      assertThat(sessionRawPlace(connection, junkSessionId)).isEqualTo("VELODROME");

      // and: the second owner gets its own three places, and its GYM routine resolves to ITS
      // OWN Gym place — not the first owner's, which is what an owner_id-less UPDATE would risk
      assertThat(placeCount(connection, secondOwnerId)).isEqualTo(3);
      UUID secondOwnerGymPlaceId = placeIdNamed(connection, secondOwnerId, "Gym");
      assertThat(secondOwnerGymPlaceId).isNotEqualTo(gymPlaceId);
      assertThat(routinePlaceId(connection, secondOwnerGymRoutineId))
          .isEqualTo(secondOwnerGymPlaceId);

      // and: the CHECK that would refuse a renamed place's new name in routines.place is gone
      assertThat(routinesPlaceCheckExists(connection)).isFalse();
    }
  }

  private void migrateTo(MigrationVersion version) {
    Flyway.configure()
        .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
        .locations(MIGRATION_LOCATION)
        .target(version)
        .load()
        .migrate();
  }

  private Connection connect() throws SQLException {
    return DriverManager.getConnection(
        POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
  }

  private UUID insertUser(Connection connection) throws SQLException {
    UUID id = UuidV7.generate();
    try (PreparedStatement statement =
        connection.prepareStatement(
            "INSERT INTO users (id, email, password_hash, display_name) "
                + "VALUES (?, ?::citext, ?, ?)")) {
      statement.setObject(1, id);
      statement.setString(2, id + "@example.com");
      statement.setString(3, "$2a$12$notarealhash");
      statement.setString(4, "Migration Backfill Probe");
      statement.executeUpdate();
    }
    return id;
  }

  private UUID insertRoutineWithPlace(Connection connection, UUID ownerId, String place)
      throws SQLException {
    UUID id = UuidV7.generate();
    try (PreparedStatement statement =
        connection.prepareStatement(
            "INSERT INTO routines (id, owner_id, name, place) VALUES (?, ?, ?, ?)")) {
      statement.setObject(1, id);
      statement.setObject(2, ownerId);
      statement.setString(3, "Backfill Probe " + place);
      statement.setString(4, place);
      statement.executeUpdate();
    }
    return id;
  }

  private UUID insertSessionWithPlace(Connection connection, UUID ownerId, String place)
      throws SQLException {
    UUID id = UuidV7.generate();
    try (PreparedStatement statement =
        connection.prepareStatement(
            "INSERT INTO workout_sessions (id, user_id, performed_on, place) "
                + "VALUES (?, ?, ?, ?)")) {
      statement.setObject(1, id);
      statement.setObject(2, ownerId);
      statement.setObject(3, LocalDate.of(2026, 3, 14));
      statement.setString(4, place);
      statement.executeUpdate();
    }
    return id;
  }

  private Integer placeCount(Connection connection, UUID ownerId) throws SQLException {
    try (PreparedStatement statement =
        connection.prepareStatement(
            "SELECT count(*) FROM places WHERE owner_id = ? AND is_archived = false")) {
      statement.setObject(1, ownerId);
      try (ResultSet resultSet = statement.executeQuery()) {
        resultSet.next();
        return resultSet.getInt(1);
      }
    }
  }

  private UUID placeIdNamed(Connection connection, UUID ownerId, String name) throws SQLException {
    try (PreparedStatement statement =
        connection.prepareStatement("SELECT id FROM places WHERE owner_id = ? AND name = ?")) {
      statement.setObject(1, ownerId);
      statement.setString(2, name);
      try (ResultSet resultSet = statement.executeQuery()) {
        resultSet.next();
        return (UUID) resultSet.getObject(1);
      }
    }
  }

  private UUID routinePlaceId(Connection connection, UUID routineId) throws SQLException {
    return uuidColumn(connection, "SELECT place_id FROM routines WHERE id = ?", routineId);
  }

  private UUID sessionPlaceId(Connection connection, UUID sessionId) throws SQLException {
    return uuidColumn(connection, "SELECT place_id FROM workout_sessions WHERE id = ?", sessionId);
  }

  private UUID uuidColumn(Connection connection, String sql, UUID id) throws SQLException {
    try (PreparedStatement statement = connection.prepareStatement(sql)) {
      statement.setObject(1, id);
      try (ResultSet resultSet = statement.executeQuery()) {
        resultSet.next();
        return (UUID) resultSet.getObject(1);
      }
    }
  }

  private String sessionRawPlace(Connection connection, UUID sessionId) throws SQLException {
    try (PreparedStatement statement =
        connection.prepareStatement("SELECT place FROM workout_sessions WHERE id = ?")) {
      statement.setObject(1, sessionId);
      try (ResultSet resultSet = statement.executeQuery()) {
        resultSet.next();
        return resultSet.getString(1);
      }
    }
  }

  private boolean routinesPlaceCheckExists(Connection connection) throws SQLException {
    try (PreparedStatement statement =
        connection.prepareStatement(
            "SELECT count(*) FROM pg_constraint WHERE conname = 'chk_routines_place'")) {
      try (ResultSet resultSet = statement.executeQuery()) {
        resultSet.next();
        return resultSet.getInt(1) > 0;
      }
    }
  }
}
