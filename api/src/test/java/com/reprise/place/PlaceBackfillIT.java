package com.reprise.place;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;

/**
 * The one assertion here that genuinely belongs against the suite's shared, already-migrated
 * container: {@code chk_routines_place}'s removal, which needs no row that predates {@code V16} —
 * only a row inserted normally and then updated. {@link PlaceBackfillMigrationIT}, in this same
 * package, covers the backfill itself (the {@code INSERT}/{@code UPDATE} statements V16 runs once
 * against pre-existing data), because that needs a database driven through Flyway one migration at
 * a time — a row this suite's shared container inserts always arrives after V16 already ran, so a
 * test built against it cannot tell "the backfill ran correctly" apart from "nothing ever wrote
 * place_id at all". See that class's javadoc for the full reasoning.
 */
class PlaceBackfillIT extends AbstractIntegrationTest {

  @Autowired private JdbcTemplate jdbc;

  /**
   * {@code chk_routines_place} constrains {@code routines.place} (the legacy varchar), not {@code
   * places.name} — a place's row is never subject to it, renamed or not. What the constraint would
   * actually refuse is the downstream effect of a rename: once "Gym" becomes "Iron Vault", any
   * write of that new name into {@code routines.place} (kept for legacy readers during the
   * transition this table exists for) is a value outside {@code 'GYM','HOME','OUTDOOR'}, which the
   * old CHECK would reject outright. That write is what this test drives directly, rather than
   * updating {@code places.name} — a column that never had a CHECK on it and so cannot demonstrate
   * one being dropped.
   */
  @Test
  void should_allowRenamingASeededPlace_when_theCheckConstraintIsGone() {
    // given: chk_routines_place would refuse this, and refusing it is the whole feature failing
    UUID ownerId = insertUser();
    UUID routineId = insertRoutineWithRawPlace(ownerId, "GYM");

    try {
      // when / then: no exception
      jdbc.update("UPDATE routines SET place = 'IRON VAULT' WHERE id = ?", routineId);
      String renamed =
          jdbc.queryForObject("SELECT place FROM routines WHERE id = ?", String.class, routineId);
      assertThat(renamed).isEqualTo("IRON VAULT");
    } finally {
      // This class is not @Transactional, so this row would otherwise outlive the test in the
      // suite's shared container. As of the Task 8 cutover, Routine no longer maps this column at
      // all — place_id is a separate UUID field, and the legacy varchar is write-abandoned — so
      // there is no enum-parse risk left for a later test to hit. The row is still cleaned up
      // because leaving a stray 'IRON VAULT' routine in the shared container is its own hazard for
      // any test that counts rows or lists a user's routines.
      jdbc.update("DELETE FROM routines WHERE id = ?", routineId);
    }
  }

  // Follows the convention every other *MappingIT / *RootTouchedIT in this suite uses: a private
  // insertUser(email) helper paired with AbstractIntegrationTest#uniqueEmail, because this class is
  // not @Transactional and its rows outlive the test in the shared Testcontainers instance.
  private UUID insertUser() {
    return insertUser(uniqueEmail("place-backfill"));
  }

  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Place Backfill Probe");
    return id;
  }

  private UUID insertRoutineWithRawPlace(UUID ownerId, String place) {
    UUID routineId = UuidV7.generate();
    jdbc.update(
        "INSERT INTO routines (id, owner_id, name, place) VALUES (?, ?, ?, ?)",
        routineId,
        ownerId,
        "Backfill Probe Routine",
        place);
    return routineId;
  }
}
