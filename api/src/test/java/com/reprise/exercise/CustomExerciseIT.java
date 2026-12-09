package com.reprise.exercise;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.fixture.AccessTokens;
import com.reprise.fixture.StagedWindow;
import com.reprise.security.JwtService;
import com.reprise.user.Role;

/**
 * The three write routes end to end against a real PostgreSQL, because every rule they enforce is a
 * fact about a row: the partial unique index decides a duplicate name, the {@code @Version} column
 * decides a stale {@code If-Match}, and the tombstone is what a delete leaves behind.
 *
 * <p>Deliberately not {@code @Transactional} — each request runs in its own transaction and several
 * assertions read the table back afterwards, so the tables are truncated around every test instead.
 *
 * <p>No login happens here: the token is minted for a stored account by {@link AccessTokens}, so
 * none of the credential limiter's three budgets is spent and the class needs no client address of
 * its own.
 *
 * <p>Every name that carries a character which cannot be seen is written into the body as a
 * <em>JSON</em> escape rather than as a Java one. A raw control character is not legal inside a
 * JSON string, so Jackson would refuse the body and answer 400 before any validation ran — the
 * right status from the wrong branch, which is the one way these tests could pass while proving
 * nothing.
 */
@AutoConfigureMockMvc
class CustomExerciseIT extends AbstractIntegrationTest {

  private static final String EMAIL = "custom-exercise@example.com";
  private static final String OTHER_EMAIL = "custom-exercise-stranger@example.com";

  private static final String EXERCISES = "/api/v1/exercises";
  private static final String ONE_EXERCISE = "/api/v1/exercises/{id}";

  private static final String NAME_NORMALIZED =
      "SELECT name_normalized FROM exercises WHERE id = ?";

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtService jwtService;
  @Autowired private TransactionTemplate transactions;

  private UUID userId;
  private UUID otherUserId;

  @BeforeEach
  void emptyTheSystemAndAdmitTwoUsers() {
    // CASCADE reaches exercises through fk_exercises_owner, so the catalogue rows go too.
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    userId = insertUser(EMAIL);
    otherUserId = insertUser(OTHER_EMAIL);
  }

  @AfterEach
  void emptyTheSystem() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_answer201WithLocation_when_creatingACustomExercise() throws Exception {
    // given: the client supplies the id, because a row created offline must keep its identity
    UUID id = UuidV7.generate();
    String body =
        """
        {"id":"%s","name":"Sled Push","equipment":"sled","category":"strength",
         "primaryMuscles":["quadriceps"]}
        """
            .formatted(id);

    // when / then
    mockMvc
        .perform(
            post(EXERCISES)
                .header("Authorization", bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isCreated())
        .andExpect(header().string("Location", EXERCISES + "/" + id))
        .andExpect(jsonPath("$.source").value("USER"))
        .andExpect(jsonPath("$.ownerId").value(userId.toString()))
        .andExpect(jsonPath("$.version").value(0))
        .andExpect(jsonPath("$.equipment").value("sled"))
        .andExpect(jsonPath("$.primaryMuscles[0]").value("quadriceps"));

    // and: the search column is derived by the server and never sent by the client
    assertThat(jdbc.queryForObject(NAME_NORMALIZED, String.class, id)).isEqualTo("sled push");
  }

  @Test
  void should_generateTheId_when_theClientSuppliesNone() throws Exception {
    // given: an assistant or a curl call has no offline identity to preserve

    // when
    String location =
        mockMvc
            .perform(
                post(EXERCISES)
                    .header("Authorization", bearer())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"name\":\"Sled Push\"}"))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getHeader("Location");

    // then: the id in the Location header names a row that exists
    UUID generated = UUID.fromString(String.valueOf(location).substring(EXERCISES.length() + 1));
    assertThat(jdbc.queryForObject(NAME_NORMALIZED, String.class, generated))
        .isEqualTo("sled push");
  }

  @Test
  void should_answer400_when_theBodyCarriesAnExternalId() throws Exception {
    // given: external_id identifies a catalogue row and must not be forgeable
    String body =
        """
        {"id":"%s","name":"Fake Catalogue Row","externalId":"Seated_Cable_Rows"}
        """
            .formatted(UuidV7.generate());

    // when / then: the field is named, so the refusal cannot be some other validation firing
    mockMvc
        .perform(
            post(EXERCISES)
                .header("Authorization", bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("externalId"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"SLED PUSH", "SL\\u00C9D  PUSH"})
  void should_answer409_when_theNameFoldsToOneTheOwnerAlreadyHas(String variant) throws Exception {
    // given: one live exercise per normalised name per owner. The two variants differ from the
    // stored name by exactly the things the fold removes and by nothing else — case, a combining
    // accent, a doubled space — so each of them reds if that part of the fold stops happening.
    // Two identical literals would collide under any fold at all and could not.
    createExercise("Sled Push");

    // when / then
    mockMvc
        .perform(
            post(EXERCISES)
                .header("Authorization", bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(bodyFor(UuidV7.generate(), variant)))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("DUPLICATE_RESOURCE"))
        .andExpect(jsonPath("$.detail").value("An exercise with that name already exists"));

    // and: the second row was never written
    assertThat(liveRowsNamed("sled push")).isEqualTo(1);
  }

  @ParameterizedTest
  @ValueSource(strings = {"\\u200B", "\\u0001"})
  void should_answer400_when_theNameCarriesAnInvisibleCharacter(String invisible) throws Exception {
    // given: the fold collapses separators, and a format character is not one. "Sled​Push"
    // renders exactly like "Sled Push" but folds to a different value, so idx_exercises_owner_name
    // would hold both and no human could tell the two exercises apart. Refused here rather than
    // absorbed into the fold, which would change every name_normalized the catalogue importer
    // writes as well.
    createExercise("Sled Push");

    // when / then
    mockMvc
        .perform(
            post(EXERCISES)
                .header("Authorization", bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(bodyFor(UuidV7.generate(), "Sled" + invisible + "Push")))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(
            jsonPath("$.detail").value("name must not contain control or invisible characters"));

    // and: the owner still holds exactly the one exercise a human can see
    assertThat(liveRowsOwned()).isEqualTo(1);
  }

  @Test
  void should_answer400_when_theNameFoldsToNothing() throws Exception {
    // given: the non-breaking space a paste from a web page carries. @NotBlank does not consider
    // it blank — String.trim() only strips characters up to U+0020 — but the fold collapses it
    // away, and NameNormalizer throws on a name that normalises to nothing. Unhandled, that throw
    // is a 500 for a request the client got wrong.

    // when / then
    mockMvc
        .perform(
            post(EXERCISES)
                .header("Authorization", bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(bodyFor(UuidV7.generate(), "\\u00A0")))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.detail").value("name must not be blank"));
  }

  @Test
  void should_allowACatalogueName_when_theUserWantsTheirOwnVariant() throws Exception {
    // given: the catalogue's contents must not constrain a user's own records — the unique index
    // is partial on owner_id IS NOT NULL for exactly this
    insertCatalogueRow("Bench Press");

    // when / then
    mockMvc
        .perform(
            post(EXERCISES)
                .header("Authorization", bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(bodyFor(UuidV7.generate(), "Bench Press")))
        .andExpect(status().isCreated());
  }

  @Test
  void should_answer409AndKeepTheirRow_when_theSuppliedIdIsAnotherUsersExercise() throws Exception {
    // given: the primary key arrives from the client, so a stranger's id is a value anyone can
    // send. It must be an insert that fails, never an update that lands on their row.
    UUID theirs = insertOwnedRow("Their Lift", otherUserId);

    // when / then: 409 from the primary key, not from the name index — the detail is the generic
    // one, which is what says the service did not mistake this for a duplicate name
    mockMvc
        .perform(
            post(EXERCISES)
                .header("Authorization", bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(bodyFor(theirs, "Mine Now")))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.detail").value("The request conflicts with existing data"));

    // and: their row is untouched — same name, same owner
    assertThat(jdbc.queryForObject(NAME_NORMALIZED, String.class, theirs)).isEqualTo("their lift");
    assertThat(
            jdbc.queryForObject(
                "SELECT owner_id::text FROM exercises WHERE id = ?", String.class, theirs))
        .isEqualTo(otherUserId.toString());
  }

  @Test
  void should_answer403_when_patchingACatalogueExercise() throws Exception {
    // given: BR-05. 403 rather than 404 — the row is globally visible, so nothing leaks
    UUID catalogueId = insertCatalogueRow("Seated Cable Rows");

    // when / then: the detail separates this refusal from CurrentUser.require's, which answers
    // 403 with the same code for a principal of the wrong type
    mockMvc
        .perform(rename(catalogueId, "0"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.detail").value("Catalogue exercises cannot be modified"));
  }

  @Test
  void should_answer404_when_patchingAnotherUsersExercise() throws Exception {
    // given: 404 and not 403 — existence must not leak
    UUID theirs = insertOwnedRow("Their Lift", otherUserId);

    // when / then: the detail separates this from the 404 an unmapped path answers with
    mockMvc
        .perform(rename(theirs, "0"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.detail").value("Exercise not found"));

    // and: nothing was written to their row
    assertThat(jdbc.queryForObject(NAME_NORMALIZED, String.class, theirs)).isEqualTo("their lift");
  }

  @Test
  void should_answer409WithTheServerVersion_when_ifMatchIsStale() throws Exception {
    // given
    UUID id = createExercise("Sled Push");

    // when / then: VERSION_CONFLICT and not DUPLICATE_RESOURCE, which shares the status
    mockMvc
        .perform(rename(id, "7"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"))
        .andExpect(jsonPath("$.serverVersion").value(0));
  }

  @Test
  void should_answer409_when_aConcurrentWriteSpendsTheSameIfMatch() throws Exception {
    // given: an exercise at version 0, and two writers both holding If-Match: 0. Both values are
    // valid — this is not a stale header. The service reads the row under READ COMMITTED, so a
    // writer that arrives while another's UPDATE is uncommitted still sees version 0 and passes
    // requireVersion. Nothing above the database can catch that; @Version at flush time is the
    // whole mechanism, and this is the race optimistic concurrency exists for.
    UUID id = createExercise("Sled Push");
    MockHttpServletRequestBuilder losing = rename(id, "0");

    try (StagedWindow<Void> winner =
        StagedWindow.open(
            transactions,
            jdbc,
            "the winning write",
            () -> {
              jdbc.update("UPDATE exercises SET version = version + 1 WHERE id = ?", id);
              return null;
            })) {
      // when: the loser loads version 0, passes the check, and blocks on the winner's row lock.
      // meet() throws rather than returning if it never blocks, so a staging that quietly stopped
      // happening fails as itself instead of degrading into two ordinary sequential patches.
      Future<MvcResult> loser =
          winner.meet("the losing patch", () -> mockMvc.perform(losing).andReturn());
      winner.release();

      // then: 409, the status the API contract promises for a conflicting conditional write.
      // ObjectOptimisticLockingFailureException extends OptimisticLockingFailureException, not
      // DataIntegrityViolationException, so with no handler naming it the loser was answered 500.
      MvcResult refused = StagedWindow.await(loser);
      assertThat(refused.getResponse().getStatus()).isEqualTo(409);
      assertThat(refused.getResponse().getContentAsString()).contains("VERSION_CONFLICT");
    }

    // and: the winner's write is what survives, and the loser's rename never landed
    assertThat(jdbc.queryForObject(NAME_NORMALIZED, String.class, id)).isEqualTo("sled push");
  }

  @Test
  void should_answer400_when_ifMatchIsMissing() throws Exception {
    // given: BR-07 makes the header mandatory
    UUID id = createExercise("Sled Push");

    // when / then
    mockMvc
        .perform(
            patch(ONE_EXERCISE, id)
                .header("Authorization", bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Sled Drag\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.detail").value("If-Match header is required"));
  }

  @Test
  void should_leaveTheAbsentFieldsAlone_when_oneFieldIsPatched() throws Exception {
    // given
    UUID id = createExercise("Sled Push");

    // when
    mockMvc
        .perform(rename(id, "0"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("Sled Drag"))
        .andExpect(jsonPath("$.equipment").value("sled"))
        .andExpect(jsonPath("$.primaryMuscles[0]").value("quadriceps"));

    // then: the fold is re-derived from the new name. Nothing in the response would show it —
    // name_normalized is an internal column no DTO carries — and a patch that forgot it would
    // leave the row findable only under the name it used to have.
    assertThat(jdbc.queryForObject(NAME_NORMALIZED, String.class, id)).isEqualTo("sled drag");
  }

  @Test
  void should_returnTheVersionTheNextWriteNeeds_when_anExerciseIsPatchedTwice() throws Exception {
    // given: the response is the only place a client learns the value BR-07 makes it send back
    UUID id = createExercise("Sled Push");

    // when: the first patch reports the version the write produced, not the one it consumed
    mockMvc
        .perform(rename(id, "0"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.version").value(1));

    // then: a second patch using that value is accepted. Mapping the response before the flush
    // would report 0 here and turn this ordinary sequence into a 409 the client cannot explain.
    // The second patch has to change something: an entity nothing dirtied is not written, so
    // Hibernate does not increment a version it had no UPDATE to put it in — re-sending "Sled
    // Drag" leaves the row at 1 and would make this assertion about the wrong thing.
    mockMvc
        .perform(renameTo(id, "1", "Sled Haul"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.version").value(2));
    assertThat(jdbc.queryForObject("SELECT version FROM exercises WHERE id = ?", Integer.class, id))
        .isEqualTo(2);
  }

  @Test
  void should_answer204AndTombstone_when_deletingAnOwnExercise() throws Exception {
    // given
    UUID id = createExercise("Sled Push");

    // when
    mockMvc
        .perform(delete(ONE_EXERCISE, id).header("Authorization", bearer()).header("If-Match", "0"))
        .andExpect(status().isNoContent());

    // then: soft delete, so the row survives for anything that references it and for the next
    // device to sync
    assertThat(
            jdbc.queryForObject(
                "SELECT deleted_at IS NOT NULL FROM exercises WHERE id = ?", Boolean.class, id))
        .isTrue();
  }

  /**
   * The four refusals {@code DELETE} makes for itself. {@code ExerciseCatalogService.delete} calls
   * {@code requireOwn} and {@code requireVersion} on its own rather than sharing a call site with
   * {@code update}, so the patch tests above prove nothing about it: delete either call and the
   * whole suite stayed green while any authenticated user could tombstone a catalogue row, a
   * stranger's exercise, or a row that had moved under them.
   */
  @Test
  void should_answer403_when_deletingACatalogueExercise() throws Exception {
    // given: BR-05. 403 rather than 404 — the row is globally visible, so nothing leaks
    UUID catalogueId = insertCatalogueRow("Seated Cable Rows");

    // when / then
    mockMvc
        .perform(remove(catalogueId, "0"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.detail").value("Catalogue exercises cannot be modified"));

    // and: a tombstone on a catalogue row would hide it from everybody, not only from the caller
    assertThat(
            jdbc.queryForObject(
                "SELECT deleted_at IS NULL FROM exercises WHERE id = ?",
                Boolean.class,
                catalogueId))
        .isTrue();
  }

  @Test
  void should_answer404_when_deletingAnotherUsersExercise() throws Exception {
    // given: 404 and not 403 — existence must not leak. This is the case that matters most: a
    // delete is not recoverable by the person who did not make it.
    UUID theirs = insertOwnedRow("Their Lift", otherUserId);

    // when / then
    mockMvc
        .perform(remove(theirs, "0"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.detail").value("Exercise not found"));

    // and: their row is still there
    assertThat(
            jdbc.queryForObject(
                "SELECT deleted_at IS NULL FROM exercises WHERE id = ?", Boolean.class, theirs))
        .isTrue();
  }

  @Test
  void should_answer409WithTheServerVersion_when_deletingWithAStaleIfMatch() throws Exception {
    // given: a row the caller owns, at version 0
    UUID id = createExercise("Sled Push");

    // when / then: VERSION_CONFLICT and not DUPLICATE_RESOURCE, which shares the status
    mockMvc
        .perform(remove(id, "7"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"))
        .andExpect(jsonPath("$.serverVersion").value(0));

    // and: nothing was tombstoned on the strength of a version the caller did not hold
    assertThat(
            jdbc.queryForObject(
                "SELECT deleted_at IS NULL FROM exercises WHERE id = ?", Boolean.class, id))
        .isTrue();
  }

  @Test
  void should_answer400_when_deletingWithNoIfMatch() throws Exception {
    // given: BR-07 makes the header mandatory on every conditional write, delete included
    UUID id = createExercise("Sled Push");

    // when / then
    mockMvc
        .perform(delete(ONE_EXERCISE, id).header("Authorization", bearer()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.detail").value("If-Match header is required"));
  }

  @Test
  void should_freeTheName_when_theExerciseIsDeleted() throws Exception {
    // given: the unique index is partial on deleted_at IS NULL
    UUID id = createExercise("Sled Push");
    mockMvc
        .perform(delete(ONE_EXERCISE, id).header("Authorization", bearer()).header("If-Match", "0"))
        .andExpect(status().isNoContent());

    // when / then
    mockMvc
        .perform(
            post(EXERCISES)
                .header("Authorization", bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(bodyFor(UuidV7.generate(), "Sled Push")))
        .andExpect(status().isCreated());
  }

  /** A patch that renames, which is the shape every refusal above is driven through. */
  private MockHttpServletRequestBuilder rename(UUID id, String ifMatch) {
    return renameTo(id, ifMatch, "Sled Drag");
  }

  /** The delete equivalent, which reaches the same two guards through its own calls to them. */
  private MockHttpServletRequestBuilder remove(UUID id, String ifMatch) {
    return delete(ONE_EXERCISE, id).header("Authorization", bearer()).header("If-Match", ifMatch);
  }

  private MockHttpServletRequestBuilder renameTo(UUID id, String ifMatch, String name) {
    return patch(ONE_EXERCISE, id)
        .header("Authorization", bearer())
        .header("If-Match", ifMatch)
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"name\":\"%s\"}".formatted(name));
  }

  private UUID createExercise(String name) throws Exception {
    UUID id = UuidV7.generate();
    mockMvc
        .perform(
            post(EXERCISES)
                .header("Authorization", bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(bodyFor(id, name)))
        .andExpect(status().isCreated());
    return id;
  }

  private static String bodyFor(UUID id, String name) {
    return """
        {"id":"%s","name":"%s","equipment":"sled","primaryMuscles":["quadriceps"]}
        """
        .formatted(id, name);
  }

  private String bearer() {
    return "Bearer " + AccessTokens.forStoredUser(jdbc, jwtService, userId, EMAIL, Role.USER);
  }

  private Integer liveRowsNamed(String nameNormalized) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM exercises WHERE name_normalized = ? AND deleted_at IS NULL",
        Integer.class,
        nameNormalized);
  }

  private Integer liveRowsOwned() {
    return jdbc.queryForObject(
        "SELECT count(*) FROM exercises WHERE owner_id = ? AND deleted_at IS NULL",
        Integer.class,
        userId);
  }

  private UUID insertCatalogueRow(String name) {
    return insertRow(name, null, ExerciseSource.FREE_EXERCISE_DB);
  }

  private UUID insertOwnedRow(String name, UUID ownerId) {
    return insertRow(name, ownerId, ExerciseSource.USER);
  }

  /**
   * The version is written rather than left to the column default, which V9 already sets to 0 for
   * exactly the reason these rows exist — so this changes nothing about the row and states at the
   * fixture the value every {@code If-Match} below has to match.
   */
  private UUID insertRow(String name, UUID ownerId, ExerciseSource source) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO exercises (id, owner_id, name, name_normalized, source, version) "
            + "VALUES (?, CAST(? AS uuid), ?, ?, ?, 0)",
        id,
        ownerId,
        name,
        NameNormalizer.normalize(name),
        source.name());
    return id;
  }

  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Custom Exercise Probe");
    return id;
  }
}
