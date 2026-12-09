package com.reprise.exercise;

import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.cache.CacheManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.fixture.AccessTokens;
import com.reprise.security.JwtService;
import com.reprise.user.Role;

/**
 * The filter menu the catalogue offers, against a real PostgreSQL — every one of the three queries
 * behind it is PostgreSQL-specific in the part that matters, the muscles being expanded out of an
 * array column before they are folded.
 *
 * <p>Deliberately not {@code @Transactional}: two of these tests write a row <em>between</em> two
 * requests and ask what the second one answers, which is a question a single rolled-back
 * transaction cannot pose.
 *
 * <p><b>The cache manager is one singleton in a context the test framework caches and shares across
 * test classes, and nothing resets it between tests.</b> Every test here reads the same key, so
 * without {@link #dropTheCache()} the first test to run would decide what every later one sees —
 * and the failure would read like a broken query rather than a stale answer. The tables are emptied
 * around each test for the same reason and the cache is dropped with them, because a cached copy of
 * rows that no longer exist is exactly as misleading as the rows themselves.
 */
@AutoConfigureMockMvc
class ExerciseFiltersIT extends AbstractIntegrationTest {

  private static final String FILTERS = "/api/v1/exercises/filters";

  private static final String EMAIL = "exercise-filters@example.com";

  /**
   * free-exercise-db's own three value sets, complete, declared in the order the answer must come
   * back in and inserted in the reverse of it. The real sets rather than invented ones because the
   * size is what makes the sortedness assertion mean anything — see the test that uses them.
   *
   * <p><b>This expected order is byte order, which is a property of the image.</b> {@code "e-z curl
   * bar"} sorts before {@code "exercise ball"} only because the hyphen compares below {@code x};
   * {@link com.reprise.AbstractIntegrationTest} pins {@code postgres:18-alpine}, and musl's {@code
   * strcoll} is byte order. On a glibc image with a {@code en_US.UTF-8} database PostgreSQL ignores
   * punctuation at the primary level and puts {@code "exercise ball"} first, so this test would red
   * on an image bump with no production change behind it.
   *
   * <p>The 17 → 18 bump was such a bump and this test held, which is the evidence for the claim
   * above rather than a contradiction of it: {@code 18-alpine} is still musl, so byte order still
   * decides. What the warning names is a change of libc, not a change of major.
   */
  private static final List<String> EQUIPMENT =
      List.of(
          "bands",
          "barbell",
          "body only",
          "cable",
          "dumbbell",
          "e-z curl bar",
          "exercise ball",
          "foam roll",
          "kettlebells",
          "machine",
          "medicine ball",
          "other");

  private static final List<String> CATEGORIES =
      List.of(
          "cardio",
          "olympic weightlifting",
          "plyometrics",
          "powerlifting",
          "strength",
          "stretching",
          "strongman");

  private static final List<String> MUSCLES =
      List.of(
          "abdominals",
          "abductors",
          "adductors",
          "biceps",
          "calves",
          "chest",
          "forearms",
          "glutes",
          "hamstrings",
          "lats",
          "lower back",
          "middle back",
          "neck",
          "quadriceps",
          "shoulders",
          "traps",
          "triceps");

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtService jwtService;
  @Autowired private ExerciseFilterService exerciseFilterService;
  @Autowired private CacheManager cacheManager;

  private UUID userId;

  @BeforeEach
  void emptyTheSystemAndAdmitOneUser() {
    // CASCADE reaches exercises through fk_exercises_owner, so the catalogue rows go too.
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    dropTheCache();
    userId = insertUser();
  }

  @AfterEach
  void emptyTheSystem() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    dropTheCache();
    // The planner's statistics survive the truncate and would go on describing seventeen rows to
    // every test that shares this database. ANALYZE on the empty table puts them back.
    jdbc.execute("ANALYZE exercises");
  }

  /**
   * Emptied through the manager and <b>not</b> through {@link
   * ExerciseFilterService#evictFilters()}, which is the method two of these tests exist to guard.
   * Resetting with it made the reset and the subject the same code: deleting {@code @CacheEvict}
   * killed the reset too, so the class failed on the owner-scoping and tombstone tests with a
   * diagnosis pointing at the SQL, while the test named for the eviction passed on the stale copy
   * it was supposed to catch.
   */
  private void dropTheCache() {
    Objects.requireNonNull(cacheManager.getCache(ExerciseFilterService.EXERCISE_FILTERS)).clear();
  }

  @Test
  void should_listTheCatalogueValues_when_askedForFilters() throws Exception {
    // given: two rows sharing a category, inserted in an order the answer must not preserve
    insertCatalogueRow("Seated Cable Rows", "cable", "strength", List.of("middle back"));
    insertCatalogueRow("Barbell Squat", "barbell", "strength", List.of("quadriceps"));

    // when / then: sorted and distinct, so the menu is stable between calls
    mockMvc
        .perform(get(FILTERS).header("Authorization", bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.equipment").value(contains("barbell", "cable")))
        .andExpect(jsonPath("$.categories").value(contains("strength")))
        .andExpect(jsonPath("$.muscles").value(contains("middle back", "quadriceps")));
  }

  @Test
  void should_excludeAUsersOwnValues_when_askedForFilters() throws Exception {
    // given: including them makes the response user-scoped, and therefore unsafe to share. The
    // owned row carries a distinct value in all three lists, because owner scoping has to be
    // written into all three queries and an assertion about equipment alone would miss two of them.
    insertCatalogueRow("Seated Cable Rows", "cable", "strength", List.of("middle back"));
    insertOwnedRow("My Sled Push", "sled", "conditioning", List.of("shins"));

    // when / then: the exact catalogue lists, so an owned value leaking in fails the match
    mockMvc
        .perform(get(FILTERS).header("Authorization", bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.equipment").value(contains("cable")))
        .andExpect(jsonPath("$.categories").value(contains("strength")))
        .andExpect(jsonPath("$.muscles").value(contains("middle back")));
  }

  @Test
  void should_excludeATombstonedRow_when_askedForFilters() throws Exception {
    // given: a delete is a tombstone, so the row is still there — and the only equipment, category
    // and muscle it carries are its own
    insertCatalogueRow("Seated Cable Rows", "cable", "strength", List.of("middle back"));
    tombstone(insertCatalogueRow("Smith Machine Press", "machine", "olympic", List.of("chest")));

    // when / then
    mockMvc
        .perform(get(FILTERS).header("Authorization", bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.equipment").value(contains("cable")))
        .andExpect(jsonPath("$.categories").value(contains("strength")))
        .andExpect(jsonPath("$.muscles").value(contains("middle back")));
  }

  @Test
  void should_sortEachList_when_theRowsArriveInAnotherOrder() throws Exception {
    // given: every value of all three sets, inserted backwards. The size is the whole point.
    // PostgreSQL answers DISTINCT over a set this wide with a HashAggregate — measured, and it is
    // what it plans for the real catalogue too — and a hash aggregate emits its groups in bucket
    // order, which is neither the insertion order nor the sorted one. So ORDER BY is the only
    // thing that can put these lists in order, and deleting any one of the three reds this test.
    // The two-row fixture above cannot say that: PostgreSQL sorts a set that small whatever the
    // query asks for, so it passes with the clause deleted.
    for (int i = MUSCLES.size() - 1; i >= 0; i--) {
      insertCatalogueRow(
          "Filter Probe " + i,
          EQUIPMENT.get(i % EQUIPMENT.size()),
          CATEGORIES.get(i % CATEGORIES.size()),
          List.of(MUSCLES.get(i)));
    }
    // and the planner is told what is actually in the table. Without this it reads the fixture
    // through default estimates, decides `owner_id IS NULL` will match one row, and answers the
    // equipment and category queries with a sort it was going to do anyway — which is exactly the
    // plan that hides a missing ORDER BY. Analysed, all three fold with a hash aggregate, which is
    // also what PostgreSQL plans for the real catalogue.
    //
    // So this guard rests on the planner's choice, and a future version that decides to sort
    // seventeen rows regardless would leave the test passing while guarding nothing. If this test
    // stops reddening when an ORDER BY is deleted, that is the reason — widen the fixture rather
    // than trusting it.
    jdbc.execute("ANALYZE exercises");

    // when / then: alphabetical, and the fixtures are declared in that order
    mockMvc
        .perform(get(FILTERS).header("Authorization", bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.equipment").value(contains(EQUIPMENT.toArray())))
        .andExpect(jsonPath("$.categories").value(contains(CATEGORIES.toArray())))
        .andExpect(jsonPath("$.muscles").value(contains(MUSCLES.toArray())));
  }

  @Test
  void should_serveTheSecondCallFromTheCache_when_askedTwice() throws Exception {
    // given
    insertCatalogueRow("Seated Cable Rows", "cable", "strength", List.of("middle back"));
    mockMvc.perform(get(FILTERS).header("Authorization", bearer())).andExpect(status().isOk());

    // when: a row inserted behind the cache must not appear
    insertCatalogueRow("Barbell Squat", "barbell", "strength", List.of("quadriceps"));

    // then
    mockMvc
        .perform(get(FILTERS).header("Authorization", bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.equipment").value(contains("cable")));
  }

  @Test
  void should_serveFreshValues_when_theCacheIsEvicted() throws Exception {
    // given: the same sequence as above, up to the point where the cached copy is stale
    insertCatalogueRow("Seated Cable Rows", "cable", "strength", List.of("middle back"));
    mockMvc.perform(get(FILTERS).header("Authorization", bearer())).andExpect(status().isOk());
    insertCatalogueRow("Barbell Squat", "barbell", "strength", List.of("quadriceps"));

    // when: this is the call the importer makes when it finishes
    exerciseFilterService.evictFilters();

    // then
    mockMvc
        .perform(get(FILTERS).header("Authorization", bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.equipment").value(contains("barbell", "cable")));
  }

  private String bearer() {
    return "Bearer " + AccessTokens.forStoredUser(jdbc, jwtService, userId, EMAIL, Role.USER);
  }

  private UUID insertCatalogueRow(
      String name, String equipment, String category, List<String> muscles) {
    return insertRow(name, null, ExerciseSource.FREE_EXERCISE_DB, equipment, category, muscles);
  }

  private UUID insertOwnedRow(
      String name, String equipment, String category, List<String> muscles) {
    return insertRow(name, userId, ExerciseSource.USER, equipment, category, muscles);
  }

  private UUID insertRow(
      String name,
      UUID ownerId,
      ExerciseSource source,
      String equipment,
      String category,
      List<String> muscles) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO exercises (id, owner_id, name, name_normalized, source, equipment, category,"
            + " primary_muscles, version) VALUES (?, CAST(? AS uuid), ?, ?, ?, ?, ?,"
            + " CAST(? AS text[]), 0)",
        id,
        ownerId,
        name,
        NameNormalizer.normalize(name),
        source.name(),
        equipment,
        category,
        pgArray(muscles));
    return id;
  }

  private void tombstone(UUID id) {
    jdbc.update("UPDATE exercises SET deleted_at = now() WHERE id = ?", id);
  }

  /** A {@code text[]} literal, quoted because a muscle name carries a space. */
  private static String pgArray(List<String> values) {
    return values.isEmpty()
        ? "{}"
        : values.stream().collect(Collectors.joining("\",\"", "{\"", "\"}"));
  }

  private UUID insertUser() {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        EMAIL,
        "$2a$12$notarealhash",
        "Exercise Filters Probe");
    return id;
  }
}
