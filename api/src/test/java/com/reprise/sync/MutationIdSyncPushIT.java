package com.reprise.sync;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.sync.dto.request.MutationRequest;
import com.reprise.sync.dto.request.PushRequest;
import com.reprise.sync.dto.response.ConflictResponse;
import com.reprise.sync.dto.response.PushResponse;

import tools.jackson.databind.ObjectMapper;

class MutationIdSyncPushIT extends AbstractIntegrationTest {
  private static final Instant STAMP = Instant.parse("2026-08-26T10:00:00Z");

  @Autowired private SyncService sync;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private ObjectMapper mapper;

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
        Map.of("openedOn", "2026-08-26", "title", "Renamed issue"));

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
