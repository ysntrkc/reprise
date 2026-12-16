package com.reprise.place;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.sync.ConflictReason;
import com.reprise.sync.Mutation;
import com.reprise.sync.MutationOutcome;
import com.reprise.sync.SyncEntityType;
import com.reprise.sync.SyncOperation;
import com.reprise.sync.SyncRecord;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Real rows through the feed query, against real PostgreSQL — the guard {@code
 * PlaceRepository#findChangedForOwner}'s {@code p.ownerId = :ownerId} predicate needs and did not
 * have. The predicate is JPQL inside a string: invisible to the compiler, and invisible to any test
 * that mocks {@link PlaceRepository} — a mock returns whatever it is stubbed to return whether or
 * not the real query still filters by owner. Only a query that actually runs, against two real
 * owners, proves the predicate survived. Without it, one user's {@code GET /sync/pull} would return
 * every place row in the database — another user's gym names landing in this device's Dexie mirror,
 * Settings screen and History filter.
 */
@Transactional
class PlaceSyncHandlerIT extends AbstractIntegrationTest {

  private static final Instant NOW = Instant.parse("2026-09-09T09:00:00Z");
  private static final ObjectMapper MAPPER = JsonMapper.builder().findAndAddModules().build();

  @Autowired private PlaceSyncHandler handler;
  @Autowired private PlaceRepository places;
  @Autowired private JdbcTemplate jdbc;

  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Place Sync Handler Probe");
    return id;
  }

  private UUID insertPlace(UUID ownerId, String name) {
    UUID id = UuidV7.generate();
    jdbc.update("INSERT INTO places (id, owner_id, name) VALUES (?, ?, ?)", id, ownerId, name);
    return id;
  }

  private Mutation upsert(UUID entityId, Integer baseVersion, Map<String, Object> payload) {
    JsonNode node = MAPPER.valueToTree(payload);
    return new Mutation(
        SyncEntityType.PLACE, SyncOperation.UPSERT, entityId, baseVersion, NOW, node, null);
  }

  @Test
  void should_persistAnEquipmentDescription_when_itArrivesThroughTheSyncPush() {
    // given: a described rack, pushed offline-style
    UUID owner = insertUser(uniqueEmail("place-equipment-owner"));
    UUID placeId = insertPlace(owner, "Home");
    Map<String, Object> payload =
        Map.of(
            "name",
            "Home",
            "archived",
            false,
            "mode",
            "DESCRIBED",
            "equipment",
            List.of(
                Map.of(
                    "kind",
                    "LOADABLE_DUMBBELL",
                    "mode",
                    "COUNT",
                    "baseKg",
                    2.0,
                    "implementCount",
                    2,
                    "plates",
                    List.of(
                        Map.of("sizeKg", 2.0, "count", 4), Map.of("sizeKg", 1.0, "count", 8)))));

    // when
    handler.apply(owner, upsert(placeId, 0, payload));

    // then
    Place saved = places.findById(placeId).orElseThrow();
    assertThat(saved.getMode()).isEqualTo(PlaceMode.DESCRIBED);
    assertThat(saved.getEquipment())
        .singleElement()
        .satisfies(entry -> assertThat(entry.plates()).hasSize(2));
  }

  /**
   * {@code apply} never lets a Bean Validation failure escape as {@code
   * ConstraintViolationException} — every other MALFORMED case in {@code PlaceSyncHandlerTest}
   * proves the same catch converts a {@code FieldViolationException} from {@code bind()} into
   * {@code MutationOutcome.conflict( MALFORMED, …)} rather than a thrown exception, so this asserts
   * that outcome rather than a raised throwable. What still proves {@code RackEntryDto}'s nested
   * {@code @Valid}/{@code @PositiveOrZero} constraints bite: remove either and this payload is
   * bound and persisted with a negative plate count instead of being refused, so the assertions
   * below fail for the right reason.
   */
  @Test
  void should_refuseAMalformedEquipmentDocument_when_aPlateCountIsNegative() {
    // given: validation is the boundary, per CLAUDE.md — never trust external data
    UUID owner = insertUser(uniqueEmail("place-equipment-malformed"));
    UUID placeId = insertPlace(owner, "Home");
    Map<String, Object> payload =
        Map.of(
            "name",
            "Home",
            "archived",
            false,
            "mode",
            "DESCRIBED",
            "equipment",
            List.of(
                Map.of(
                    "kind",
                    "BARBELL",
                    "mode",
                    "COUNT",
                    "baseKg",
                    20.0,
                    "implementCount",
                    1,
                    "plates",
                    List.of(Map.of("sizeKg", 20.0, "count", -1)))));

    // when
    MutationOutcome outcome = handler.apply(owner, upsert(placeId, 0, payload));

    // then: refused before any write, not persisted with a negative plate count
    assertThat(outcome.reason()).isEqualTo(ConflictReason.MALFORMED);
    Place unchanged = places.findById(placeId).orElseThrow();
    assertThat(unchanged.getMode()).isEqualTo(PlaceMode.INFERRED);
  }

  /**
   * Mirrors {@code should_refuseAMalformedEquipmentDocument_when_aPlateCountIsNegative}, but at the
   * other boundary: {@code RackEntryDto.Plate#count} also carries {@code @Max(100)}, matching the
   * client's parse-boundary cap in {@code web/src/features/equipment/model.ts} (R31/R11). Without
   * that annotation the server would accept a count the client silently drops on its next parse —
   * the row round-trips, and the rack quietly loses the entry rather than being refused up front.
   */
  @Test
  void should_refuseAMalformedEquipmentDocument_when_aPlateCountExceeds100() {
    // given: a plate count one over the client's parse-boundary cap of 100
    UUID owner = insertUser(uniqueEmail("place-equipment-toomany"));
    UUID placeId = insertPlace(owner, "Home");
    Map<String, Object> payload =
        Map.of(
            "name",
            "Home",
            "archived",
            false,
            "mode",
            "DESCRIBED",
            "equipment",
            List.of(
                Map.of(
                    "kind",
                    "BARBELL",
                    "mode",
                    "COUNT",
                    "baseKg",
                    20.0,
                    "implementCount",
                    1,
                    "plates",
                    List.of(Map.of("sizeKg", 20.0, "count", 101)))));

    // when
    MutationOutcome outcome = handler.apply(owner, upsert(placeId, 0, payload));

    // then: refused before any write, not persisted with an out-of-range plate count
    assertThat(outcome.reason()).isEqualTo(ConflictReason.MALFORMED);
    Place unchanged = places.findById(placeId).orElseThrow();
    assertThat(unchanged.getMode()).isEqualTo(PlaceMode.INFERRED);
  }

  /**
   * The offline flow: {@code PlacesPage} creates a place with {@code baseVersion: null} (the
   * outbox's "this row is new" assertion) and the user describes its rack before that mutation ever
   * drains — {@code mergeMutation} in {@code web/src/db/outbox.ts} deliberately keeps the original
   * {@code baseVersion} when coalescing, so the single UPSERT that eventually reaches the server
   * still carries {@code mode: DESCRIBED} and an equipment array alongside a row the server has
   * never seen. {@code CreatePlaceRequest} carried only {@code id} and {@code name} before this
   * fix, so both fields were silently discarded and the next pull overwrote the local mirror with
   * {@code mode: INFERRED} and no equipment — the rack disappearing from the very device that just
   * saved it.
   */
  @Test
  void should_persistModeAndEquipment_when_createdThroughTheSyncPush() {
    // given: a place that has never reached the server, described before its own create mutation
    // ever drained — the exact ordering PlacesPage's rack-editor link invites
    UUID owner = insertUser(uniqueEmail("place-create-equipment-owner"));
    UUID placeId = UuidV7.generate();
    Map<String, Object> payload =
        Map.of(
            "name",
            "Iron Vault",
            "mode",
            "DESCRIBED",
            "equipment",
            List.of(
                Map.of(
                    "kind",
                    "BARBELL",
                    "mode",
                    "COUNT",
                    "baseKg",
                    20.0,
                    "implementCount",
                    1,
                    "plates",
                    List.of(Map.of("sizeKg", 20.0, "count", 4)))));

    // when: baseVersion null — the client asserting this row is new
    MutationOutcome outcome = handler.apply(owner, upsert(placeId, null, payload));

    // then: both the mode and the equipment survive, not just the name
    assertThat(outcome).isEqualTo(MutationOutcome.applied());
    Place saved = places.findById(placeId).orElseThrow();
    assertThat(saved.getMode()).isEqualTo(PlaceMode.DESCRIBED);
    assertThat(saved.getEquipment()).singleElement();
  }

  @Test
  void should_returnOnlyTheCallersOwnPlaces_when_pulling() {
    // given: one place each for two different users
    UUID owner = insertUser(uniqueEmail("place-feed-owner"));
    UUID stranger = insertUser(uniqueEmail("place-feed-stranger"));
    UUID ownRow = insertPlace(owner, "Iron Vault");
    insertPlace(stranger, "Their Gym");

    // when
    List<SyncRecord> page = handler.pull(owner, null, 10);

    // then: only the caller's own row — a stranger's place must never reach this device's mirror
    assertThat(page).extracting(SyncRecord::entityId).containsExactly(ownRow);
  }
}
