package com.reprise.exercise;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;

/**
 * The search query, against real PostgreSQL because every interesting part of it is
 * PostgreSQL-specific: the trigram operator, the escaped {@code LIKE}, array containment and a
 * row-value keyset comparison.
 *
 * <p>The two matching halves are pinned by one fixture each, and each fixture is chosen so that
 * only its half can find it. {@code "abl"} sits inside {@code "cable"} where trigram matching
 * cannot reach it — {@code word_similarity('abl', 'seated cable rows')} is 0.25 against a 0.6
 * threshold, because the query's word-boundary trigrams find no counterpart mid-word. {@code
 * "bennch"} is the mirror image: no substring of {@code "incline bench press"} contains it, so only
 * the trigram half can match.
 *
 * <p>{@code "bennch"} carries a third claim the spec makes and an earlier fixture could not pin.
 * {@code word_similarity('bennch', 'incline bench press')} is 0.6250, over the 0.6 threshold, while
 * {@code similarity} of the same pair is 0.2273, under pg_trgm's 0.3 default — so substituting the
 * whole-string function the spec warns against reds this test. The fixture it replaced, a typo in a
 * whole phrase, scored 0.7143 on both and could not tell them apart.
 *
 * <p>Every figure here was measured against {@code postgres:17} before the test was written, and
 * each half of the predicate was deleted in turn to watch the matching test red. The move to {@code
 * postgres:18-alpine} was checked against exactly that risk and changed none of them: pg_trgm's
 * scores are a property of the extension's trigram decomposition rather than of the server major,
 * so the thresholds above still separate the two halves. Re-measure them, do not assume them, on
 * the next major bump.
 */
@Transactional
class ExerciseSearchIT extends AbstractIntegrationTest {

  private static final UUID OWNER = UUID.fromString("018f2c00-0000-7000-8000-0000000000aa");
  private static final UUID STRANGER = UUID.fromString("018f2c00-0000-7000-8000-0000000000bb");

  /** Two ids in ascending order, so the tie-break between two equal names is known in advance. */
  private static final UUID FIRST_CURL = UUID.fromString("018f2c00-0000-7000-8000-0000000000c1");

  private static final UUID SECOND_CURL = UUID.fromString("018f2c00-0000-7000-8000-0000000000c2");

  private static final int OVER_FETCH = 51;

  private static final Instant TOMBSTONED_AT = Instant.parse("2026-08-12T09:00:00Z");

  @Autowired private ExerciseRepository exerciseRepository;
  @Autowired private JdbcTemplate jdbc;

  @BeforeEach
  void seed() {
    // fk_exercises_owner means an owned exercise needs a real user row behind it.
    insertUser(OWNER, "catalogue-owner@example.com");
    insertUser(STRANGER, "catalogue-stranger@example.com");
    exerciseRepository.deleteAll();

    Exercise bench =
        catalogue("Incline Bench Press", "barbell", "strength", "beginner", List.of("chest"));
    bench.setSecondaryMuscles(List.of("triceps", "shoulders"));

    exerciseRepository.saveAllAndFlush(
        List.of(
            catalogue("Seated Cable Rows", "cable", "strength", "beginner", List.of("middle back")),
            catalogue(
                "Barbell Squat", "barbell", "strength", "intermediate", List.of("quadriceps")),
            bench,
            owned("My Sled Push", OWNER),
            owned("Someone Elses Lift", STRANGER)));
  }

  @Test
  void should_findALongNameFromAShortQuery_when_theQueryIsOneWordOfIt() {
    // given: the happy path — one word of a three-word name. Both halves of the predicate find it
    // and it discriminates neither of them; the two tests below are the ones that do. It is kept
    // because it is the thing a user does first, and nothing else asserts that typing a whole word
    // returns that exercise and only that exercise.

    // when
    List<Exercise> found = search(OWNER, "cable");

    // then
    assertThat(found).extracting(Exercise::getName).containsExactly("Seated Cable Rows");
  }

  @Test
  void should_findAnExercise_when_theQueryIsAFragmentInsideAWord() {
    // given / when: "abl" is inside "cable", where a trigram of the query finds no match —
    // word_similarity is 0.25, far under the 0.6 threshold — so only the LIKE half can find it
    List<Exercise> found = search(OWNER, "abl");

    // then
    assertThat(found).extracting(Exercise::getName).containsExactly("Seated Cable Rows");
  }

  @Test
  void should_findAnExercise_when_theQueryIsMistyped() {
    // given / when: a doubled letter. No substring of "incline bench press" contains "bennch", so
    // the LIKE half cannot find it — and neither can whole-string similarity, which scores 0.2273
    // here against pg_trgm's 0.3 default. Only word_similarity, at 0.6250 against its 0.6
    // threshold, matches: this is the one fixture that tells the spec's chosen function from the
    // one it warns against.
    List<Exercise> found = search(OWNER, "bennch");

    // then
    assertThat(found).extracting(Exercise::getName).containsExactly("Incline Bench Press");
  }

  @ParameterizedTest
  @ValueSource(strings = {"%", "_"})
  void should_matchNothing_when_theQueryIsAWildcardCharacter(String wildcard) {
    // given / when: unescaped, "%" returns the whole catalogue and "_" every name of one
    // character or more — which here is also the whole catalogue
    List<Exercise> found = search(OWNER, wildcard);

    // then
    assertThat(found).isEmpty();
  }

  @Test
  void should_deriveBothHalvesOfTheMatch_when_givenARawQuery() {
    // given / when: q and qLike have to come from one fold or they disagree, and a caller holding
    // two parameters can get it wrong in two directions. "Abl" has to be folded before the LIKE
    // half can see it — LIKE is case-sensitive and the trigram half scores 0.25 on a fragment
    // inside a word — and the "%" has to be escaped after, or the wildcard sweeps in the very row
    // the first call proves is reachable.
    List<Exercise> folded =
        exerciseRepository.search(
            OWNER, false, "Abl", null, null, null, null, null, null, OVER_FETCH);
    List<Exercise> escaped =
        exerciseRepository.search(
            OWNER, false, "Abl%", null, null, null, null, null, null, OVER_FETCH);

    // then
    assertThat(folded).extracting(Exercise::getName).containsExactly("Seated Cable Rows");
    assertThat(escaped).isEmpty();
  }

  @Test
  void should_dropTheQuery_when_itFoldsToNothing() {
    // given / when: a search box that sends a space, and one that sends the non-breaking space a
    // paste from a web page carries — which String.isBlank does not consider blank, but the
    // normaliser collapses to nothing. NameNormalizer throws on both, being written for names, and
    // a 400 back from a search box is a worse answer than the list the user was already looking
    // at, so the query is dropped rather than refused.
    List<Exercise> spaces = search(OWNER, "   ");
    List<Exercise> nonBreaking = search(OWNER, "\u00A0");

    // then
    assertThat(spaces)
        .extracting(Exercise::getName)
        .containsExactly(
            "Barbell Squat", "Incline Bench Press", "My Sled Push", "Seated Cable Rows");
    assertThat(nonBreaking).isEqualTo(spaces);
  }

  @Test
  void should_hideAnotherUsersExercise_when_searchingTheCatalogue() {
    // given / when
    List<Exercise> found = search(OWNER, null);

    // then
    assertThat(found).extracting(Exercise::getName).doesNotContain("Someone Elses Lift");
    assertThat(found).extracting(Exercise::getName).contains("My Sled Push");
  }

  @Test
  void should_returnOnlyOwnedRows_when_ownedOnlyIsSet() {
    // given / when
    List<Exercise> found =
        exerciseRepository.search(
            OWNER, true, null, null, null, null, null, null, null, null, OVER_FETCH);

    // then
    assertThat(found).extracting(Exercise::getName).containsExactly("My Sled Push");
  }

  @Test
  void should_hideASoftDeletedExercise_when_searching() {
    // given
    Exercise deleted =
        exerciseRepository.findAll().stream()
            .filter(e -> "Barbell Squat".equals(e.getName()))
            .findFirst()
            .orElseThrow();
    deleted.setDeletedAt(TOMBSTONED_AT);
    exerciseRepository.saveAndFlush(deleted);

    // when
    List<Exercise> found = search(OWNER, "squat");

    // then
    assertThat(found).isEmpty();
  }

  @Test
  void should_filterByPrimaryMuscleOnly_when_aMuscleIsGiven() {
    // given: the bench press carries "chest" as a primary muscle and "triceps" as a secondary one,
    // so the second half of this test is what tells the filter apart from one that reads both
    // columns — with primary muscles alone, a query over secondary_muscles would pass unnoticed

    // when
    List<Exercise> chest = searchByMuscle("chest");
    List<Exercise> triceps = searchByMuscle("triceps");

    // then
    assertThat(chest).extracting(Exercise::getName).containsExactly("Incline Bench Press");
    assertThat(triceps).isEmpty();
  }

  @Test
  void should_narrowTheCatalogue_when_equipmentCategoryOrLevelIsGiven() {
    // given / when: one filter per call, because setting all three at once would pass even with
    // two of the three predicates missing from the query

    List<Exercise> barbell = searchByFilter("barbell", null, null);
    List<Exercise> strength = searchByFilter(null, "strength", null);
    List<Exercise> beginner = searchByFilter(null, null, "beginner");

    // then: the owned rows carry none of the three, so each filter also excludes them
    assertThat(barbell)
        .extracting(Exercise::getName)
        .containsExactly("Barbell Squat", "Incline Bench Press");
    assertThat(strength)
        .extracting(Exercise::getName)
        .containsExactly("Barbell Squat", "Incline Bench Press", "Seated Cable Rows");
    assertThat(beginner)
        .extracting(Exercise::getName)
        .containsExactly("Incline Bench Press", "Seated Cable Rows");
  }

  @Test
  void should_resumeAfterTheCursor_when_aPositionIsGiven() {
    // given: alphabetical order is barbell squat, incline bench press, my sled push, seated cable
    // rows
    List<Exercise> firstPage =
        exerciseRepository.search(OWNER, false, null, null, null, null, null, null, null, null, 3);
    // the size is the assertion that pins LIMIT: without it, dropping the clause would return the
    // whole catalogue on every page and nothing here would notice
    assertThat(firstPage).hasSize(3);
    Exercise last = firstPage.get(1);

    // when
    List<Exercise> secondPage =
        exerciseRepository.search(
            OWNER,
            false,
            null,
            null,
            null,
            null,
            null,
            null,
            last.getNameNormalized(),
            last.getId(),
            OVER_FETCH);

    // then
    assertThat(secondPage)
        .extracting(Exercise::getName)
        .containsExactly("My Sled Push", "Seated Cable Rows");
  }

  @Test
  void should_resumeFromTheNormalisedName_when_theDisplayNameDiffersFromIt() {
    // given: two catalogue rows folding to one normalised name — legal, because
    // idx_exercises_owner_name only binds rows that have an owner. Their display names differ, so
    // the boundary between them can be expressed in the sort key and in nothing else: a cursor
    // carrying "Zottman Curl" lands on the wrong side of a row stored as "zottman curl", which
    // repeats it or skips its neighbour depending on the collation, and never fails loudly.
    exerciseRepository.saveAllAndFlush(
        List.of(curl(FIRST_CURL, "Zottman Curl"), curl(SECOND_CURL, "ZOTTMAN CURL")));
    List<Exercise> firstPage =
        exerciseRepository.search(OWNER, false, null, null, null, null, null, null, null, null, 5);
    Exercise boundary = firstPage.get(4);
    assertThat(boundary.getName()).isEqualTo("Zottman Curl");

    // when: the cursor carries the value the query orders by, not the one it displays
    List<Exercise> secondPage =
        exerciseRepository.search(
            OWNER,
            false,
            null,
            null,
            null,
            null,
            null,
            null,
            boundary.getNameNormalized(),
            boundary.getId(),
            OVER_FETCH);

    // then
    assertThat(secondPage).extracting(Exercise::getName).containsExactly("ZOTTMAN CURL");
  }

  /**
   * Deliberately does no folding of its own. Deriving the pair here is what let the production
   * derivation be missing in the first place — every query test now goes through the same one call
   * sites will.
   */
  private List<Exercise> search(UUID userId, String rawQuery) {
    return exerciseRepository.search(
        userId, false, rawQuery, null, null, null, null, null, null, OVER_FETCH);
  }

  private List<Exercise> searchByFilter(String equipment, String category, String level) {
    return exerciseRepository.search(
        OWNER, false, null, null, equipment, null, category, level, null, null, OVER_FETCH);
  }

  private List<Exercise> searchByMuscle(String muscle) {
    return exerciseRepository.search(
        OWNER, false, null, null, null, muscle, null, null, null, null, OVER_FETCH);
  }

  private void insertUser(UUID id, String email) {
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Search Probe");
  }

  private static Exercise catalogue(
      String name, String equipment, String category, String level, List<String> muscles) {
    Exercise exercise = base(name);
    exercise.setEquipment(equipment);
    exercise.setCategory(category);
    exercise.setLevel(level);
    exercise.setPrimaryMuscles(muscles);
    return exercise;
  }

  private static Exercise owned(String name, UUID ownerId) {
    Exercise exercise = base(name);
    exercise.setOwnerId(ownerId);
    exercise.setSource(ExerciseSource.USER);
    return exercise;
  }

  private static Exercise curl(UUID id, String name) {
    Exercise exercise = base(name);
    exercise.setId(id);
    return exercise;
  }

  private static Exercise base(String name) {
    Exercise exercise = new Exercise();
    exercise.setId(UuidV7.generate());
    exercise.setName(name);
    exercise.setNameNormalized(NameNormalizer.normalize(name));
    exercise.setSource(ExerciseSource.FREE_EXERCISE_DB);
    return exercise;
  }
}
