package com.reprise.exercise;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.exercise.dto.response.ExerciseSuggestion;

/**
 * Against real PostgreSQL, because the behaviour under test IS the trigram operator and the index
 * behind it. The scores quoted here were measured against this container before the assertions were
 * written; re-measure them on a PostgreSQL major bump rather than assuming them.
 */
@Transactional
class ExerciseSuggesterIT extends AbstractIntegrationTest {

  private static final UUID MINE = UUID.fromString("018f3c00-0000-7000-8000-0000000000a1");
  private static final UUID THEIRS = UUID.fromString("018f3c00-0000-7000-8000-0000000000a2");

  /** The import preview's own limit; the catalogue applies whatever it is handed. */
  private static final int LIMIT = 5;

  @Autowired private ExerciseSuggester suggester;
  @Autowired private JdbcTemplate jdbc;

  @BeforeEach
  void seed() {
    jdbc.update("DELETE FROM exercises");
    insertUser(MINE, "matcher-mine@example.com");
    insertUser(THEIRS, "matcher-theirs@example.com");
    insertCatalogue("Seated Cable Rows");
    insertCatalogue("Incline Bench Press");
    insertOwned("Their Private Lift", THEIRS);
  }

  @Test
  void should_suggestTheCatalogueName_when_theUploadedNameIsAShorterFormOfIt() {
    // Given: the documented case -- a name another app would write
    // When
    List<ExerciseSuggestion> suggestions = suggester.suggest(MINE, "Seated Row", LIMIT);

    // Then
    assertThat(suggestions)
        .first()
        .satisfies(
            suggestion -> {
              assertThat(suggestion.name()).isEqualTo("Seated Cable Rows");
              assertThat(suggestion.confidence()).isGreaterThanOrEqualTo(new BigDecimal("0.6"));
            });
  }

  @Test
  void should_suggestThroughATypo_when_theTrigramScoreStillClears06() {
    // Given: word_similarity('bennch', 'incline bench press') is 0.6250, while similarity of the
    // same pair is 0.2273 -- so this fixture also reds if the whole-string function is substituted
    // When
    List<ExerciseSuggestion> suggestions = suggester.suggest(MINE, "bennch", LIMIT);

    // Then
    assertThat(suggestions).extracting(ExerciseSuggestion::name).contains("Incline Bench Press");
  }

  @Test
  void should_suggestNothing_when_nothingClears06() {
    // Given/When/Then: an empty list is an answer -- the confirm step offers to create it
    assertThat(suggester.suggest(MINE, "Zercher Cluster Ladder", LIMIT)).isEmpty();
  }

  @Test
  void should_notSuggestAnotherUsersCustomExercise() {
    // Given: a second REAL user owning an exercise named exactly like the upload
    // When/Then: visibility is the catalogue plus the caller's own, never someone else's
    assertThat(suggester.suggest(MINE, "Their Private Lift", LIMIT)).isEmpty();
  }

  @Test
  void should_suggestTheUsersOwnExercise_when_itIsTheirs() {
    // Given: the same name, owned by the caller this time
    insertOwned("My Sled Push", MINE);

    // When/Then
    assertThat(suggester.suggest(MINE, "Sled Push", LIMIT))
        .extracting(ExerciseSuggestion::name)
        .contains("My Sled Push");
  }

  @Test
  void should_suggestNothing_when_theUploadedNameIsBlank() {
    // Given/When/Then: a row with no exercise name asks nothing of the catalogue
    assertThat(suggester.suggest(MINE, "   ", LIMIT)).isEmpty();
  }

  private void insertUser(UUID id, String email) {
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Matcher Probe");
  }

  private void insertCatalogue(String name) {
    insertExercise(name, null, "FREE_EXERCISE_DB");
  }

  private void insertOwned(String name, UUID ownerId) {
    insertExercise(name, ownerId, "USER");
  }

  private void insertExercise(String name, UUID ownerId, String source) {
    jdbc.update(
        """
        INSERT INTO exercises (id, owner_id, name, name_normalized, source, version)
        VALUES (?, ?, ?, ?, ?, 0)
        """,
        UUID.randomUUID(),
        ownerId,
        name,
        name.toLowerCase(java.util.Locale.ROOT),
        source);
  }
}
