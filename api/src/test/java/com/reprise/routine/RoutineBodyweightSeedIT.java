package com.reprise.routine;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.routine.dto.request.CreateRoutineRequest;
import com.reprise.routine.dto.request.ReplaceRoutineRequest;
import com.reprise.routine.dto.request.RoutineExerciseFields;
import com.reprise.routine.dto.response.RoutineDetailResponse;
import com.reprise.routine.dto.response.RoutineExerciseResponse;

/**
 * Where {@code routine_exercises.is_bodyweight} gets its default: the catalogue's own {@code
 * equipment} value, read once per routine write through {@link
 * com.reprise.exercise.ExerciseVisibility#bodyweightIds}.
 *
 * <p><b>The literal is {@code "body only"}</b> — 111 of the 873 entries in the {@code
 * free-exercise-db} feed this project imports carry it, and {@code CatalogImportService.apply}
 * stores {@code entry.equipment()} verbatim with no normalisation, so the feed's spelling is the
 * column's spelling. Getting it wrong is the failure mode this class exists to catch: a
 * mis-specified literal seeds every entry {@code false}, which is also what an unseeded column
 * looks like, so the feature would appear to work.
 *
 * <p>An integration test rather than a unit test because that is the only place the literal meets a
 * real row: {@code RoutineExerciseResolverBodyweightTest} mocks the port and therefore agrees with
 * whatever the production code believes the spelling to be.
 *
 * <p>Not {@code @Transactional}, matching {@link RoutineCreateIT}: {@code RoutineService.create}
 * flushes only the parent, so its children reach the database at commit — and a test holding the
 * transaction open would read {@code routine_exercises} before that insert was ever issued.
 */
class RoutineBodyweightSeedIT extends AbstractIntegrationTest {

  @Autowired private RoutineService routineService;
  @Autowired private JdbcTemplate jdbc;

  @BeforeEach
  void truncateUsersBefore() {
    jdbc.execute("TRUNCATE users CASCADE");
  }

  @AfterEach
  void truncateUsersAfter() {
    jdbc.execute("TRUNCATE users CASCADE");
  }

  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Routine Bodyweight Probe");
    return id;
  }

  /** A global catalogue row, which every user may reference, carrying the feed's own equipment. */
  private UUID insertCatalogueExercise(String name, String equipment) {
    UUID id = UuidV7.generate();
    jdbc.update(
        """
        INSERT INTO exercises (id, owner_id, name, name_normalized, equipment, primary_muscles,
                               secondary_muscles, image_paths, source, created_at, updated_at)
        VALUES (?, NULL, ?, ?, ?, '{}', '{}', '{}', 'FREE_EXERCISE_DB', now(), now())
        """,
        id,
        name,
        name.toLowerCase(Locale.ROOT),
        equipment);
    return id;
  }

  private Boolean storedFlag(UUID entryId) {
    return jdbc.queryForObject(
        "SELECT is_bodyweight FROM routine_exercises WHERE id = ?", Boolean.class, entryId);
  }

  private RoutineDetailResponse create(UUID owner, RoutineExerciseFields... entries) {
    return routineService.create(
        owner,
        new CreateRoutineRequest(
            UuidV7.generate(), "Seeded Routine", null, null, null, List.of(entries)),
        null);
  }

  private static RoutineExerciseFields entry(
      UUID id, UUID exerciseId, String customName, Boolean bodyweight) {
    return new RoutineExerciseFields(
        id,
        exerciseId,
        customName,
        (short) 0,
        null,
        null,
        bodyweight,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null);
  }

  @Test
  void should_seedTheFlagFromTheCatalogue_when_theEntryOmitsIt() {
    // given: a catalogue exercise the feed calls "body only"
    UUID owner = insertUser("routine-seed-bodyweight@example.com");
    UUID pullUp = insertCatalogueExercise("Pullups", "body only");
    UUID entryId = UuidV7.generate();

    // when: the client sends no flag at all
    RoutineDetailResponse response = create(owner, entry(entryId, pullUp, null, null));

    // then: the stored column, read by name
    assertThat(storedFlag(entryId)).isTrue();

    // and: the mapped response says the same — not bypassed by reading straight from Postgres
    assertThat(response.exercises())
        .extracting(RoutineExerciseResponse::bodyweight)
        .containsExactly(true);
  }

  @Test
  void should_seedFalse_when_theCatalogueExerciseNamesEquipment() {
    // given
    UUID owner = insertUser("routine-seed-equipment@example.com");
    UUID benchPress = insertCatalogueExercise("Barbell Bench Press", "barbell");
    UUID entryId = UuidV7.generate();

    // when
    create(owner, entry(entryId, benchPress, null, null));

    // then
    assertThat(storedFlag(entryId)).isFalse();
  }

  /**
   * The seed is a default, not an override. A client that has decided this movement is not
   * bodyweight — a pull-up done on an assisted machine — must be able to say so, which is why the
   * seed tests {@code != null} rather than {@code Boolean.TRUE.equals}: the latter cannot tell an
   * explicit {@code false} from an omitted field.
   */
  @Test
  void should_keepTheClientsOwnFalse_when_theEntryStatesItExplicitly() {
    // given: an exercise the catalogue would seed true
    UUID owner = insertUser("routine-seed-override@example.com");
    UUID pullUp = insertCatalogueExercise("Assisted Pullups", "body only");
    UUID entryId = UuidV7.generate();

    // when: the client states false
    create(owner, entry(entryId, pullUp, null, false));

    // then: the client wins
    assertThat(storedFlag(entryId)).isFalse();
  }

  @Test
  void should_seedFalse_when_theEntryNamesNoCatalogueExercise() {
    // given: a customName-only entry — there is no row to read equipment from
    UUID owner = insertUser("routine-seed-custom@example.com");
    UUID entryId = UuidV7.generate();

    // when
    create(owner, entry(entryId, null, "Handstand hold", null));

    // then
    assertThat(storedFlag(entryId)).isFalse();
  }

  /**
   * The replace path seeds too. {@code RoutineService.create} and {@code RoutineReplaceWriter} are
   * two call sites of the same resolver, and a seed wired into only one of them would make an entry
   * added by {@code PUT} differ from the identical entry added by {@code POST}.
   */
  @Test
  void should_seedTheFlag_when_anEntryIsAddedByReplace() {
    // given: a routine with nothing in it
    UUID owner = insertUser("routine-seed-replace@example.com");
    UUID dips = insertCatalogueExercise("Bench Dips", "body only");
    UUID routineId = UuidV7.generate();
    routineService.create(
        owner,
        new CreateRoutineRequest(routineId, "Seeded Routine", null, null, null, List.of()),
        null);
    UUID entryId = UuidV7.generate();

    // when
    routineService.replace(
        owner,
        routineId,
        version(routineId),
        new ReplaceRoutineRequest(
            "Seeded Routine",
            null,
            null,
            null,
            null,
            List.of(entry(entryId, dips, null, null)),
            null),
        null);

    // then
    assertThat(storedFlag(entryId)).isTrue();
  }

  /**
   * Pins <b>full-replace semantics</b>, deliberately, not a bug. {@code replace} rebuilds every
   * entry through the same {@code withSeededBodyweight} call {@code create} uses, and that call
   * seeds any entry that <em>omits</em> the field — it cannot tell "the client left this out" from
   * "the client wants the stored value kept," because a PUT carries no previous state to compare
   * against. That much this shares with {@code note}, {@code kind} and {@code targetSets}: on a
   * replace an omitted field is not "unchanged," it is "not sent," and the row gets whatever this
   * write path produces for a field nobody sent.
   *
   * <p><b>The analogy stops short of being an excuse, though, and it is worth being exact about
   * where.</b> An omitted {@code note} becomes null and an omitted {@code kind} takes a fixed
   * default — in both cases the value a client can predict without knowing anything but the request
   * it just sent. An omitted {@code bodyweight} takes a <em>derived</em> default, read from a
   * catalogue row the client does not control, and the derivation can flip a value the user
   * deliberately stored: an explicit {@code false} on a {@code body only} movement comes back
   * {@code true}. It can also change under them without any request at all, because the catalogue
   * is re-imported weekly and {@code equipment} is the upstream feed's field, not ours. So this is
   * the one omitted field whose replace behaviour a client can be surprised by twice.
   *
   * <p>Kept as it stands because full-replacement semantics that hold for every field except one
   * are worse than a surprising default, and because the client that cares sends the flag. If it
   * ever changes, it is a deliberate product decision about partial-field semantics on replace, not
   * a fix to this test.
   */
  @Test
  void should_reSeedTheFlagToTrue_when_replacePutOmitsAnExplicitFalse() {
    // given: an entry stored with the client's own explicit false on a "body only" movement
    UUID owner = insertUser("routine-reseed-on-replace@example.com");
    UUID pullUp = insertCatalogueExercise("Chin-ups", "body only");
    UUID routineId = UuidV7.generate();
    UUID entryId = UuidV7.generate();
    routineService.create(
        owner,
        new CreateRoutineRequest(
            routineId,
            "Reseed Routine",
            null,
            null,
            null,
            List.of(entry(entryId, pullUp, null, false))),
        null);
    assertThat(storedFlag(entryId)).isFalse();

    // when: the same entry is replaced by a PUT that omits the field entirely
    routineService.replace(
        owner,
        routineId,
        version(routineId),
        new ReplaceRoutineRequest(
            "Reseed Routine",
            null,
            null,
            null,
            null,
            List.of(entry(entryId, pullUp, null, null)),
            null),
        null);

    // then: full-replace semantics re-seed it from the catalogue — the client's earlier false does
    // not survive because a PUT with no previous state to compare against cannot distinguish it
    // from an entry that never carried the field
    assertThat(storedFlag(entryId)).isTrue();
  }

  private int version(UUID routineId) {
    return jdbc.queryForObject(
        "SELECT version FROM routines WHERE id = ?", Integer.class, routineId);
  }
}
