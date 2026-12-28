package com.reprise.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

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
import com.reprise.security.CurrentUser;
import com.reprise.sync.dto.request.MutationRequest;
import com.reprise.sync.dto.request.PushRequest;
import com.reprise.sync.dto.response.ConflictResponse;
import com.reprise.sync.dto.response.PullResponse;
import com.reprise.sync.dto.response.PushResponse;
import com.reprise.user.Role;

import tools.jackson.databind.ObjectMapper;

@AutoConfigureMockMvc
class MeasurementSyncRoundTripIT extends AbstractIntegrationTest {

  private static final Instant CLIENT_TIME = Instant.parse("2026-09-20T07:00:00Z");
  private static final Set<SyncEntityType> MEASUREMENTS = Set.of(SyncEntityType.BODY_MEASUREMENT);

  @Autowired private SyncService sync;
  @Autowired private PullAssembler pulls;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private ObjectMapper mapper;
  @Autowired private MockMvc mvc;

  private UUID userA;
  private UUID userB;

  @BeforeEach
  void createTwoUsers() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    userA = fixture.user().id();
    userB = fixture.user().id();
  }

  @AfterEach
  void clearRows() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_createReplaceAndDeleteWithStamps_when_pushedThroughSync() {
    // Given: an offline weigh-in.
    UUID id = UuidV7.generate();
    UUID createId = UuidV7.generate();
    assertThat(push(userA, upsert(id, null, "2026-09-20", "80.50", createId)).applied())
        .containsExactly(id);
    assertThat(row(id)).containsEntry("client_mutation_id", createId);

    // When: a stamped replace, then a delete.
    UUID replaceId = UuidV7.generate();
    int created = version(id);
    PushResponse replaced = push(userA, upsert(id, created, "2026-09-20", "79.90", replaceId));
    Map<String, Object> afterReplace = row(id);
    int base = version(id);
    PushResponse deleted = push(userA, delete(id, base));

    // Then: each write applied, the replace's stamp names the version it wrote.
    assertThat(replaced.applied()).containsExactly(id);
    assertThat(afterReplace)
        .containsEntry("weight_kg", new BigDecimal("79.90"))
        .containsEntry("client_stamp_version", afterReplace.get("version"))
        .containsEntry("client_mutation_id", replaceId);
    assertThat(deleted.applied()).containsExactly(id);
    assertThat(row(id).get("deleted_at")).isNotNull();
  }

  @Test
  void should_answerDateTakenWithTheServerCopy_when_twoDevicesLogTheSameDay() {
    // Given: one device's measurement for the day is already on the server.
    UUID first = UuidV7.generate();
    push(userA, upsert(first, null, "2026-09-20", "80.50", UuidV7.generate()));
    UUID second = UuidV7.generate();

    // When: another device pushes its own create for the same day.
    PushResponse response = push(userA, upsert(second, null, "2026-09-20", "81.00", null));

    // Then: a disagreement carrying the row that holds the date; nothing is written.
    ConflictResponse conflict = response.conflicts().getFirst();
    assertThat(response.applied()).isEmpty();
    assertThat(conflict.reason()).isEqualTo(ConflictReason.DATE_TAKEN);
    assertThat(conflict.entityId()).isEqualTo(second);
    assertThat(conflict.serverVersion()).isEqualTo(version(first));
    Map<?, ?> payload = mapper.convertValue(conflict.serverPayload(), Map.class);
    assertThat(payload.get("id")).isEqualTo(first.toString());
    assertThat(payload.get("version")).isEqualTo(version(first));
    assertThat(new BigDecimal(payload.get("weightKg").toString())).isEqualByComparingTo("80.50");
    assertThat(jdbc.queryForObject("SELECT count(*) FROM body_measurements", Integer.class))
        .isEqualTo(1);

    // And: keeping the pushed values replaces the server row at serverVersion.
    PushResponse kept =
        push(
            userA,
            upsert(first, conflict.serverVersion(), "2026-09-20", "81.00", UuidV7.generate()));
    assertThat(kept.applied()).containsExactly(first);
  }

  @Test
  void should_clearTheStamp_when_aRestWriteReplacesASyncedRow() throws Exception {
    // Given: a row a device pushed with a stamp and an id.
    UUID id = UuidV7.generate();
    push(userA, upsert(id, null, "2026-09-20", "80.50", UuidV7.generate()));
    int base = version(id);

    // When: the MCP tool or the web form replaces it over REST.
    mvc.perform(
            put("/api/v1/body-measurements/{id}", id)
                .with(authentication(as(userA)))
                .header("If-Match", String.valueOf(base))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"measuredOn\":\"2026-09-20\",\"weightKg\":82.00}"))
        .andExpect(status().isOk());

    // Then: all three stamp columns are cleared, so no lost push can match the new version.
    assertThat(row(id))
        .containsEntry("client_updated_at", null)
        .containsEntry("client_stamp_version", null)
        .containsEntry("client_mutation_id", null);
  }

  @Test
  void should_pullOnlyTheOwnersRowsAndTombstones_when_twoUsersSync() {
    // Given: A keeps one row and deletes another; B logs the same day.
    UUID kept = UuidV7.generate();
    UUID removed = UuidV7.generate();
    UUID foreign = UuidV7.generate();
    push(userA, upsert(kept, null, "2026-09-20", "80.50", null));
    push(userA, upsert(removed, null, "2026-09-19", "80.70", null));
    push(userA, delete(removed, version(removed)));
    push(userB, upsert(foreign, null, "2026-09-20", "95.00", null));

    // When
    PullResponse pulled = pulls.pull(userA, null, 50, false, MEASUREMENTS);

    // Then
    assertThat(pulled.changes())
        .singleElement()
        .satisfies(
            change -> {
              assertThat(change.entityType()).isEqualTo(SyncEntityType.BODY_MEASUREMENT);
              assertThat(change.fields().get("id")).isEqualTo(kept.toString());
              assertThat(change.fields().get("measuredOn")).isEqualTo("2026-09-20");
            });
    assertThat(pulled.deletions())
        .singleElement()
        .satisfies(deletion -> assertThat(deletion.entityId()).isEqualTo(removed));
    assertThat(pulled.toString()).doesNotContain(foreign.toString());
  }

  @Test
  void should_refuseAFutureDateAsMalformed_when_pushed() {
    // Given / When: the REST rule, judged in the latest time zone.
    PushResponse response =
        push(userA, upsert(UuidV7.generate(), null, "2999-01-01", "80.50", null));

    // Then
    assertThat(response.conflicts())
        .singleElement()
        .satisfies(conflict -> assertThat(conflict.reason()).isEqualTo(ConflictReason.MALFORMED));
  }

  private MutationRequest upsert(
      UUID id, Integer base, String measuredOn, String weightKg, UUID mutationId) {
    return new MutationRequest(
        SyncEntityType.BODY_MEASUREMENT,
        SyncOperation.UPSERT,
        id,
        base,
        CLIENT_TIME,
        mapper.valueToTree(Map.of("measuredOn", measuredOn, "weightKg", new BigDecimal(weightKg))),
        mutationId);
  }

  private static MutationRequest delete(UUID id, int base) {
    return new MutationRequest(
        SyncEntityType.BODY_MEASUREMENT,
        SyncOperation.DELETE,
        id,
        base,
        CLIENT_TIME,
        null,
        UuidV7.generate());
  }

  private PushResponse push(UUID user, MutationRequest mutation) {
    return sync.push(user, new PushRequest(UuidV7.generate(), List.of(mutation)));
  }

  private Map<String, Object> row(UUID id) {
    return jdbc.queryForMap(
        "SELECT version, weight_kg, deleted_at, client_updated_at, client_stamp_version,"
            + " client_mutation_id FROM body_measurements WHERE id = ?",
        id);
  }

  private int version(UUID id) {
    return jdbc.queryForObject(
        "SELECT version FROM body_measurements WHERE id = ?", Integer.class, id);
  }

  private static UsernamePasswordAuthenticationToken as(UUID user) {
    CurrentUser principal = new CurrentUser(user, user + "@example.com", Role.USER);
    return new UsernamePasswordAuthenticationToken(principal, null, List.of());
  }
}
