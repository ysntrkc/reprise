package com.reprise.exercise;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;

/**
 * The array and jsonb columns are the first of their kind in this codebase. A mapping that
 * disagrees with the column type fails {@code ddl-auto: validate} at context startup, so this class
 * failing to load at all is itself the signal.
 *
 * <p>The last three tests are not about mapping. {@code SchemaMigrationIT} asserts {@code
 * idx_exercises_owner_name} by matching order-independent substrings of its {@code indexdef}, and
 * {@code WHERE owner_id IS NOT NULL OR deleted_at IS NULL} satisfies every one of them. Only rows
 * can tell the two predicates apart, and rows need an entity, which is why the behavioural half of
 * that guard lives here.
 *
 * <p>The half that separates them is the tombstone, not the owner. Swapping the AND for an OR keeps
 * a soft-deleted row in the index, so an owner could never reuse a name they had deleted — {@link
 * #should_freeTheNameAgain_when_theOwnersExerciseIsSoftDeleted()} is the one assertion here that
 * reds under that predicate and greens under this one, and it was written against the mutation to
 * prove it. The catalogue half cannot discriminate: PostgreSQL treats NULLs as distinct in a unique
 * index, so two rows with a null {@code owner_id} never collide whatever the predicate says. {@link
 * #should_admitTwoExercisesWithTheSameName_when_neitherHasAnOwner()} still earns its place — it
 * pins the permission itself, which a later {@code NULLS NOT DISTINCT} or a unique index on {@code
 * name_normalized} alone would take away.
 */
@Transactional
class ExerciseMappingIT extends AbstractIntegrationTest {

  private static final Instant TOMBSTONED_AT = Instant.parse("2026-08-12T09:00:00Z");

  private static final String NULL_ARRAY_COUNT =
      "SELECT count(*) FROM exercises WHERE id = ? "
          + "AND (primary_muscles IS NULL OR secondary_muscles IS NULL OR image_paths IS NULL)";

  private static final String SCALAR_COLUMNS =
      "SELECT external_id, force, level, mechanic, equipment, category "
          + "FROM exercises WHERE id = ?";

  private static final String LIVE_CATALOGUE_ROWS =
      "SELECT count(*) FROM exercises "
          + "WHERE name_normalized = ? AND owner_id IS NULL AND deleted_at IS NULL";

  @Autowired private ExerciseRepository exerciseRepository;
  @Autowired private EntityManager entityManager;
  @Autowired private JdbcTemplate jdbc;

  @Test
  void should_roundTripEveryColumn_when_anExerciseIsSaved() {
    // given: every scalar gets a value no other column here could hold. Six same-shaped varchars
    // sitting next to each other are exactly what a wrong @Column(name = …) cross-wires without
    // ddl-auto noticing — they are all nullable and three of them are the same width — and Task
    // 10's importer writes free-exercise-db straight into them, so a swap would land as corrupted
    // catalogue data. Distinct values are what makes the swap visible; six fields set to "x"
    // survive it.
    Exercise exercise = catalogueExercise("Seated Cable Rows");
    exercise.setExternalId("Seated_Cable_Rows");
    exercise.setForce("pull");
    exercise.setLevel("beginner");
    exercise.setMechanic("compound");
    exercise.setEquipment("cable");
    exercise.setCategory("strength");
    exercise.setPrimaryMuscles(List.of("middle back"));
    exercise.setSecondaryMuscles(List.of("biceps", "lats"));
    exercise.setInstructions(List.of("Sit down.", "Pull the handle to your torso."));
    exercise.setImagePaths(List.of("Seated_Cable_Rows/0.jpg"));

    // when: cleared before reading back, so the assertions below are answered by PostgreSQL and
    // not by the instance still sitting in the persistence context. Without the clear this test
    // proves only that the INSERT was accepted — the text[] and jsonb *read* paths would go
    // unexercised until the first search endpoint met them
    Exercise saved = exerciseRepository.saveAndFlush(exercise);
    entityManager.clear();
    Exercise reloaded = exerciseRepository.findById(saved.getId()).orElseThrow();

    // then
    assertThat(reloaded.getPrimaryMuscles()).containsExactly("middle back");
    assertThat(reloaded.getSecondaryMuscles()).containsExactly("biceps", "lats");
    assertThat(reloaded.getInstructions()).hasSize(2).first().isEqualTo("Sit down.");
    assertThat(reloaded.getImagePaths()).containsExactly("Seated_Cable_Rows/0.jpg");
    assertThat(reloaded.getName()).isEqualTo("Seated Cable Rows");
    assertThat(reloaded.getNameNormalized()).isEqualTo("seated cable rows");
    assertThat(reloaded.getExternalId()).isEqualTo("Seated_Cable_Rows");
    assertThat(reloaded.getForce()).isEqualTo("pull");
    assertThat(reloaded.getLevel()).isEqualTo("beginner");
    assertThat(reloaded.getMechanic()).isEqualTo("compound");
    assertThat(reloaded.getEquipment()).isEqualTo("cable");
    assertThat(reloaded.getCategory()).isEqualTo("strength");
    assertThat(reloaded.getOwnerId()).isNull();
    assertThat(reloaded.getSource()).isEqualTo(ExerciseSource.FREE_EXERCISE_DB);
    assertThat(reloaded.getVersion()).isZero();
    assertThat(reloaded.getCreatedAt()).isNotNull();

    // and: the same six values read through a channel that does not share the mapping. Everything
    // above goes out and comes back through the entity, so swapping the @Column names of two
    // like-typed fields is invisible there — the write and the read are wrong in the same
    // direction and cancel. It is not invisible to anyone else: the importer's native queries, the
    // search endpoint's SQL and every other client see a row whose force is its level. Verified by
    // running exactly that swap, which the assertions above survive and this one does not.
    assertThat(jdbc.queryForMap(SCALAR_COLUMNS, saved.getId()))
        .containsExactlyInAnyOrderEntriesOf(
            Map.of(
                "external_id", "Seated_Cable_Rows",
                "force", "pull",
                "level", "beginner",
                "mechanic", "compound",
                "equipment", "cable",
                "category", "strength"));
  }

  @Test
  void should_defaultTheArraysToEmpty_when_noMusclesAreSet() {
    // given: the columns are NOT NULL DEFAULT '{}', so an unset list must not reach the database
    // as null
    Exercise exercise = catalogueExercise("Standing Calf Raise");

    // when
    Exercise saved = exerciseRepository.saveAndFlush(exercise);

    // then: read back rather than re-read from the instance, or this asserts the field
    // initialiser and never touches the column it is about
    assertThat(jdbc.queryForObject(NULL_ARRAY_COUNT, Integer.class, saved.getId())).isZero();
    entityManager.clear();
    Exercise reloaded = exerciseRepository.findById(saved.getId()).orElseThrow();
    assertThat(reloaded.getPrimaryMuscles()).isEmpty();
    assertThat(reloaded.getImagePaths()).isEmpty();
  }

  @Test
  void should_holdNullInstructions_when_theFeedSuppliesNone() {
    // given: instructions is the one nullable structured column
    Exercise exercise = catalogueExercise("Mystery Lift");
    exercise.setInstructions(null);

    // when
    Exercise saved = exerciseRepository.saveAndFlush(exercise);
    entityManager.clear();

    // then: null in the column comes back as null, not as an empty list or a JSON null node
    Exercise reloaded = exerciseRepository.findById(saved.getId()).orElseThrow();
    assertThat(reloaded.getInstructions()).isNull();
  }

  @Test
  void should_writeDefaultKindToItsOwnColumn_when_categoryIsAlsoSet() {
    // given: these two values would both look valid if their varchar mappings were crossed
    Exercise exercise = catalogueExercise("Standing Forward Fold");
    exercise.setCategory("stretching");
    exercise.setDefaultKind(ExerciseKind.HOLD);

    // when
    Exercise saved = exerciseRepository.saveAndFlush(exercise);

    // then: jdbc reads the named columns rather than repeating the entity's mapping
    Map<String, Object> row =
        jdbc.queryForMap(
            "SELECT category, default_kind FROM exercises WHERE id = ?", saved.getId());
    assertThat(row.get("category")).isEqualTo("stretching");
    assertThat(row.get("default_kind")).isEqualTo("HOLD");
  }

  @Test
  void should_writeEachLicenceFieldToItsOwnColumn_when_aWgerRowIsSaved() {
    // given: license_code and source_url are adjacent same-typed columns; swapped @Column names
    // would pass ddl-auto validation and every read through the entity
    Exercise row = catalogueRow(ExerciseSource.WGER);
    row.setLicenseCode("CC-BY-SA-4.0");
    row.setLicenseAuthor("deusinvictus; Alice");
    row.setSourceUrl("https://wger.de/exercise/9/view/");

    // when
    Exercise saved = exerciseRepository.saveAndFlush(row);

    // then
    assertThat(
            jdbc.queryForMap(
                "SELECT license_code, license_author, source_url FROM exercises WHERE id = ?",
                saved.getId()))
        .containsEntry("license_code", "CC-BY-SA-4.0")
        .containsEntry("license_author", "deusinvictus; Alice")
        .containsEntry("source_url", "https://wger.de/exercise/9/view/");
  }

  @Test
  void should_rejectASecondExerciseWithTheSameName_when_oneOwnerHoldsBoth() {
    // given: idx_exercises_owner_name, exercised rather than read
    UUID ownerId = insertUser("duplicate-name@example.com");
    exerciseRepository.saveAndFlush(ownedExercise(ownerId, "Bench Press"));

    // when / then: named, not merely typed — an unrelated constraint firing first would satisfy a
    // bare isInstanceOf and leave this index unguarded. The second literal is deliberately not the
    // first: two identical strings collide under any fold at all, including none, so a pair of
    // them says nothing about the fold that produced the column. This one differs only by case and
    // a doubled space, which is to say only by things NameNormalizer removes.
    assertThatThrownBy(
            () -> exerciseRepository.saveAndFlush(ownedExercise(ownerId, "BENCH  PRESS")))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasMessageContaining("idx_exercises_owner_name");
  }

  @Test
  void should_admitTwoExercisesWithTheSameName_when_neitherHasAnOwner() {
    // given: the catalogue repeats names across equipment variants, and a personal "Bench Press"
    // beside the catalogue's is legitimate
    Exercise first = catalogueExercise("Bench Press");
    Exercise second = catalogueExercise("Bench Press");

    // when / then: the count is read back through jdbc, so it says two ownerless rows carry that
    // name in the table. Asserting second.getOwnerId() instead would only restate how the fixture
    // built the object, which no change to the schema or the mapping could falsify.
    exerciseRepository.saveAndFlush(first);
    assertThatCode(() -> exerciseRepository.saveAndFlush(second)).doesNotThrowAnyException();
    assertThat(jdbc.queryForObject(LIVE_CATALOGUE_ROWS, Integer.class, "bench press")).isEqualTo(2);
  }

  @Test
  void should_freeTheNameAgain_when_theOwnersExerciseIsSoftDeleted() {
    // given: an owner's exercise, tombstoned rather than removed — a delete performed offline has
    // to propagate, so the row stays
    UUID ownerId = insertUser("reused-name@example.com");
    Exercise deleted = exerciseRepository.saveAndFlush(ownedExercise(ownerId, "Bench Press"));
    deleted.setDeletedAt(TOMBSTONED_AT);
    exerciseRepository.saveAndFlush(deleted);

    // when / then: this is the assertion that tells the index's predicate apart from a plausible
    // wrong one. Swap its AND for an OR and a tombstoned row stays in the index, so the owner can
    // never use that name again; SchemaMigrationIT's substring check reads both the same.
    assertThatCode(() -> exerciseRepository.saveAndFlush(ownedExercise(ownerId, "Bench Press")))
        .doesNotThrowAnyException();
  }

  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Exercise Probe");
    return id;
  }

  private static Exercise catalogueExercise(String name) {
    Exercise exercise = new Exercise();
    exercise.setId(UuidV7.generate());
    exercise.setName(name);
    // Through the normaliser rather than a lowercase stand-in: the two uniqueness tests below are
    // about a unique index on name_normalized, so they have to collide on the value production
    // actually writes. A local fold agrees with it only while normalising means lowercasing.
    exercise.setNameNormalized(NameNormalizer.normalize(name));
    exercise.setSource(ExerciseSource.FREE_EXERCISE_DB);
    return exercise;
  }

  private static Exercise ownedExercise(UUID ownerId, String name) {
    Exercise exercise = catalogueExercise(name);
    exercise.setOwnerId(ownerId);
    exercise.setSource(ExerciseSource.USER);
    return exercise;
  }

  private static Exercise catalogueRow(ExerciseSource source) {
    Exercise exercise = catalogueExercise("Licence Probe");
    exercise.setSource(source);
    return exercise;
  }
}
