package com.reprise.place;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.fixture.AccessTokens;
import com.reprise.security.JwtService;
import com.reprise.user.Role;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * {@code PlaceSyncHandler}'s round trip through the real push path, over the real filter chain —
 * the place analogue of {@code SyncPushValidationIT}, which is why this lives here rather than in
 * {@code com.reprise.sync}: both {@code SyncService} and {@code SyncController} are package-private
 * there, and {@code POST /sync/push} is the only door in from another package.
 *
 * <p>Scoped to the two cases the fourth sync type is new about: a client-generated id surviving the
 * trip, and the version check running only after ownership is confirmed — a place belonging to
 * another user must read as {@code FORBIDDEN}, never {@code VERSION_MISMATCH}, or the response
 * itself would confirm the row exists to a caller with no business knowing that.
 *
 * <p>Deliberately not {@code @Transactional}: {@code MutationApplier} commits its own {@code
 * REQUIRES_NEW} transaction per mutation, and a test-owned transaction around the call would hide
 * that behind its own rollback at the end of the test, exactly as {@code SyncPushValidationIT}'s
 * own javadoc records. Cleanup is an explicit truncate.
 */
@AutoConfigureMockMvc
class PlaceSyncIT extends AbstractIntegrationTest {

  private static final String PUSH = "/api/v1/sync/push";
  private static final String CLIENT_TIME = "2026-09-05T06:00:00Z";

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtService jwtService;
  @Autowired private ObjectMapper objectMapper;

  private UUID userId;
  private String email;

  @BeforeEach
  void emptyTheSystemAndAdmitAUser() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    email = uniqueEmail("place-sync");
    userId = insertUser(email);
  }

  @AfterEach
  void truncateUsers() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_reportTheStampVersion_when_aLostPlaceUpdateIsReplayed() throws Exception {
    // Given: the push was applied but its response never reached the client.
    UUID placeId = seedPlace(userId, "Gym");
    ObjectNode update = placeMutation(placeId, 0, "Iron Vault");
    push(update)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.applied[0]").value(placeId.toString()));

    // When / Then
    push(update)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.conflicts.length()").value(1))
        .andExpect(jsonPath("$.conflicts[0].reason").value("VERSION_MISMATCH"))
        .andExpect(jsonPath("$.conflicts[0].serverVersion").value(1))
        .andExpect(jsonPath("$.conflicts[0].stampVersion").value(1))
        .andExpect(jsonPath("$.conflicts[0].serverPayload.clientUpdatedAt").value(CLIENT_TIME));
  }

  @Test
  void should_applyAnOfflineCreatedPlace_when_itArrivesThroughThePush() throws Exception {
    // given: a place the client named while offline, with its own UUIDv7
    UUID placeId = UuidV7.generate();

    // when: pushed with baseVersion null, asserting the row is new
    push(placeMutation(placeId, null, "Iron Vault"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.conflicts").isEmpty())
        .andExpect(jsonPath("$.applied.length()").value(1));

    // then: the id the client chose is the id the server stores — that is the whole point of
    // client-generated keys, and a server that reassigned one would orphan every local
    // reference to it.
    assertThat(jdbc.queryForObject("SELECT name FROM places WHERE id = ?", String.class, placeId))
        .isEqualTo("Iron Vault");
  }

  @Test
  void should_raiseAVersionMismatch_when_twoDevicesRenameTheSamePlace() throws Exception {
    // given: a place at version 0 on the server, renamed once already
    UUID placeId = seedPlace(userId, "Gym");
    push(placeMutation(placeId, 0, "Iron Vault")).andExpect(status().isOk());

    // when: a second device pushes against the version it last saw
    ResultActions response = push(placeMutation(placeId, 0, "The Shed"));

    // then: refused, not silently overwritten, and the client is told where the server is — sync
    // is the one place CLAUDE.md names as sending both copies inline, so the conflict must carry
    // the server's version and its whole payload, not just a bare reason
    response
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.conflicts[0].reason").value("VERSION_MISMATCH"))
        .andExpect(jsonPath("$.conflicts[0].serverVersion").value(1))
        .andExpect(jsonPath("$.conflicts[0].serverPayload.name").value("Iron Vault"))
        .andExpect(jsonPath("$.conflicts[0].serverPayload.archived").value(false));
  }

  @Test
  void should_persistArchived_when_anExistingPlaceIsArchivedThroughThePush() throws Exception {
    // given: a live place at version 0, not yet archived
    UUID placeId = seedPlace(userId, "Gym");

    // when: the client archives it — the wire field is "archived", the same name PlaceResponse's
    // own record component uses (and the same name RoutineDetailResponse/PatchRoutineRequest use
    // for the identical concept), not the database column "is_archived"
    push(placeMutation(placeId, 0, "Gym", true)).andExpect(status().isOk());

    // then: read back through jdbc, not through an entity this test's own transaction already
    // holds — a fallback that quietly re-applied the row's stale in-memory value would still pass
    // an assertion made against that same entity
    Boolean archived =
        jdbc.queryForObject("SELECT is_archived FROM places WHERE id = ?", Boolean.class, placeId);
    assertThat(archived).isTrue();
  }

  @Test
  void should_persistArchived_when_anOfflineCreatedPlaceArrivesAlreadyArchived() throws Exception {
    // given: a place the client created and archived before it ever reached the server
    UUID placeId = UuidV7.generate();

    // when
    push(placeMutation(placeId, null, "Iron Vault", true)).andExpect(status().isOk());

    // then
    Boolean archived =
        jdbc.queryForObject("SELECT is_archived FROM places WHERE id = ?", Boolean.class, placeId);
    assertThat(archived).isTrue();
  }

  /**
   * Pins the wire contract, not the implementation. A payload that omits {@code archived} leaves
   * the row's flag alone rather than resetting it — a rename-only mutation must not silently
   * un-archive a place.
   *
   * <p>Predates Task 7's rebinding of the push path onto {@link
   * com.reprise.place.dto.request.UpdatePlaceRequest}, kept unmodified across it as its own
   * regression guard: {@code request.archived() == null} now leaves the flag alone, the boxed
   * {@code Boolean} making the omission this test drives distinguishable from an explicit {@code
   * false} in a way the earlier string-keyed {@code payload.has("archived")} reader could not prove
   * any differently — see {@link com.reprise.place.dto.request.UpdatePlaceRequest}'s own javadoc
   * for that history.
   */
  @Test
  void should_leaveTheFlagAlone_when_aPushOmitsArchivedEntirely() throws Exception {
    // given: an archived place
    UUID placeId = seedPlace(userId, "Gym");
    jdbc.update("UPDATE places SET is_archived = true WHERE id = ?", placeId);

    // when: a rename that says nothing about archiving
    ObjectNode renameOnly = placeMutation(placeId, 0, "Iron Vault");
    ((ObjectNode) renameOnly.get("payload")).remove("archived");
    push(renameOnly).andExpect(status().isOk());

    // then: still archived, and renamed
    assertThat(
            jdbc.queryForObject(
                "SELECT is_archived FROM places WHERE id = ?", Boolean.class, placeId))
        .isTrue();
    assertThat(jdbc.queryForObject("SELECT name FROM places WHERE id = ?", String.class, placeId))
        .isEqualTo("Iron Vault");
  }

  @Test
  void should_rejectAsMalformed_when_aPushNameIsBlank() throws Exception {
    // given: a place the client tries to create with a blank name — places has no CHECK on
    // name, so today this persists rather than being refused
    UUID placeId = UuidV7.generate();

    // when
    ResultActions response = push(placeMutation(placeId, null, "   "));

    // then: refused permanently, and never written
    response
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.conflicts[0].reason").value("MALFORMED"))
        .andExpect(jsonPath("$.applied.length()").value(0));
    assertThat(
            jdbc.queryForObject("SELECT COUNT(*) FROM places WHERE id = ?", Integer.class, placeId))
        .isZero();
  }

  @Test
  void should_rejectAsMalformed_when_anUpdatePushOmitsName() throws Exception {
    // given: a live place at version 0
    UUID placeId = seedPlace(userId, "Gym");

    // when: an update mutation whose payload carries no "name" field at all — today this calls
    // setName(null), dies at flush, and is reported APPLY_FAILED, which ConflictReason's own
    // javadoc classifies as transient, so a client retries a permanent refusal forever
    ObjectNode noName = placeMutation(placeId, 0, "irrelevant");
    ((ObjectNode) noName.get("payload")).remove("name");
    ResultActions response = push(noName);

    // then: MALFORMED, permanent — and the row is untouched
    response
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.conflicts[0].reason").value("MALFORMED"));
    assertThat(jdbc.queryForObject("SELECT name FROM places WHERE id = ?", String.class, placeId))
        .isEqualTo("Gym");
  }

  @Test
  void should_unarchive_when_aPushSetsArchivedExplicitlyFalse() throws Exception {
    // given: an archived place
    UUID placeId = seedPlace(userId, "Gym");
    jdbc.update("UPDATE places SET is_archived = true WHERE id = ?", placeId);

    // when: an explicit archived:false — distinct from should_leaveTheFlagAlone's omitted field,
    // and the pair no test could make before the boxed Boolean existed
    push(placeMutation(placeId, 0, "Gym", false)).andExpect(status().isOk());

    // then: genuinely un-archived
    assertThat(
            jdbc.queryForObject(
                "SELECT is_archived FROM places WHERE id = ?", Boolean.class, placeId))
        .isFalse();
  }

  @Test
  void should_returnForbiddenNotVersionMismatch_when_theRowBelongsToAnotherUser() throws Exception {
    // given: a place belonging to a different user, at version 0
    UUID stranger = insertUser(uniqueEmail("place-sync-stranger"));
    UUID placeId = seedPlace(stranger, "Gym");

    // when: this user pushes a rename against it with a baseVersion that does NOT match the
    // stranger's actual version (99, not 0) — a version-first implementation would answer
    // VERSION_MISMATCH here, leaking the stranger's row through serverPayload; only an
    // ownership-first implementation answers FORBIDDEN regardless of what baseVersion says.
    // (A matching baseVersion would land on FORBIDDEN either way and prove nothing about order.)
    ResultActions response = push(placeMutation(placeId, 99, "Iron Vault"));

    // then: ownership is checked before the version, so a place belonging to someone else must
    // read as FORBIDDEN rather than VERSION_MISMATCH — a version conflict would confirm the row
    // exists to a caller who has no business knowing that.
    response
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.conflicts[0].reason").value("FORBIDDEN"))
        .andExpect(jsonPath("$.conflicts[0].serverPayload").doesNotExist());
  }

  @Test
  void should_returnForbiddenNotVersionMismatch_when_aCreateNamesAnIdBelongingToAnotherUser()
      throws Exception {
    // given: a place belonging to a different user — baseVersion:null asserts "this id is new",
    // but the id already belongs to a stranger
    UUID stranger = insertUser(uniqueEmail("place-sync-stranger-create"));
    UUID placeId = seedPlace(stranger, "Gym");

    // when
    ResultActions response = push(placeMutation(placeId, null, "Iron Vault"));

    // then: FORBIDDEN, not VERSION_MISMATCH — the create-branch ownership check
    // (refusalForExistingRow) guards this path exactly as refusalForOwnedWrite guards the
    // explicit-baseVersion path above; falling through here would hand the caller the stranger's
    // PlaceResponse serialised inline as serverPayload
    response
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.conflicts[0].reason").value("FORBIDDEN"))
        .andExpect(jsonPath("$.conflicts[0].serverPayload").doesNotExist());
  }

  // ------------------------------------------------------------------------------- fixtures

  private ResultActions push(ObjectNode mutation) throws Exception {
    ObjectNode body = objectMapper.createObjectNode();
    body.put("clientId", UuidV7.generate().toString());
    ArrayNode array = body.putArray("mutations");
    array.add(mutation);
    return mockMvc.perform(
        post(PUSH)
            .header("Authorization", bearer())
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(body)));
  }

  private ObjectNode placeMutation(UUID entityId, Integer baseVersion, String name) {
    return placeMutation(entityId, baseVersion, name, false);
  }

  private ObjectNode placeMutation(
      UUID entityId, Integer baseVersion, String name, boolean archived) {
    ObjectNode payload = objectMapper.createObjectNode();
    payload.put("id", entityId.toString());
    payload.put("name", name);
    payload.put("archived", archived);
    ObjectNode mutation = objectMapper.createObjectNode();
    mutation.put("entityType", "PLACE");
    mutation.put("operation", "UPSERT");
    mutation.put("entityId", entityId.toString());
    if (baseVersion == null) {
      mutation.putNull("baseVersion");
    } else {
      mutation.put("baseVersion", baseVersion);
    }
    mutation.put("clientUpdatedAt", CLIENT_TIME);
    mutation.set("payload", payload);
    return mutation;
  }

  private UUID insertUser(String userEmail) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        userEmail,
        "$2a$12$notarealhash",
        "Place Sync Probe");
    return id;
  }

  private UUID seedPlace(UUID ownerId, String name) {
    UUID id = UuidV7.generate();
    jdbc.update("INSERT INTO places (id, owner_id, name) VALUES (?, ?, ?)", id, ownerId, name);
    return id;
  }

  private String bearer() {
    return "Bearer " + AccessTokens.forStoredUser(jdbc, jwtService, userId, email, Role.USER);
  }
}
