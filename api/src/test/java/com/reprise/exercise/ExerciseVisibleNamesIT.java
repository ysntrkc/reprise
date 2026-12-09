package com.reprise.exercise;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;

@Transactional
class ExerciseVisibleNamesIT extends AbstractIntegrationTest {

  @Autowired private ExerciseVisibility visibility;
  @Autowired private JdbcTemplate jdbc;

  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Visible Names Probe");
    return id;
  }

  private UUID insertExercise(String name, UUID ownerId, boolean tombstoned) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO exercises (id, name, name_normalized, source, owner_id, deleted_at, version) "
            + "VALUES (?, ?, ?, 'USER', ?, ?, 0)",
        id,
        name,
        name.toLowerCase(),
        ownerId,
        tombstoned ? java.sql.Timestamp.valueOf("2026-08-20 00:00:00") : null);
    return id;
  }

  @Test
  void should_nameAGlobalExercise_when_theCallerOwnsNothing() {
    // given
    UUID user = insertUser("vn-global@example.com");
    UUID global = insertExercise("Barbell Bench VN", null, false);

    // when
    Map<UUID, String> names = visibility.visibleNames(user, List.of(global));

    // then
    assertThat(names).containsEntry(global, "Barbell Bench VN");
  }

  @Test
  void should_omitTheEntry_when_theExerciseBelongsToAnotherUser() {
    // given
    UUID mine = insertUser("vn-mine@example.com");
    UUID theirs = insertUser("vn-theirs@example.com");
    UUID privateToThem = insertExercise("Their Secret Lift VN", theirs, false);

    // when
    Map<UUID, String> names = visibility.visibleNames(mine, List.of(privateToThem));

    // then — absent, so "does not exist" and "belongs to someone else" are indistinguishable
    assertThat(names).isEmpty();
  }

  @Test
  void should_omitTheEntry_when_theExerciseIsTombstoned() {
    // given
    UUID user = insertUser("vn-tomb@example.com");
    UUID gone = insertExercise("Deleted Lift VN", user, true);

    // when / then
    assertThat(visibility.visibleNames(user, List.of(gone))).isEmpty();
  }

  @Test
  void should_returnAnEmptyMap_when_theInputIsEmpty() {
    // given
    UUID user = insertUser("vn-empty@example.com");

    // when / then
    assertThat(visibility.visibleNames(user, List.of())).isEmpty();
  }
}
