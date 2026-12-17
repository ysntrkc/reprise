package com.reprise.routine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.routine.dto.request.CreateRoutineRequest;
import com.reprise.routine.dto.request.PatchRoutineRequest;
import com.reprise.routine.dto.request.RoutineExerciseFields;
import com.reprise.routine.dto.response.RoutineDetailResponse;
import com.reprise.routine.dto.response.RoutineExerciseResponse;
import com.reprise.routine.dto.response.RoutineSummaryResponse;
import com.reprise.security.CurrentUser;
import com.reprise.user.Role;

/**
 * The patch path against real PostgreSQL: which columns a partial update writes, which it leaves
 * standing, and what it costs in {@code version}.
 *
 * <p>Read <b>by column through {@link JdbcTemplate}</b> after {@link EntityManager#clear()}, for a
 * reason specific to this route. The interesting claim about a patch is a negative one — that a
 * field the client did not name was not written — and the entity cannot make it: a description the
 * service blanked and a description that was null all along are the same object graph. Only the row
 * can distinguish "unchanged" from "rewritten with the same value", through {@code version}.
 */
@AutoConfigureMockMvc
class RoutinePatchIT extends AbstractIntegrationTest {

  @Autowired private RoutineService routineService;
  @Autowired private EntityManager entityManager;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private MockMvc mockMvc;

  @BeforeEach
  void truncateUsersBefore() {
    jdbc.execute("TRUNCATE users CASCADE");
  }

  @AfterEach
  void truncateUsersAfter() {
    jdbc.execute("TRUNCATE users CASCADE");
  }

  private static final Instant CLIENT_UPDATED_AT = Instant.parse("2026-08-14T06:30:00Z");

  // Copied from RoutineReplaceIT, itself copied from CustomExerciseIT:604, with only the probe's
  // display name changed — AbstractIntegrationTest supplies neither jdbc nor this helper.
  private UUID insertPlace(UUID ownerId, String name) {
    UUID id = UuidV7.generate();
    jdbc.update("INSERT INTO places (id, owner_id, name) VALUES (?, ?, ?)", id, ownerId, name);
    return id;
  }

  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Routine Patch Probe");
    return id;
  }

  @Test
  void should_clearTheStampAndItsVersion_when_aDirectPutOmitsTheStamp() throws Exception {
    // Given
    String email = uniqueEmail("routine-stamp-put");
    UUID owner = insertUser(email);
    UUID id = UuidV7.generate();
    routineService.create(
        owner,
        new CreateRoutineRequest(id, "Before", null, null, CLIENT_UPDATED_AT, List.of()),
        null);
    int stampedVersion = version(id);
    assertThat(jdbc.queryForMap("SELECT * FROM routines WHERE id = ?", id))
        .containsEntry("client_updated_at", Timestamp.from(CLIENT_UPDATED_AT))
        .containsEntry("client_stamp_version", stampedVersion);

    // When
    var token =
        new UsernamePasswordAuthenticationToken(
            new CurrentUser(owner, email, Role.USER), null, List.of());
    mockMvc
        .perform(
            put("/api/v1/routines/{id}", id)
                .with(authentication(token))
                .header("If-Match", String.valueOf(stampedVersion))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                {"name":"After"}
                """))
        .andExpect(status().isOk());

    // Then
    assertThat(jdbc.queryForMap("SELECT * FROM routines WHERE id = ?", id))
        .containsEntry("client_updated_at", null)
        .containsEntry("client_stamp_version", null);
  }

  @Test
  void should_keepTheStampVersion_when_aStampedPatchChangesNothing() throws Exception {
    // Given: a replace stamped T, then an unstamped patch that moves the row on.
    String email = uniqueEmail("routine-stamp-echo");
    UUID owner = insertUser(email);
    UUID id = UuidV7.generate();
    routineService.create(owner, minimal(id, "Before"), null);
    var token =
        new UsernamePasswordAuthenticationToken(
            new CurrentUser(owner, email, Role.USER), null, List.of());
    mockMvc
        .perform(
            put("/api/v1/routines/{id}", id)
                .with(authentication(token))
                .header("If-Match", String.valueOf(version(id)))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"name\":\"Stamped\",\"clientUpdatedAt\":\"%s\"}"
                        .formatted(CLIENT_UPDATED_AT)))
        .andExpect(status().isOk());
    int stampedVersion = version(id);
    routineService.patch(
        owner, id, stampedVersion, new PatchRoutineRequest("Moved on", null, null, null, null));
    int moved = version(id);

    // When: a patch that only echoes the old stamp, so it changes nothing.
    mockMvc
        .perform(
            patch("/api/v1/routines/{id}", id)
                .with(authentication(token))
                .header("If-Match", String.valueOf(moved))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"clientUpdatedAt\":\"%s\"}".formatted(CLIENT_UPDATED_AT)))
        .andExpect(status().isOk());

    // Then: the old stamp still names the version it wrote, not the one an unstamped write made.
    assertThat(jdbc.queryForMap("SELECT * FROM routines WHERE id = ?", id))
        .containsEntry("version", moved)
        .containsEntry("client_updated_at", Timestamp.from(CLIENT_UPDATED_AT))
        .containsEntry("client_stamp_version", stampedVersion);
  }

  @Test
  void should_writeOnlyTheColumnTheRequestNames_when_patching() {
    // given: a routine with every field populated, so any column the patch blanks is visible
    UUID owner = insertUser("routine-patch-narrow@example.com");
    UUID routineId = UuidV7.generate();
    UUID placeId = insertPlace(owner, "Gym");
    routineService.create(
        owner,
        new CreateRoutineRequest(
            routineId, "Push Day", "Chest and triceps", placeId, CLIENT_UPDATED_AT, List.of()),
        null);

    int stampedVersion = version(routineId);

    // when: only the name is named
    routineService.patch(
        owner,
        routineId,
        version(routineId),
        new PatchRoutineRequest("Push Day II", null, null, null, null));
    entityManager.clear();

    // then: the other four columns still hold what create wrote. A patch that treated an absent
    // field as a blanking instruction would have wiped a description, a place and a client
    // mutation time the request never mentioned, and answered 200.
    Map<String, Object> row = jdbc.queryForMap("SELECT * FROM routines WHERE id = ?", routineId);
    assertThat(row.get("name")).isEqualTo("Push Day II");
    assertThat(row.get("description")).isEqualTo("Chest and triceps");
    assertThat(row.get("place_id")).isEqualTo(placeId);
    assertThat(row.get("is_archived")).isEqualTo(false);
    assertThat(((Timestamp) row.get("client_updated_at")).toInstant()).isEqualTo(CLIENT_UPDATED_AT);
    assertThat(row)
        .containsEntry("client_stamp_version", stampedVersion)
        .containsEntry("version", stampedVersion + 1);
  }

  @Test
  void should_unarchiveTheRoutine_when_theRequestNamesArchivedFalse() {
    // given: an archived routine. `archived` is a boxed Boolean exactly so that this request is
    // distinguishable from one that omits the flag — an implementation reading it as
    // `Boolean.TRUE.equals(...)`, or skipping anything falsy, leaves the routine archived for good
    // and there is no other route back: PUT would take the exercise list with it.
    UUID owner = insertUser("routine-patch-unarchive@example.com");
    UUID routineId = UuidV7.generate();
    routineService.create(owner, minimal(routineId, "Winter Block"), null);
    routineService.patch(
        owner,
        routineId,
        version(routineId),
        new PatchRoutineRequest(null, null, null, true, null));
    entityManager.clear();
    assertThat(archived(routineId)).isTrue();

    // when
    routineService.patch(
        owner,
        routineId,
        version(routineId),
        new PatchRoutineRequest(null, null, null, false, null));
    entityManager.clear();

    // then
    assertThat(archived(routineId)).isFalse();

    // and the routine is back on a default page, which is what un-archiving is for
    assertThat(routineService.list(owner, new RoutineSearchCriteria(false, null, 0)).items())
        .extracting(RoutineSummaryResponse::id)
        .contains(routineId);
  }

  @Test
  void should_leaveTheExerciseListUntouched_when_patching() {
    // given: a routine with two exercises. PatchRoutineRequest carries no list at all, so nothing
    // in the payload could describe them — what is asserted here is that the write path does not
    // touch them on its own initiative, and that the response still reports them in order.
    UUID owner = insertUser("routine-patch-children@example.com");
    UUID routineId = UuidV7.generate();
    UUID first = UuidV7.generate();
    UUID second = UuidV7.generate();
    routineService.create(
        owner,
        new CreateRoutineRequest(
            routineId,
            "Pull Day",
            null,
            null,
            null,
            List.of(entry(first, "Chin Up", (short) 0), entry(second, "Face Pull", (short) 1))),
        null);
    List<Map<String, Object>> before = children(routineId);

    // when
    RoutineDetailResponse response =
        routineService.patch(
            owner,
            routineId,
            version(routineId),
            new PatchRoutineRequest("Pull Day II", null, null, null, null));
    entityManager.clear();

    // then: the child rows are byte-for-byte what they were, versions included — a tombstone, a
    // re-order or an idle rewrite would all move something here
    assertThat(children(routineId)).isEqualTo(before);

    // and the response carries them, in order, because a patch answers with the whole routine
    assertThat(response.exercises())
        .extracting(RoutineExerciseResponse::id)
        .containsExactly(first, second);
  }

  /**
   * The patch's version delta, measured rather than assumed: <b>+1</b> when a field changes.
   * Hibernate's own dirty check raises it at the flush, and nothing forces it — unlike {@code
   * replace}, whose entire effect can live in the children and which therefore forces the increment
   * and moves by +1 or +2.
   */
  @Test
  void should_moveTheVersionByOne_when_aPatchChangesAField() {
    // given
    UUID owner = insertUser("routine-patch-version@example.com");
    UUID routineId = UuidV7.generate();
    routineService.create(owner, minimal(routineId, "Before"), null);
    int held = version(routineId);

    // when
    RoutineDetailResponse response =
        routineService.patch(
            owner, routineId, held, new PatchRoutineRequest("After", null, null, null, null));

    // then: and the response carries the row's own value, so the client's next If-Match is the one
    // the server will accept
    assertThat(version(routineId)).isEqualTo(held + 1);
    assertThat(response.version()).isEqualTo(version(routineId));
  }

  /**
   * The other half of the measurement, and the reason {@code patch} does not force the version up:
   * a patch that names a field but sets it to the value already stored leaves {@code routines}
   * clean, Hibernate writes no {@code UPDATE}, and the version stands still — <b>delta 0</b>.
   *
   * <p>That is harmless here and would not have been in {@code replace}. A patch cannot reach a
   * child, so a routine row nothing dirtied is a routine nothing changed, and the caller's {@code
   * If-Match} is still an honest description of what they hold. {@code replace} forces the
   * increment precisely because its whole effect can live in the exercise list, where the routine's
   * version cannot see it.
   */
  @Test
  void should_leaveTheVersionStandingStill_when_aPatchChangesNothing() {
    // given: a routine, and a patch naming its name — the value it already has
    UUID owner = insertUser("routine-patch-noop@example.com");
    UUID routineId = UuidV7.generate();
    routineService.create(owner, minimal(routineId, "Same Name"), null);
    int held = version(routineId);

    // when
    RoutineDetailResponse response =
        routineService.patch(
            owner, routineId, held, new PatchRoutineRequest("Same Name", null, null, null, null));

    // then
    assertThat(version(routineId)).isEqualTo(held);
    assertThat(response.version()).isEqualTo(held);

    // and the version the client came in with is still spendable, because nothing spent it
    assertThat(
            routineService
                .patch(
                    owner,
                    routineId,
                    held,
                    new PatchRoutineRequest("Renamed", null, null, null, null))
                .version())
        .isEqualTo(held + 1);
  }

  private List<Map<String, Object>> children(UUID routineId) {
    return jdbc.queryForList(
        "SELECT id, order_index, custom_name, version, deleted_at FROM routine_exercises"
            + " WHERE routine_id = ? ORDER BY order_index",
        routineId);
  }

  private boolean archived(UUID routineId) {
    return Boolean.TRUE.equals(
        jdbc.queryForObject(
            "SELECT is_archived FROM routines WHERE id = ?", Boolean.class, routineId));
  }

  private int version(UUID routineId) {
    return jdbc.queryForObject(
        "SELECT version FROM routines WHERE id = ?", Integer.class, routineId);
  }

  private static CreateRoutineRequest minimal(UUID routineId, String name) {
    return new CreateRoutineRequest(routineId, name, null, null, null, List.of());
  }

  private static RoutineExerciseFields entry(UUID id, String customName, Short orderIndex) {
    return new RoutineExerciseFields(
        id,
        null,
        customName,
        orderIndex,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null);
  }
}
