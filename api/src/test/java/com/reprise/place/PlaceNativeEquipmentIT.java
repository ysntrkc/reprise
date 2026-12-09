package com.reprise.place;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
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

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.fixture.AccessTokens;
import com.reprise.security.JwtService;
import com.reprise.user.Role;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Sub-project 46a. A stored native-unit (pound) rack entry must survive a rename or archive from a
 * client that cannot represent it , over REST and over the sync push; A second user's place is
 * never touched.
 */
@AutoConfigureMockMvc
class PlaceNativeEquipmentIT extends AbstractIntegrationTest {

  private static final String POUND_BARBELL =
      "{\"kind\":\"BARBELL\",\"mode\":\"COUNT\",\"unit\":\"lb\",\"base\":45,\"implementCount\":1,"
          + "\"plates\":[{\"size\":45,\"count\":4}]}";
  private static final String KG_DUMBBELL =
      "{\"kind\":\"LOADABLE_DUMBBELL\",\"mode\":\"COUNT\",\"baseKg\":2,\"implementCount\":2,"
          + "\"plates\":[{\"sizeKg\":1,\"count\":4}]}";

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtService jwtService;
  @Autowired private ObjectMapper objectMapper;

  private UUID userId;
  private String email;
  private UUID placeId;
  private UUID strangerPlaceId;

  @BeforeEach
  void seed() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    email = uniqueEmail("native-eq");
    userId = insertUser(email);
    UUID stranger = insertUser(uniqueEmail("native-eq-stranger"));
    placeId = seedPlace(userId);
    strangerPlaceId = seedPlace(stranger);
  }

  @AfterEach
  void clean() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_keepThePoundEntry_when_aClientRenamesOverRest() throws Exception {
    // when: an old client re-sends only the legacy entry
    rest("{\"name\":\"Renamed\",\"archived\":false,\"mode\":\"DESCRIBED\",\"equipment\":["
            + KG_DUMBBELL
            + "]}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.equipment.length()").value(2))
        .andExpect(jsonPath("$.equipment[1].unit").value("lb"));

    // then
    assertThat(storedUnits()).containsExactly(null, "lb");
    assertThat(jdbc.queryForObject("SELECT name FROM places WHERE id = ?", String.class, placeId))
        .isEqualTo("Renamed");
  }

  @Test
  void should_keepThePoundEntry_when_aClientArchivesOverSync() throws Exception {
    push("{\"name\":\"Gym\",\"archived\":true,\"mode\":\"DESCRIBED\",\"equipment\":["
            + KG_DUMBBELL
            + "]}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.conflicts").isEmpty());

    assertThat(storedUnits()).containsExactly(null, "lb");
    assertThat(
            jdbc.queryForObject(
                "SELECT is_archived FROM places WHERE id = ?", Boolean.class, placeId))
        .isTrue();
  }

  @Test
  void should_neverTouchAnotherUsersPlace_when_aWriteNamesIt() throws Exception {
    mockMvc
        .perform(
            patch("/api/v1/places/{id}", strangerPlaceId)
                .header("Authorization", bearer())
                .header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Hijack\",\"equipment\":[]}"))
        .andExpect(status().isNotFound());

    assertThat(
            jdbc.queryForObject(
                "SELECT equipment::text FROM places WHERE id = ?", String.class, strangerPlaceId))
        .contains("\"lb\"");
  }

  private static final String OFF_GRID_POUND_BARBELL =
      "{\"kind\":\"BARBELL\",\"mode\":\"COUNT\",\"unit\":\"lb\",\"base\":45.05,"
          + "\"implementCount\":1,\"plates\":[{\"size\":45,\"count\":4}]}";

  @Test
  void should_refuse400WithFieldErrors_when_aNativeEntryIsOffTheGridOverRest() throws Exception {
    String before = storedEquipment(placeId);

    rest("{\"name\":\"Renamed\",\"mode\":\"DESCRIBED\",\"equipment\":["
            + OFF_GRID_POUND_BARBELL
            + "]}")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors").isNotEmpty());

    assertThat(storedEquipment(placeId)).isEqualTo(before);
    assertThat(jdbc.queryForObject("SELECT name FROM places WHERE id = ?", String.class, placeId))
        .isEqualTo("Gym");
  }

  @Test
  void should_reportMalformedAndChangeNothing_when_aNativeEntryIsOffTheGridOverSync()
      throws Exception {
    String before = storedEquipment(placeId);
    String strangerBefore = storedEquipment(strangerPlaceId);

    push("{\"name\":\"Renamed\",\"mode\":\"DESCRIBED\",\"equipment\":["
            + OFF_GRID_POUND_BARBELL
            + "]}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.conflicts[0].reason").value("MALFORMED"));

    assertThat(storedEquipment(placeId)).isEqualTo(before);
    assertThat(storedEquipment(strangerPlaceId)).isEqualTo(strangerBefore);
    assertThat(jdbc.queryForObject("SELECT name FROM places WHERE id = ?", String.class, placeId))
        .isEqualTo("Gym");
  }

  private static final String NATIVE_KG_BARBELL =
      POUND_BARBELL.replace("lb", "kg").replace(":45", ":20");
  private static final String REMOVE_LB =
      "\"nativeEquipmentVersion\":1,\"removeNativeEquipment\":[{\"kind\":\"BARBELL\",\"unit\":\"lb\"}]";

  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
  void should_preserveBothNativeUnits_when_unmarkedRenameArchiveOrMarkedOmission(boolean sync)
      throws Exception {
    nativePair();
    String[] bodies = {
      "{\"name\":\"Rename\",\"archived\":true}",
      "{\"name\":\"Rename marked\",\"nativeEquipmentVersion\":1}",
      "{\"name\":\"Rename empty\",\"mode\":\"INFERRED\",\"equipment\":[],\"nativeEquipmentVersion\":1}"
    };
    for (int version = 0; version < bodies.length; version++) {
      write(sync, placeId, version, bodies[version]).andExpect(status().isOk());
      assertThat(storedUnits()).containsExactly("kg", "lb");
      assertThat(storedVersion(placeId)).isEqualTo(version + 1);
      assertThat(storedMode()).isEqualTo("DESCRIBED");
    }
  }

  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
  void should_removeOnlyExplicitKeyAndInferOnlyAfterLastRemoval(boolean sync) throws Exception {
    nativePair();
    String strangerBefore = storedEquipment(strangerPlaceId);
    write(
            sync,
            placeId,
            0,
            "{\"name\":\"Gym\",\"mode\":\"INFERRED\",\"equipment\":[]," + REMOVE_LB + "}")
        .andExpect(status().isOk());
    assertThat(storedUnits()).containsExactly("kg");
    assertThat(storedMode()).isEqualTo("DESCRIBED");
    assertThat(storedVersion(placeId)).isEqualTo(1);
    assertThat(storedEquipment(placeId))
        .doesNotContain("nativeEquipmentVersion", "removeNativeEquipment");
    write(
            sync,
            placeId,
            1,
            "{\"name\":\"Gym\",\"mode\":\"DESCRIBED\",\"equipment\":[],"
                + REMOVE_LB.replace("lb", "kg")
                + "}")
        .andExpect(status().isOk());
    assertThat(storedUnits()).isEmpty();
    assertThat(storedMode()).isEqualTo("INFERRED");
    assertThat(storedVersion(placeId)).isEqualTo(2);
    assertThat(storedEquipment(strangerPlaceId)).isEqualTo(strangerBefore);
    assertThat(storedVersion(strangerPlaceId)).isZero();
  }

  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
  void should_keepUnknownRemovalANoopAndCompareDecimalSpellingByIdentity(boolean sync)
      throws Exception {
    nativePair();
    String incoming = POUND_BARBELL.replace("\"base\":45", "\"base\":45.0");
    write(
            sync,
            placeId,
            0,
            "{\"name\":\"Changed\",\"equipment\":["
                + incoming
                + "],"
                + REMOVE_LB.replace("BARBELL", "CABLE")
                + "}")
        .andExpect(status().isOk());
    assertThat(storedUnits()).containsExactly("lb", "kg");
    assertThat(storedVersion(placeId)).isEqualTo(1);
  }

  static java.util.stream.Stream<org.junit.jupiter.params.provider.Arguments> invalidCommands() {
    java.util.List<String> commands =
        java.util.List.of(
            "\"equipment\":[],\"nativeEquipmentVersion\":2",
            "\"equipment\":[],\"nativeEquipmentVersion\":1.5",
            "\"equipment\":[],\"removeNativeEquipment\":[{\"kind\":\"BARBELL\",\"unit\":\"lb\"}]",
            "\"equipment\":[],\"nativeEquipmentVersion\":null,\"removeNativeEquipment\":[{\"kind\":\"BARBELL\",\"unit\":\"lb\"}]",
            REMOVE_LB,
            "\"equipment\":[null]," + REMOVE_LB,
            "\"equipment\":[],\"nativeEquipmentVersion\":1,\"removeNativeEquipment\":[{\"kind\":\"BARBELL\"}]",
            "\"equipment\":[],\"nativeEquipmentVersion\":1,\"removeNativeEquipment\":[{\"kind\":\"barbell\",\"unit\":\"oz\"}]",
            "\"equipment\":[],\"nativeEquipmentVersion\":1,\"removeNativeEquipment\":[null]",
            "\"equipment\":[],\"nativeEquipmentVersion\":1,\"removeNativeEquipment\":[{\"kind\":\"BARBELL\",\"unit\":\"lb\"},{\"kind\":\"BARBELL\",\"unit\":\"lb\"}]",
            "\"equipment\":[" + POUND_BARBELL + "]," + REMOVE_LB);
    return commands.stream()
        .flatMap(
            command ->
                java.util.stream.Stream.of(
                    org.junit.jupiter.params.provider.Arguments.of(false, command),
                    org.junit.jupiter.params.provider.Arguments.of(true, command)));
  }

  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.MethodSource("invalidCommands")
  void should_refuseMalformedCommandsWithoutRollbackOnlyOrDatabaseChanges(
      boolean sync, String command) throws Exception {
    String before = storedEquipment(placeId);
    String strangerBefore = storedEquipment(strangerPlaceId);
    var result =
        write(sync, placeId, 0, "{\"name\":\"Changed\",\"archived\":true," + command + "}");
    if (sync) {
      result
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.conflicts[0].reason").value("MALFORMED"));
    } else {
      result.andExpect(status().isBadRequest());
    }
    assertThat(storedEquipment(placeId)).isEqualTo(before);
    assertThat(storedVersion(placeId)).isZero();
    assertThat(jdbc.queryForObject("SELECT name FROM places WHERE id = ?", String.class, placeId))
        .isEqualTo("Gym");
    assertThat(storedEquipment(strangerPlaceId)).isEqualTo(strangerBefore);
    assertThat(storedVersion(strangerPlaceId)).isZero();
  }

  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.CsvSource({
    "false,false",
    "false,true",
    "true,false",
    "true,true"
  })
  void should_conflictStaleReplayThenPreserveOmissionOrAcceptExplicitRemoval(
      boolean sync, boolean removalIntent) throws Exception {
    nativePair();
    String omission = "{\"name\":\"Gym\",\"equipment\":[],\"nativeEquipmentVersion\":1}";
    String removal = "{\"name\":\"Gym\",\"equipment\":[]," + REMOVE_LB + "}";
    String changed = POUND_BARBELL.replace("\"base\":45", "\"base\":50");
    write(sync, placeId, 0, "{\"name\":\"Server\",\"equipment\":[" + changed + "]}")
        .andExpect(status().isOk());
    String atOne = storedEquipment(placeId);
    assertConflict(sync, 0, removal, 1);
    assertThat(storedEquipment(placeId)).isEqualTo(atOne);
    assertThat(storedVersion(placeId)).isEqualTo(1);
    String replay = removalIntent ? removal : omission;
    write(sync, placeId, 1, replay).andExpect(status().isOk());
    if (removalIntent) {
      assertThat(storedUnits()).containsExactly("kg");
    } else {
      assertThat(storedUnits()).containsExactly("lb", "kg");
      assertThat(storedEquipment(placeId)).contains("50");
    }
    assertThat(storedVersion(placeId)).isEqualTo(2);
    write(sync, placeId, 2, "{\"name\":\"Another server change\",\"archived\":true}")
        .andExpect(status().isOk());
    String afterServerChange = storedEquipment(placeId);
    assertConflict(sync, 2, replay, 3);
    assertThat(storedEquipment(placeId)).isEqualTo(afterServerChange);
    assertThat(storedVersion(placeId)).isEqualTo(3);
  }

  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
  void should_hideForeignVersionAndPayload_when_nativeRemovalTargetsAnotherOwner(boolean sync)
      throws Exception {
    jdbc.update("UPDATE places SET version = 5 WHERE id = ?", strangerPlaceId);
    String before = storedEquipment(strangerPlaceId);
    var result =
        write(sync, strangerPlaceId, 0, "{\"name\":\"Hijack\",\"equipment\":[]," + REMOVE_LB + "}");
    if (sync) {
      result
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.conflicts[0].reason").value("FORBIDDEN"))
          .andExpect(jsonPath("$.conflicts[0].serverVersion").doesNotExist())
          .andExpect(jsonPath("$.conflicts[0].serverPayload").doesNotExist());
    } else {
      result.andExpect(status().isNotFound()).andExpect(jsonPath("$.serverVersion").doesNotExist());
    }
    assertThat(storedEquipment(strangerPlaceId)).isEqualTo(before);
    assertThat(storedVersion(strangerPlaceId)).isEqualTo(5);
  }

  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
  void should_refuseCreateRemovalsAndAcceptEmptyCommandsWithoutPersistingThem(boolean sync)
      throws Exception {
    UUID id = UuidV7.generate();
    String invalid = "{\"id\":\"" + id + "\",\"name\":\"New\",\"equipment\":[]," + REMOVE_LB + "}";
    var result = createWrite(sync, id, invalid);
    if (sync) {
      result
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.conflicts[0].reason").value("MALFORMED"));
    } else {
      result.andExpect(status().isBadRequest());
    }
    assertThat(jdbc.queryForObject("SELECT count(*) FROM places WHERE id = ?", Integer.class, id))
        .isZero();
    String valid =
        "{\"id\":\""
            + id
            + "\",\"name\":\"New\",\"equipment\":["
            + POUND_BARBELL
            + "],\"nativeEquipmentVersion\":1,\"removeNativeEquipment\":[]}";
    var created = createWrite(sync, id, valid);
    if (sync) {
      created.andExpect(status().isOk()).andExpect(jsonPath("$.conflicts").isEmpty());
    } else {
      created
          .andExpect(status().isCreated())
          .andExpect(jsonPath("$.nativeEquipmentVersion").doesNotExist())
          .andExpect(jsonPath("$.removeNativeEquipment").doesNotExist());
    }
    assertThat(storedEquipment(id))
        .contains("lb")
        .doesNotContain("nativeEquipmentVersion", "removeNativeEquipment");
    assertThat(storedVersion(id)).isZero();
  }

  private void assertConflict(boolean sync, int version, String payload, int live)
      throws Exception {
    var result = write(sync, placeId, version, payload);
    if (sync) {
      result
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.conflicts[0].reason").value("VERSION_MISMATCH"))
          .andExpect(jsonPath("$.conflicts[0].serverVersion").value(live));
    } else {
      result
          .andExpect(status().isConflict())
          .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
    }
  }

  private void nativePair() {
    jdbc.update(
        "UPDATE places SET equipment = ?::jsonb WHERE id = ?",
        "[" + NATIVE_KG_BARBELL + "," + POUND_BARBELL + "]",
        placeId);
  }

  private int storedVersion(UUID id) {
    return jdbc.queryForObject("SELECT version FROM places WHERE id = ?", Integer.class, id);
  }

  private String storedMode() {
    return jdbc.queryForObject("SELECT mode FROM places WHERE id = ?", String.class, placeId);
  }

  private org.springframework.test.web.servlet.ResultActions createWrite(
      boolean sync, UUID id, String body) throws Exception {
    return sync
        ? push(id, null, body)
        : mockMvc.perform(
            post("/api/v1/places")
                .header("Authorization", bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
  }

  private org.springframework.test.web.servlet.ResultActions write(
      boolean sync, UUID id, int version, String body) throws Exception {
    return sync
        ? push(id, version, body)
        : mockMvc.perform(
            patch("/api/v1/places/{id}", id)
                .header("Authorization", bearer())
                .header("If-Match", String.valueOf(version))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
  }

  private String storedEquipment(UUID id) {
    return jdbc.queryForObject("SELECT equipment::text FROM places WHERE id = ?", String.class, id);
  }

  // ------------------------------------------------------------------------------- fixtures

  private org.springframework.test.web.servlet.ResultActions rest(String body) throws Exception {
    return mockMvc.perform(
        patch("/api/v1/places/{id}", placeId)
            .header("Authorization", bearer())
            .header("If-Match", "0")
            .contentType(MediaType.APPLICATION_JSON)
            .content(body));
  }

  private org.springframework.test.web.servlet.ResultActions push(String payloadJson)
      throws Exception {
    return push(placeId, 0, payloadJson);
  }

  private org.springframework.test.web.servlet.ResultActions push(
      UUID id, Integer version, String payloadJson) throws Exception {
    String body =
        "{\"clientId\":\""
            + UuidV7.generate()
            + "\",\"mutations\":[{\"entityType\":\"PLACE\",\"operation\":\"UPSERT\",\"entityId\":\""
            + id
            + "\",\"baseVersion\":"
            + version
            + ",\"clientUpdatedAt\":\"2026-10-10T06:00:00Z\",\"payload\":"
            + payloadJson
            + "}]}";
    return mockMvc.perform(
        post("/api/v1/sync/push")
            .header("Authorization", bearer())
            .contentType(MediaType.APPLICATION_JSON)
            .content(body));
  }

  private java.util.List<String> storedUnits() throws Exception {
    String json =
        jdbc.queryForObject(
            "SELECT equipment::text FROM places WHERE id = ?", String.class, placeId);
    java.util.List<String> units = new java.util.ArrayList<>();
    for (JsonNode entry : objectMapper.readTree(json)) {
      JsonNode unit = entry.path("unit");
      units.add(unit.isString() ? unit.asString() : null);
    }
    return units;
  }

  private UUID insertUser(String userEmail) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        userEmail,
        "$2a$12$notarealhash",
        "Native Eq Probe");
    return id;
  }

  private UUID seedPlace(UUID ownerId) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO places (id, owner_id, name, mode, equipment) VALUES (?, ?, 'Gym', 'DESCRIBED',"
            + " ?::jsonb)",
        id,
        ownerId,
        "[" + KG_DUMBBELL + "," + POUND_BARBELL + "]");
    return id;
  }

  private String bearer() {
    return "Bearer " + AccessTokens.forStoredUser(jdbc, jwtService, userId, email, Role.USER);
  }
}
