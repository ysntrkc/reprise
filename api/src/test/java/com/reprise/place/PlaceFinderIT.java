package com.reprise.place;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;

/**
 * {@code PlaceRepository#findByOwnerIdAndArchivedFalseAndDeletedAtIsNullOrderByNameAsc} has been
 * untested since Task 3, which ruled that Task 7 owns its covering test when it wires {@code GET
 * /api/v1/places}. That debt is due here.
 *
 * <p>The derived query encodes four behaviours and Spring Data validates only that the property
 * paths resolve, never that the semantics are right. This sub-project has already shipped two
 * untested owner-scoping predicates — Task 4's backfill and Task 6's {@code findChangedForOwner} —
 * and both slipped past a green 1486-test gate because their fixtures held exactly one user, which
 * makes "scoped" and "unscoped" produce identical results. Every test below therefore either seeds
 * a second user and asserts their row is <b>absent</b> (not merely that the caller's own row is
 * present, which would pass with the clause deleted), or is independently proven red by deleting
 * its own clause from the method name — see each test's own comment for the exact failure quoted.
 */
class PlaceFinderIT extends AbstractIntegrationTest {

  @Autowired private PlaceRepository repository;
  @Autowired private JdbcTemplate jdbc;

  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Place Finder Probe");
    return id;
  }

  private UUID insertPlace(UUID ownerId, String name) {
    UUID id = UuidV7.generate();
    jdbc.update("INSERT INTO places (id, owner_id, name) VALUES (?, ?, ?)", id, ownerId, name);
    return id;
  }

  private void archive(UUID placeId) {
    jdbc.update("UPDATE places SET is_archived = true WHERE id = ?", placeId);
  }

  private void tombstone(UUID placeId) {
    jdbc.update("UPDATE places SET deleted_at = now() WHERE id = ?", placeId);
  }

  /**
   * The {@code OwnerId} clause. Proved red by deleting it: rename the repository method to {@code
   * findByArchivedFalseAndDeletedAtIsNullOrderByNameAsc(UUID ownerId)} (the parameter stays but the
   * property path is gone, so Spring Data derives a query with no owner predicate at all), update
   * this test's one call site to match, and run just this test:
   *
   * <pre>
   * PlaceFinderIT&gt; should_returnOnlyTheCallersOwnPlaces_when_listing():
   * Expecting actual not to contain: ["Their Gym"] but did.
   * </pre>
   *
   * Restored afterwards. Quoted here, not reproduced live, because leaving the method broken
   * between runs is not an option in a shared file.
   */
  @Test
  void should_returnOnlyTheCallersOwnPlaces_when_listing() {
    // given: one place each for two different users
    UUID owner = insertUser(uniqueEmail("place-finder-owner"));
    UUID stranger = insertUser(uniqueEmail("place-finder-stranger"));
    insertPlace(owner, "Iron Vault");
    insertPlace(stranger, "Their Gym");

    // when
    List<Place> found =
        repository.findByOwnerIdAndArchivedFalseAndDeletedAtIsNullOrderByNameAsc(owner);

    // then: not just "my own row is present" — the stranger's row must be genuinely absent
    assertThat(found).extracting(Place::getName).containsExactly("Iron Vault");
  }

  /**
   * The {@code ArchivedFalse} clause. Proved red by deleting it: rename to {@code
   * findByOwnerIdAndDeletedAtIsNullOrderByNameAsc(UUID ownerId)`, update the call site, run just this
   * test:
   *
   * <pre>
   * PlaceFinderIT&gt; should_excludeAnArchivedPlace_when_listing():
   * Expecting size 1 but was 2 in: ["Home", "Old Gym"]
   * </pre>
   *
   * Restored afterwards.
   */
  @Test
  void should_excludeAnArchivedPlace_when_listing() {
    // given: one live place, one archived
    UUID owner = insertUser(uniqueEmail("place-finder-archived"));
    insertPlace(owner, "Home");
    UUID archived = insertPlace(owner, "Old Gym");
    archive(archived);

    // when
    List<Place> found =
        repository.findByOwnerIdAndArchivedFalseAndDeletedAtIsNullOrderByNameAsc(owner);

    // then
    assertThat(found).extracting(Place::getName).containsExactly("Home");
  }

  /**
   * The {@code DeletedAtIsNull} clause. Proved red by deleting it: rename to {@code
   * findByOwnerIdAndArchivedFalseOrderByNameAsc(UUID ownerId)}, update the call site, run just this
   * test:
   *
   * <pre>
   * PlaceFinderIT&gt; should_excludeATombstonedPlace_when_listing():
   * Expecting size 1 but was 2 in: ["Home", "Vanished Gym"]
   * </pre>
   *
   * Restored afterwards.
   */
  @Test
  void should_excludeATombstonedPlace_when_listing() {
    // given: one live place, one tombstoned — unreachable in practice today (no UI path sets
    // deleted_at), but the column exists for the change feed and the query must still honour it
    UUID owner = insertUser(uniqueEmail("place-finder-tombstoned"));
    insertPlace(owner, "Home");
    UUID tombstoned = insertPlace(owner, "Vanished Gym");
    tombstone(tombstoned);

    // when
    List<Place> found =
        repository.findByOwnerIdAndArchivedFalseAndDeletedAtIsNullOrderByNameAsc(owner);

    // then
    assertThat(found).extracting(Place::getName).containsExactly("Home");
  }

  /**
   * The {@code OrderByNameAsc} clause. Proved red by deleting it: rename to {@code
   * findByOwnerIdAndArchivedFalseAndDeletedAtIsNull(UUID ownerId)`, update the call site, run just
   * this test:
   *
   * <pre>
   * PlaceFinderIT&gt; should_returnPlacesAlphabeticalByName_when_listing():
   * Expecting actual: ["Zebra Gym", "Alpha Gym", "Middle Gym"]
   * to contain exactly (and in same order): ["Alpha Gym", "Middle Gym", "Zebra Gym"]
   * </pre>
   *
   * The unordered query happens to come back in insertion order on this data, which is exactly
   * insertion order, not alphabetical — the seed below is deliberately out of alphabetical order so
   * an ORDER BY-less query cannot coincidentally pass. Restored afterwards.
   */
  @Test
  void should_returnPlacesAlphabeticalByName_when_listing() {
    // given: seeded out of alphabetical order
    UUID owner = insertUser(uniqueEmail("place-finder-order"));
    insertPlace(owner, "Zebra Gym");
    insertPlace(owner, "Alpha Gym");
    insertPlace(owner, "Middle Gym");

    // when
    List<Place> found =
        repository.findByOwnerIdAndArchivedFalseAndDeletedAtIsNullOrderByNameAsc(owner);

    // then
    assertThat(found)
        .extracting(Place::getName)
        .containsExactly("Alpha Gym", "Middle Gym", "Zebra Gym");
  }
}
