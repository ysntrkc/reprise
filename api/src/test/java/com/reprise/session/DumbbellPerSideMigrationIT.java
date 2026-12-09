package com.reprise.session;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.fixture.SessionFixture;
import com.reprise.sync.PullAssembler;
import com.reprise.sync.SyncEntityType;

import tools.jackson.databind.ObjectMapper;

class DumbbellPerSideMigrationIT extends AbstractIntegrationTest {

  private static final Instant BEFORE = Instant.parse("2026-08-01T12:00:00Z");
  private static final Set<SyncEntityType> SESSIONS = Set.of(SyncEntityType.WORKOUT_SESSION);

  @Autowired private JdbcTemplate jdbc;
  @Autowired private PullAssembler pulls;
  @Autowired private ObjectMapper mapper;

  private static final List<String> SET_CHECKS =
      List.of(
          "chk_sets_reps",
          "chk_sets_duration",
          "chk_sets_distance",
          "chk_sets_rpm",
          "chk_sets_rest");

  @BeforeEach
  @AfterEach
  void truncateUsers() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    // Put back what the legacy-row test loosened, so no other IT meets a NOT VALID check.
    jdbc.execute("ALTER TABLE workout_sessions VALIDATE CONSTRAINT chk_sessions_duration");
    SET_CHECKS.forEach(
        check -> jdbc.execute("ALTER TABLE exercise_sets VALIDATE CONSTRAINT " + check));
  }

  @Test
  void should_flipOnlyLiveDumbbellSetsAndRepublishTheirSessions_when_v32Runs() throws IOException {
    // Given: rows with the old flags in both owners' history.
    UUID owner = fixture.user().id();
    UUID other = fixture.user().id();
    UUID dumbbell = exercise("V32 Dumbbell Press", "dumbbell");
    UUID barbell = exercise("V32 Barbell Press", "barbell");
    UUID touched =
        session(owner)
            .withExercise(
                dumbbell,
                0,
                e -> e.withSet(0, 8, "20").withSet(1, 8, "22").withDeletedSet(2, 8, "24"))
            .withExercise(barbell, 1, e -> e.withSet(0, 8, "40"))
            .id();
    UUID untouched = session(owner).withExercise(barbell, 0, e -> e.withSet(0, 8, "40")).id();
    UUID otherTouched = session(other).withExercise(dumbbell, 0, e -> e.withSet(0, 8, "20")).id();
    UUID otherUntouched =
        session(other).withExercise(dumbbell, 0, e -> e.withDeletedSet(0, 8, "20")).id();
    List<SetState> before = sets(touched);
    List<SetState> otherBefore = sets(otherTouched);
    assertThat(before).extracting(SetState::perSide).containsExactly(false, false, false, false);
    String cursor = pulls.pull(owner, null, 50, false, SESSIONS).nextCursor();
    String otherCursor = pulls.pull(other, null, 50, false, SESSIONS).nextCursor();

    // When: the shared Spring context needs the current schema to run the real pull assembler.
    // Seed after Flyway starts, then execute the actual data-only migration over those rows.
    ClassPathResource migration =
        new ClassPathResource("db/migration/V32__dumbbell_sets_per_hand.sql");
    assertThat(migration.exists()).as("V32 migration script").isTrue();
    jdbc.execute(migration.getContentAsString(UTF_8));

    // Then
    List<SetState> after = sets(touched);
    assertFlipped(before.get(0), after.get(0));
    assertFlipped(before.get(1), after.get(1));
    assertThat(after.subList(2, 4)).isEqualTo(before.subList(2, 4));
    assertFlipped(otherBefore.getFirst(), sets(otherTouched).getFirst());
    assertThat(sets(untouched)).extracting(SetState::perSide).containsExactly(false);
    assertThat(sets(otherUntouched)).extracting(SetState::perSide).containsExactly(false);
    assertRepublished(owner, cursor, touched, untouched);
    assertRepublished(other, otherCursor, otherTouched, otherUntouched);
  }

  @Test
  void should_applyAndKeepEachCheckAsItWas_when_legacyRowsViolateANotValidCheck()
      throws IOException {
    // Given: two V25 checks left NOT VALID, as production can hold them, over negative legacy rows.
    UUID owner = fixture.user().id();
    UUID dumbbell = exercise("V32 Legacy Curl", "dumbbell");
    UUID negativeReps = session(owner).withExercise(dumbbell, 0, e -> e.withSet(0, 8, "12")).id();
    UUID negativeDuration =
        session(owner).withExercise(dumbbell, 0, e -> e.withSet(0, 8, "12")).id();
    seedPastCheck(
        "exercise_sets",
        "chk_sets_reps",
        "reps",
        "UPDATE exercise_sets SET reps = -1 WHERE session_exercise_id IN"
            + " (SELECT id FROM session_exercises WHERE session_id = '%s')"
                .formatted(negativeReps));
    seedPastCheck(
        "workout_sessions",
        "chk_sessions_duration",
        "duration_seconds",
        "UPDATE workout_sessions SET duration_seconds = -1 WHERE id = '%s'"
            .formatted(negativeDuration));
    Map<String, Boolean> validatedBefore = validated();
    assertThat(validatedBefore)
        .containsEntry("chk_sets_reps", false)
        .containsEntry("chk_sessions_duration", false)
        .containsEntry("chk_sets_rest", true);
    SetState repsBefore = sets(negativeReps).getFirst();
    SetState durationBefore = sets(negativeDuration).getFirst();

    // When
    jdbc.execute(
        new ClassPathResource("db/migration/V32__dumbbell_sets_per_hand.sql")
            .getContentAsString(UTF_8));

    // Then: both rows flipped, their sessions bumped, and every check is as it was.
    assertFlipped(repsBefore, sets(negativeReps).getFirst());
    assertFlipped(durationBefore, sets(negativeDuration).getFirst());
    assertThat(sessionVersion(negativeReps)).isEqualTo(4);
    assertThat(sessionVersion(negativeDuration)).isEqualTo(4);
    assertThat(validated()).isEqualTo(validatedBefore);
  }

  private void seedPastCheck(String table, String check, String column, String seed) {
    jdbc.execute("ALTER TABLE %s DROP CONSTRAINT %s".formatted(table, check));
    jdbc.execute(seed);
    jdbc.execute(
        "ALTER TABLE %s ADD CONSTRAINT %s CHECK (%s IS NULL OR %s >= 0) NOT VALID"
            .formatted(table, check, column, column));
  }

  private Map<String, Boolean> validated() {
    Map<String, Boolean> result = new HashMap<>();
    jdbc.query(
        "SELECT conname, convalidated FROM pg_constraint WHERE conname = ANY (?)",
        rs -> {
          result.put(rs.getString("conname"), rs.getBoolean("convalidated"));
        },
        (Object)
            Stream.concat(SET_CHECKS.stream(), Stream.of("chk_sessions_duration"))
                .toArray(String[]::new));
    assertThat(result).hasSize(6);
    return result;
  }

  private UUID exercise(String name, String equipment) {
    UUID id = fixture.exercise(name);
    jdbc.update("UPDATE exercises SET equipment = ? WHERE id = ?", equipment, id);
    return id;
  }

  private SessionFixture session(UUID owner) {
    SessionFixture session = fixture.session(owner, LocalDate.of(2026, 8, 1));
    jdbc.update(
        "UPDATE workout_sessions SET version = 3, updated_at = ? WHERE id = ?",
        Timestamp.from(BEFORE),
        session.id());
    return session;
  }

  private List<SetState> sets(UUID session) {
    return jdbc.query(
        """
        SELECT s.per_side, s.version, s.updated_at, s.deleted_at FROM exercise_sets s
        JOIN session_exercises e ON e.id = s.session_exercise_id
        WHERE e.session_id = ? ORDER BY e.order_index, s.set_index
        """,
        (rs, row) ->
            new SetState(
                rs.getBoolean("per_side"),
                rs.getInt("version"),
                rs.getTimestamp("updated_at").toInstant(),
                rs.getTimestamp("deleted_at")),
        session);
  }

  private void assertFlipped(SetState before, SetState after) {
    assertThat(before.perSide()).isFalse();
    assertThat(after.perSide()).isTrue();
    assertThat(after.version()).isEqualTo(before.version() + 1);
    assertThat(after.updatedAt()).isAfter(before.updatedAt());
    assertThat(after.deletedAt()).isNull();
  }

  private void assertRepublished(UUID owner, String cursor, UUID touched, UUID untouched) {
    assertThat(sessionVersion(touched)).isEqualTo(4);
    assertThat(sessionUpdatedAt(touched)).isAfter(BEFORE);
    assertThat(sessionVersion(untouched)).isEqualTo(3);
    assertThat(sessionUpdatedAt(untouched)).isEqualTo(BEFORE);
    assertThat(pulls.pull(owner, cursor, 50, false, SESSIONS).changes())
        .singleElement()
        .satisfies(
            change -> {
              var body = mapper.valueToTree(change);
              assertThat(body.path("id").asString()).isEqualTo(touched.toString());
              assertThat(body.path("version").asInt()).isEqualTo(4);
              assertThat(body.at("/exercises/0/sets/0/perSide").asBoolean()).isTrue();
            });
  }

  private int sessionVersion(UUID id) {
    return jdbc.queryForObject(
        "SELECT version FROM workout_sessions WHERE id = ?", Integer.class, id);
  }

  private Instant sessionUpdatedAt(UUID id) {
    return jdbc.queryForObject(
            "SELECT updated_at FROM workout_sessions WHERE id = ?", Timestamp.class, id)
        .toInstant();
  }

  private record SetState(boolean perSide, int version, Instant updatedAt, Timestamp deletedAt) {}
}
