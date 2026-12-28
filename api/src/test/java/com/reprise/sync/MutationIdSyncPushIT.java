package com.reprise.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.security.CurrentUser;
import com.reprise.sync.dto.request.MutationRequest;
import com.reprise.sync.dto.request.PushRequest;
import com.reprise.sync.dto.response.ConflictResponse;
import com.reprise.sync.dto.response.PushResponse;
import com.reprise.user.Role;

import tools.jackson.databind.ObjectMapper;

@AutoConfigureMockMvc
class MutationIdSyncPushIT extends AbstractIntegrationTest {
  private static final Instant STAMP = Instant.parse("2026-08-26T10:00:00Z");

  @Autowired private SyncService sync;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private ObjectMapper mapper;
  @Autowired private MockMvc mvc;

  @AfterEach
  void clearUsers() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @ParameterizedTest
  @EnumSource(Root.class)
  void should_reportTheIdOfACreate_when_theCreateResponseWasLost(Root root) {
    // Given: an offline create was committed.
    UUID user = fixture.user().id();
    UUID id = UuidV7.generate();
    MutationRequest create = mutation(root, id, null, false, UuidV7.generate());
    assertThat(push(user, create).applied()).containsExactly(id);

    // When / Then: replaying it names that exact write without changing it.
    assertReplay(user, root, create);
  }

  @ParameterizedTest
  @EnumSource(Root.class)
  void should_reportOnlyTheWinningId_when_twoWritesShareAStamp(Root root) {
    // Given: a row and two edits starting from the same base and stamp.
    UUID user = fixture.user().id();
    UUID id = UuidV7.generate();
    assertThat(push(user, mutation(root, id, null, false, null)).applied()).containsExactly(id);
    int base = (Integer) readRow(root, id).get("version");
    MutationRequest first = mutation(root, id, base, true, UuidV7.generate());
    MutationRequest second = mutation(root, id, base, false, UuidV7.generate());
    assertThat(push(user, first).applied()).containsExactly(id);

    // When / Then: the losing mutation sees the id of the persisted write, never its own id.
    ConflictResponse conflict = push(user, second).conflicts().getFirst();
    assertThat(conflict.reason()).isEqualTo(ConflictReason.VERSION_MISMATCH);
    assertThat(conflict.stampMutationId()).isEqualTo(first.mutationId());
    assertThat(readRow(root, id)).containsEntry("client_mutation_id", first.mutationId());
  }

  @ParameterizedTest
  @EnumSource(Root.class)
  void should_clearTheMutationId_when_aStampedSyncEditCarriesNone(Root root) {
    // Given: a row whose last write carried an id, as a device's lost push would leave it.
    UUID user = fixture.user().id();
    UUID id = UuidV7.generate();
    assertThat(push(user, mutation(root, id, null, false, UuidV7.generate())).applied())
        .containsExactly(id);
    int base = (Integer) readRow(root, id).get("version");

    // When: a stamped edit without an id (an older client) moves the row on.
    assertThat(push(user, mutation(root, id, base, true, null)).applied()).containsExactly(id);

    // Then: the stamp names the new version and the old id is gone, so it can never match again.
    Map<String, Object> row = readRow(root, id);
    assertThat(row.get("client_stamp_version")).isEqualTo(row.get("version"));
    assertThat(row).containsEntry("client_mutation_id", null);
  }

  @ParameterizedTest
  @EnumSource(RestWrite.class)
  void should_leaveNoMatchingId_when_aRestWriteFollowsAnIdBearingPush(RestWrite write)
      throws Exception {
    // Given: a row pushed with an id; the device that sent it never saw the answer.
    UUID user = fixture.user().id();
    UUID id = UuidV7.generate();
    UUID lost = UuidV7.generate();
    assertThat(push(user, mutation(write.root, id, null, false, lost)).applied())
        .containsExactly(id);
    int base = (Integer) readRow(write.root, id).get("version");

    // When: an MCP or REST client edits the same row.
    mvc.perform(
            write
                .request(id)
                .with(as(user))
                .header("If-Match", String.valueOf(base))
                .contentType(MediaType.APPLICATION_JSON))
        .andExpect(status().isOk());

    // Then: the lost id no longer describes the current version, so that device sees a conflict
    // instead of taking the REST edit for its own push and dropping it.
    Map<String, Object> row = readRow(write.root, id);
    assertThat(row.get("version")).isNotEqualTo(base);
    boolean lostIdStillMatches =
        lost.equals(row.get("client_mutation_id"))
            && row.get("version").equals(row.get("client_stamp_version"));
    assertThat(lostIdStillMatches).isFalse();
    if (write.stamped) {
      assertThat(row.get("client_stamp_version")).isEqualTo(row.get("version"));
      assertThat(row).containsEntry("client_mutation_id", null);
    }
  }

  private static RequestPostProcessor as(UUID user) {
    CurrentUser principal = new CurrentUser(user, user + "@example.com", Role.USER);
    return authentication(new UsernamePasswordAuthenticationToken(principal, null, List.of()));
  }

  private void assertReplay(UUID user, Root root, MutationRequest mutation) {
    ConflictResponse conflict = push(user, mutation).conflicts().getFirst();
    assertThat(conflict.reason()).isEqualTo(ConflictReason.VERSION_MISMATCH);
    assertThat(conflict.stampMutationId()).isEqualTo(mutation.mutationId());
    assertThat(conflict.stampVersion()).isEqualTo(conflict.serverVersion());
    assertThat(readRow(root, mutation.entityId()))
        .containsEntry("client_mutation_id", mutation.mutationId())
        .containsEntry("client_stamp_version", conflict.serverVersion());
  }

  private Map<String, Object> readRow(Root root, UUID id) {
    return jdbc.queryForMap(
        "SELECT version, client_stamp_version, client_mutation_id FROM "
            + root.table
            + " WHERE id = ?",
        id);
  }

  private PushResponse push(UUID user, MutationRequest mutation) {
    return sync.push(user, new PushRequest(UuidV7.generate(), List.of(mutation)));
  }

  private MutationRequest mutation(
      Root root, UUID id, Integer base, boolean edit, UUID mutationId) {
    return new MutationRequest(
        root.type,
        SyncOperation.UPSERT,
        id,
        base,
        STAMP,
        mapper.valueToTree(edit ? root.edited : root.original),
        mutationId);
  }

  /** The REST writes an MCP or web client can make over a row a device last pushed with an id. */
  private enum RestWrite {
    SESSION_PUT(Root.SESSION, true) {
      @Override
      MockHttpServletRequestBuilder request(UUID id) {
        return put("/api/v1/workout-sessions/{id}", id)
            .content(stamped("{\"performedOn\":\"2026-08-28\""));
      }
    },
    ROUTINE_PUT(Root.ROUTINE, true) {
      @Override
      MockHttpServletRequestBuilder request(UUID id) {
        return put("/api/v1/routines/{id}", id).content(stamped("{\"name\":\"Put routine\""));
      }
    },
    ROUTINE_PATCH(Root.ROUTINE, true) {
      @Override
      MockHttpServletRequestBuilder request(UUID id) {
        return patch("/api/v1/routines/{id}", id).content(stamped("{\"name\":\"Patched routine\""));
      }
    },
    // The place PATCH carries no stamp, so it leaves both stamp columns behind the new version.
    PLACE_PATCH(Root.PLACE, false) {
      @Override
      MockHttpServletRequestBuilder request(UUID id) {
        return patch("/api/v1/places/{id}", id).content("{\"name\":\"Patched place\"}");
      }
    },
    // The measurement PUT is an unstamped replacement, so it clears both stamp columns.
    MEASUREMENT_PUT(Root.MEASUREMENT, false) {
      @Override
      MockHttpServletRequestBuilder request(UUID id) {
        return put("/api/v1/body-measurements/{id}", id)
            .content("{\"measuredOn\":\"2026-08-26\",\"weightKg\":82}");
      }
    };

    private final Root root;
    private final boolean stamped;

    RestWrite(Root root, boolean stamped) {
      this.root = root;
      this.stamped = stamped;
    }

    abstract MockHttpServletRequestBuilder request(UUID id);

    private static String stamped(String openBody) {
      return openBody + ",\"clientUpdatedAt\":\"2026-08-26T11:00:00Z\"}";
    }
  }

  private enum Root {
    SESSION(
        SyncEntityType.WORKOUT_SESSION,
        "workout_sessions",
        Map.of("performedOn", "2026-08-26"),
        Map.of("performedOn", "2026-08-27")),
    ROUTINE(
        SyncEntityType.ROUTINE,
        "routines",
        Map.of("name", "Routine"),
        Map.of("name", "Renamed routine")),
    PLACE(SyncEntityType.PLACE, "places", Map.of("name", "Place"), Map.of("name", "Renamed place")),
    ENTRY(
        SyncEntityType.SYMPTOM_ENTRY,
        "symptom_entries",
        Map.of("occurredOn", "2026-08-26", "bodyRegion", "KNEE_LEFT", "severity", 3),
        Map.of("occurredOn", "2026-08-26", "bodyRegion", "KNEE_LEFT", "severity", 4)),
    ISSUE(
        SyncEntityType.SYMPTOM_ISSUE,
        "symptom_issues",
        Map.of("openedOn", "2026-08-26", "title", "Issue"),
        Map.of("openedOn", "2026-08-26", "title", "Renamed issue")),
    MEASUREMENT(
        SyncEntityType.BODY_MEASUREMENT,
        "body_measurements",
        Map.of("measuredOn", "2026-08-26", "weightKg", 80),
        Map.of("measuredOn", "2026-08-26", "weightKg", 81));

    private final SyncEntityType type;
    private final String table;
    private final Map<String, Object> original;
    private final Map<String, Object> edited;

    Root(
        SyncEntityType type,
        String table,
        Map<String, Object> original,
        Map<String, Object> edited) {
      this.type = type;
      this.table = table;
      this.original = original;
      this.edited = edited;
    }
  }
}
