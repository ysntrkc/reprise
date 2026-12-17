package com.reprise.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.fixture.AccessTokens;
import com.reprise.security.JwtService;
import com.reprise.sync.dto.request.MutationRequest;
import com.reprise.sync.dto.request.PushRequest;
import com.reprise.sync.dto.response.PushResponse;
import com.reprise.user.Role;

import tools.jackson.databind.ObjectMapper;

@AutoConfigureMockMvc
class PlaceLinkOwnershipIT extends AbstractIntegrationTest {

  @Autowired private MockMvc mvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtService jwtService;
  @Autowired private ObjectMapper mapper;
  @Autowired private SyncService sync;

  @Test
  void should_refuseForeignPlaceWithoutWritingIt_when_creatingThroughRestAndPush()
      throws Exception {
    // Given: two real users and a place belonging only to the second.
    UUID caller = fixture.user().id();
    UUID stranger = fixture.user().id();
    UUID foreignPlace = fixture.place(stranger, "Private Gym");

    // When/Then: each aggregate is refused on each transport, and neither row is inserted.
    for (SyncEntityType type : List.of(SyncEntityType.WORKOUT_SESSION, SyncEntityType.ROUTINE)) {
      assertRestRefused(caller, type, foreignPlace);
      assertPushRefused(caller, type, foreignPlace);
    }
  }

  @Test
  void should_refuseAbsentPlaceIdentically_when_creatingThroughRestAndPush() throws Exception {
    // Given
    UUID caller = fixture.user().id();
    UUID absentPlace = UuidV7.generate();

    // When/Then
    for (SyncEntityType type : List.of(SyncEntityType.WORKOUT_SESSION, SyncEntityType.ROUTINE)) {
      assertRestRefused(caller, type, absentPlace);
      assertPushRefused(caller, type, absentPlace);
    }
  }

  @Test
  void should_acceptTheCallersArchivedPlace_when_creatingThroughRestAndPush() throws Exception {
    // Given: archive, rather than delete, an owned place.
    UUID caller = fixture.user().id();
    UUID ownedPlace = fixture.place(caller, "Old Gym");
    jdbc.update("UPDATE places SET is_archived = true WHERE id = ?", ownedPlace);

    // When/Then: both writers accept that historical link on both transports.
    for (SyncEntityType type : List.of(SyncEntityType.WORKOUT_SESSION, SyncEntityType.ROUTINE)) {
      UUID restId = UuidV7.generate();
      mvc.perform(
              post(path(type))
                  .header("Authorization", bearer(caller))
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(body(type, restId, ownedPlace)))
          .andExpect(status().isCreated());
      assertStoredPlace(type, restId, ownedPlace);

      UUID pushId = UuidV7.generate();
      assertThat(push(caller, type, pushId, null, body(type, pushId, ownedPlace)).applied())
          .containsExactly(pushId);
      assertStoredPlace(type, pushId, ownedPlace);
    }
  }

  @Test
  void should_leaveTheStoredPlaceUntouched_when_restReplaceOrPatchNamesAForeignPlace()
      throws Exception {
    // Given: two real users, an owned row of each aggregate, and the stranger's place.
    UUID caller = fixture.user().id();
    UUID stranger = fixture.user().id();
    UUID foreignPlace = fixture.place(stranger, "Private Gym");
    UUID session = fixture.session(caller, LocalDate.of(2026, 9, 20)).id();
    UUID routine = fixture.routine(caller, "Owned Routine");

    // When/Then: PUT and PATCH refuse before their place assignment.
    for (SyncEntityType type : List.of(SyncEntityType.WORKOUT_SESSION, SyncEntityType.ROUTINE)) {
      UUID id = type == SyncEntityType.WORKOUT_SESSION ? session : routine;
      mvc.perform(
              put(path(type) + "/{id}", id)
                  .header("Authorization", bearer(caller))
                  .header("If-Match", "0")
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(body(type, id, foreignPlace)))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.errors[0].field").value("placeId"));
      mvc.perform(
              patch(path(type) + "/{id}", id)
                  .header("Authorization", bearer(caller))
                  .header("If-Match", "0")
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"placeId\":\"" + foreignPlace + "\"}"))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.errors[0].field").value("placeId"));
      assertStoredPlace(type, id, null);
    }
  }

  @Test
  void should_retryWithoutChangingTheStoredPlace_when_pushReplaceNamesAForeignPlace()
      throws Exception {
    // Given
    UUID caller = fixture.user().id();
    UUID stranger = fixture.user().id();
    UUID foreignPlace = fixture.place(stranger, "Private Gym");
    UUID session = fixture.session(caller, LocalDate.of(2026, 9, 20)).id();
    UUID routine = fixture.routine(caller, "Owned Routine");

    // When/Then
    for (SyncEntityType type : List.of(SyncEntityType.WORKOUT_SESSION, SyncEntityType.ROUTINE)) {
      UUID id = type == SyncEntityType.WORKOUT_SESSION ? session : routine;
      PushResponse response = push(caller, type, id, 0, body(type, id, foreignPlace));
      assertThat(response.applied()).isEmpty();
      assertThat(response.conflicts())
          .singleElement()
          .satisfies(
              conflict -> {
                assertThat(conflict.reason()).isEqualTo(ConflictReason.APPLY_FAILED);
                assertThat(conflict.serverPayload()).isNull();
              });
      assertStoredPlace(type, id, null);
    }
  }

  @Test
  void should_refuseDuplicateAndDraftFromRoutine_when_theSourceCarriesAPreFixForeignPlace()
      throws Exception {
    // Given: a routine written before this fix, its place_id naming a place its owner never
    // controlled — simulated by inserting the row directly, bypassing every checked write path
    // this task added, exactly the way a pre-fix row would have reached the table.
    UUID caller = fixture.user().id();
    UUID stranger = fixture.user().id();
    UUID foreignPlace = fixture.place(stranger, "Private Gym");
    UUID routine = insertRoutineWithForeignPlace(caller, foreignPlace);

    // When/Then: duplicating it is refused before any copy is written.
    mvc.perform(
            post("/api/v1/routines/{id}/duplicate", routine)
                .header("Authorization", bearer(caller)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("placeId"));
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM routines WHERE origin_routine_id = ?",
                Integer.class,
                routine))
        .isZero();

    // When/Then: a dry-run draft is refused identically, before the preview is ever built.
    mvc.perform(
            post("/api/v1/workout-sessions/from-routine/{routineId}", routine)
                .param("dryRun", "true")
                .header("Authorization", bearer(caller)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("placeId"));

    // When/Then: the persisted draft is refused the same way, and nothing is written.
    mvc.perform(
            post("/api/v1/workout-sessions/from-routine/{routineId}", routine)
                .header("Authorization", bearer(caller)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("placeId"));
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM workout_sessions WHERE routine_id = ?",
                Integer.class,
                routine))
        .isZero();
  }

  @Test
  void should_refuseDraftFromSession_when_theSourceCarriesAPreFixForeignPlace() throws Exception {
    // Given: a session written before this fix, its place_id naming a place its owner never
    // controlled — the same simulation insertRoutineWithForeignPlace uses for the routine side,
    // bypassing every checked write path this task added.
    UUID caller = fixture.user().id();
    UUID stranger = fixture.user().id();
    UUID foreignPlace = fixture.place(stranger, "Private Gym");
    UUID session = insertSessionWithForeignPlace(caller, foreignPlace);

    // When/Then: refused before the composed routine or any of its exercises are written. The
    // endpoint has no dry-run mode of its own — every draftFromSession request both previews and
    // writes in one call — so there is only the one route to cover here.
    mvc.perform(
            post("/api/v1/routines/from-session/{sessionId}", session)
                .header("Authorization", bearer(caller)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("placeId"));
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM routines WHERE owner_id = ?", Integer.class, caller))
        .isZero();
  }

  private UUID insertRoutineWithForeignPlace(UUID owner, UUID placeId) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO routines (id, owner_id, name, place_id) VALUES (?, ?, ?, ?)",
        id,
        owner,
        "Pre-Fix Foreign-Place Routine",
        placeId);
    return id;
  }

  private UUID insertSessionWithForeignPlace(UUID owner, UUID placeId) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO workout_sessions (id, user_id, performed_on, place_id) VALUES (?, ?, ?, ?)",
        id,
        owner,
        LocalDate.of(2026, 9, 20),
        placeId);
    return id;
  }

  private void assertRestRefused(UUID caller, SyncEntityType type, UUID placeId) throws Exception {
    UUID id = UuidV7.generate();
    mvc.perform(
            post(path(type))
                .header("Authorization", bearer(caller))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(type, id, placeId)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("placeId"));
    assertAbsent(type, id);
  }

  private void assertPushRefused(UUID caller, SyncEntityType type, UUID placeId) throws Exception {
    UUID id = UuidV7.generate();
    PushResponse response = push(caller, type, id, null, body(type, id, placeId));
    assertThat(response.applied()).isEmpty();
    assertThat(response.conflicts())
        .singleElement()
        .satisfies(
            conflict -> {
              assertThat(conflict.reason()).isEqualTo(ConflictReason.APPLY_FAILED);
              assertThat(conflict.serverVersion()).isNull();
              assertThat(conflict.serverPayload()).isNull();
            });
    assertAbsent(type, id);
  }

  private PushResponse push(
      UUID caller, SyncEntityType type, UUID id, Integer baseVersion, String body)
      throws Exception {
    MutationRequest mutation =
        new MutationRequest(
            type,
            SyncOperation.UPSERT,
            id,
            baseVersion,
            Instant.parse("2026-09-20T10:00:00Z"),
            mapper.readTree(body),
            null);
    return sync.push(caller, new PushRequest(UuidV7.generate(), List.of(mutation)));
  }

  private String body(SyncEntityType type, UUID id, UUID placeId) {
    String place = placeId == null ? "null" : "\"" + placeId + "\"";
    return type == SyncEntityType.WORKOUT_SESSION
        ? "{\"id\":\""
            + id
            + "\",\"performedOn\":\"2026-09-20\",\"placeId\":"
            + place
            + ",\"exercises\":[]}"
        : "{\"id\":\""
            + id
            + "\",\"name\":\"Owned Routine\",\"placeId\":"
            + place
            + ",\"exercises\":[]}";
  }

  private String path(SyncEntityType type) {
    return type == SyncEntityType.WORKOUT_SESSION ? "/api/v1/workout-sessions" : "/api/v1/routines";
  }

  private String bearer(UUID userId) {
    String email = "fixture-" + userId + "@example.com";
    return "Bearer " + AccessTokens.forStoredUser(jdbc, jwtService, userId, email, Role.USER);
  }

  private void assertAbsent(SyncEntityType type, UUID id) {
    String table = type == SyncEntityType.WORKOUT_SESSION ? "workout_sessions" : "routines";
    Integer count =
        jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE id = ?", Integer.class, id);
    assertThat(count).isZero();
  }

  private void assertStoredPlace(SyncEntityType type, UUID id, UUID expected) {
    String table = type == SyncEntityType.WORKOUT_SESSION ? "workout_sessions" : "routines";
    UUID stored =
        jdbc.queryForObject("SELECT place_id FROM " + table + " WHERE id = ?", UUID.class, id);
    assertThat(stored).isEqualTo(expected);
  }
}
