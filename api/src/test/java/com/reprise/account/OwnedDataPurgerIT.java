package com.reprise.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;

@Transactional
class OwnedDataPurgerIT extends AbstractIntegrationTest {

  @Autowired private JdbcTemplate jdbc;

  // Every row this class seeds is removed on both sides, as the rest of the suite does: a later IT
  // that clears exercises would otherwise trip over another user's routine or session left here.
  @BeforeEach
  @AfterEach
  void cleanUp() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Autowired private Clock clock;
  @Autowired private PlatformTransactionManager transactionManager;
  @Autowired private List<AccountPurger> purgers;

  @Test
  void should_keepForeignSharerRoutine_when_recipientIsPurged() {
    // Given two users have live and tombstoned data, shares in both directions, and a copied
    // routine.
    Fixture rows = seedRows();

    // When the first six purge stages run in one transaction.
    purgeThroughPlace(rows.userA());

    // Then every A-owned row is gone, including tombstones and incoming shares.
    assertThat(count("routines", "owner_id", rows.userA())).isZero();
    assertThat(count("routine_exercises", "routine_id", rows.routineA())).isZero();
    assertThat(count("routine_shares", "routine_id", rows.routineA())).isZero();
    assertThat(count("routine_shares", "shared_by_user_id", rows.userA())).isZero();
    assertThat(count("routine_shares", "shared_with_user_id", rows.userA())).isZero();
    assertThat(count("body_measurements", "user_id", rows.userA())).isZero();
    assertThat(count("exercises", "owner_id", rows.userA())).isZero();
    assertThat(count("places", "owner_id", rows.userA())).isZero();

    // Then B's rows and account remain, while only the copied routine's origin pointer is cleared.
    assertThat(count("users", "id", rows.userB())).isOne();
    assertThat(count("routines", "owner_id", rows.userB())).isOne();
    assertThat(count("routine_exercises", "routine_id", rows.routineB())).isOne();
    assertThat(count("routine_shares", "shared_by_user_id", rows.userB())).isZero();
    assertThat(count("body_measurements", "user_id", rows.userB())).isOne();
    assertThat(count("exercises", "owner_id", rows.userB())).isOne();
    assertThat(count("places", "owner_id", rows.userB())).isOne();
    assertThat(originRoutineId(rows.routineB())).isNull();
  }

  @Test
  void should_clearForeignPlacePointers_when_anotherUsersRowsReferenceThePurgedPlaces() {
    // Given B's routine and session refer to A's place, while two other rows use B's place.
    UUID userA = insertUser();
    UUID userB = insertUser();
    UUID placeA = insertPlace(userA, false);
    UUID placeB = insertPlace(userB, false);
    UUID foreignRoutine = insertRoutine(userB, placeA, null, false);
    UUID ownRoutine = insertRoutine(userB, placeB, null, false);
    UUID foreignSession = insertSession(userB, placeA);
    UUID ownSession = insertSession(userB, placeB);

    // When the ordered purgers remove A in one transaction.
    purgeThroughPlace(userA);

    // Then B's rows survive; only foreign place pointers are cleared.
    assertThat(count("places", "id", placeA)).isZero();
    assertThat(count("routines", "id", foreignRoutine)).isOne();
    assertThat(count("workout_sessions", "id", foreignSession)).isOne();
    assertThat(placeId("routines", foreignRoutine)).isNull();
    assertThat(placeId("workout_sessions", foreignSession)).isNull();
    assertThat(placeId("routines", ownRoutine)).isEqualTo(placeB);
    assertThat(placeId("workout_sessions", ownSession)).isEqualTo(placeB);
  }

  @Test
  void should_keepCatalogueExercise_when_ownerIsPurged() {
    // Given A and B each own a custom exercise, and a catalogue exercise has no owner.
    Fixture rows = seedRows();

    // When A is purged.
    purgeThroughPlace(rows.userA());

    // Then the catalogue and B's exercise survive, including their original identifiers.
    assertThat(count("exercises", "id", rows.catalogueExercise())).isOne();
    assertThat(count("exercises", "id", rows.exerciseB())).isOne();
    assertThat(count("exercises", "owner_id", rows.userA())).isZero();
  }

  private void purgeThroughPlace(UUID userId) {
    TransactionTemplate transactions = new TransactionTemplate(transactionManager);
    transactions.executeWithoutResult(
        tx ->
            purgers.stream()
                .filter(purger -> purger.order() <= 6)
                .sorted(Comparator.comparingInt(AccountPurger::order))
                .forEach(purger -> purger.purgeUser(userId)));
  }

  private Fixture seedRows() {
    UUID userA = insertUser();
    UUID userB = insertUser();
    UUID placeA = insertPlace(userA, false);
    insertPlace(userA, true);
    insertPlace(userB, false);
    UUID exerciseA = insertExercise(userA, false);
    insertExercise(userA, true);
    UUID exerciseB = insertExercise(userB, false);
    UUID catalogue = insertExercise(null, false);
    UUID routineA = insertRoutine(userA, placeA, null, false);
    insertRoutine(userA, placeA, null, true);
    UUID routineB = insertRoutine(userB, null, routineA, false);
    insertRoutineExercise(routineA, exerciseA, false);
    insertRoutineExercise(routineA, exerciseA, true);
    insertRoutineExercise(routineB, exerciseB, false);
    insertShare(routineA, userA, userB);
    insertShare(routineB, userB, userA);
    insertShare(routineA, userB, userB);
    insertMeasurement(userA, LocalDate.of(2024, 1, 1), false);
    insertMeasurement(userA, LocalDate.of(2024, 1, 2), true);
    insertMeasurement(userB, LocalDate.of(2024, 1, 1), false);
    return new Fixture(userA, userB, routineA, routineB, exerciseB, catalogue);
  }

  private UUID insertUser() {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        uniqueEmail("purge"),
        "$2a$12$notarealhash",
        "Purge Fixture");
    return id;
  }

  private UUID insertPlace(UUID ownerId, boolean deleted) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO places (id, owner_id, name, deleted_at) VALUES (?, ?, ?, ?)",
        id,
        ownerId,
        "Purge Place",
        deletedAt(deleted));
    return id;
  }

  private UUID insertExercise(UUID ownerId, boolean deleted) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO exercises (id, owner_id, name, name_normalized, source, deleted_at) "
            + "VALUES (?, ?, ?, ?, ?, ?)",
        id,
        ownerId,
        "Purge Exercise",
        "purge exercise",
        ownerId == null ? "FREE_EXERCISE_DB" : "USER",
        deletedAt(deleted));
    return id;
  }

  private UUID insertRoutine(UUID ownerId, UUID placeId, UUID originId, boolean deleted) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO routines (id, owner_id, name, place_id, origin_routine_id, deleted_at) "
            + "VALUES (?, ?, ?, ?, ?, ?)",
        id,
        ownerId,
        "Purge Routine",
        placeId,
        originId,
        deletedAt(deleted));
    return id;
  }

  private UUID insertSession(UUID userId, UUID placeId) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO workout_sessions (id, user_id, performed_on, status, place_id) "
            + "VALUES (?, ?, ?, 'DRAFT', ?)",
        id,
        userId,
        LocalDate.of(2026, 9, 1),
        placeId);
    return id;
  }

  private UUID placeId(String table, UUID id) {
    return jdbc.queryForObject("SELECT place_id FROM " + table + " WHERE id = ?", UUID.class, id);
  }

  private void insertRoutineExercise(UUID routineId, UUID exerciseId, boolean deleted) {
    jdbc.update(
        "INSERT INTO routine_exercises "
            + "(id, routine_id, exercise_id, order_index, deleted_at) VALUES (?, ?, ?, ?, ?)",
        UuidV7.generate(),
        routineId,
        exerciseId,
        deleted ? 2 : 1,
        deletedAt(deleted));
  }

  private void insertShare(UUID routineId, UUID sender, UUID recipient) {
    jdbc.update(
        "INSERT INTO routine_shares (id, routine_id, shared_by_user_id, "
            + "shared_with_user_id, status) VALUES (?, ?, ?, ?, 'PENDING')",
        UuidV7.generate(),
        routineId,
        sender,
        recipient);
  }

  private void insertMeasurement(UUID userId, LocalDate date, boolean deleted) {
    jdbc.update(
        "INSERT INTO body_measurements (id, user_id, measured_on, deleted_at) VALUES (?, ?, ?, ?)",
        UuidV7.generate(),
        userId,
        date,
        deletedAt(deleted));
  }

  private Timestamp deletedAt(boolean deleted) {
    return deleted ? Timestamp.from(clock.instant()) : null;
  }

  private int count(String table, String column, UUID id) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM " + table + " WHERE " + column + " = ?", Integer.class, id);
  }

  private UUID originRoutineId(UUID routineId) {
    return jdbc.queryForObject(
        "SELECT origin_routine_id FROM routines WHERE id = ?", UUID.class, routineId);
  }

  private record Fixture(
      UUID userA,
      UUID userB,
      UUID routineA,
      UUID routineB,
      UUID exerciseB,
      UUID catalogueExercise) {}
}
