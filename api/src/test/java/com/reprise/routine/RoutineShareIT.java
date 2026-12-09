package com.reprise.routine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.fixture.AccessTokens;
import com.reprise.security.JwtService;
import com.reprise.user.Role;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@AutoConfigureMockMvc
class RoutineShareIT extends AbstractIntegrationTest {

  private static final String SHARES = "/api/v1/routine-shares";

  @Autowired private MockMvc mvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private DataSource dataSource;
  @Autowired private JwtService jwt;
  @Autowired private ObjectMapper json;
  @Autowired private RoutineShareRepository shares;

  private UUID a;
  private UUID b;
  private UUID c;
  private UUID routine;
  private String aToken;
  private String bToken;
  private String cToken;

  @BeforeEach
  void setUp() {
    clearUsers();
    a = user("a@example.com", "Alice");
    b = user("b@example.com", "Bob");
    c = user("c@example.com", "Carol");
    aToken = token(a, "a@example.com");
    bToken = token(b, "b@example.com");
    cToken = token(c, "c@example.com");
    routine = fixture.routine(a, "Leg Day");
  }

  @AfterEach
  void clearUsers() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_roundTripEmailShare_when_recipientAccepts() throws Exception {
    UUID catalogue = exercise(null, "Squat", "squat");
    UUID custom = exercise(a, "Bulgarian Split Squat", "bulgarian split squat");
    entry(routine, catalogue, 0);
    entry(routine, custom, 1);
    UUID origin = fixture.routine(a, "Original");
    UUID place = fixture.place(a, "Gym");
    jdbc.update(
        "UPDATE routines SET place_id = ?, origin_routine_id = ?, is_archived = true WHERE id = ?",
        place,
        origin,
        routine);

    emailShare(routine, "B@Example.COM");
    JsonNode incoming = list("incoming", bToken);
    assertThat(incoming.path("items").size()).isOne();
    assertThat(incoming.at("/items/0/sharedBy/displayName").asText()).isEqualTo("Alice");
    UUID share = UUID.fromString(incoming.at("/items/0/id").asText());
    mvc.perform(get(SHARES + "/" + share).header("Authorization", bToken))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.routineName").value("Leg Day"))
        .andExpect(jsonPath("$.exercises.length()").value(2));

    UUID copy = acceptId(share, bToken);
    Map<String, Object> copied = jdbc.queryForMap("SELECT * FROM routines WHERE id = ?", copy);
    assertThat(copied.get("owner_id")).isEqualTo(b);
    assertThat(copied.get("place_id")).isNull();
    assertThat(copied.get("origin_routine_id")).isNull();
    assertThat(copied.get("is_archived")).isEqualTo(false);
    List<Map<String, Object>> children = children(copy);
    assertThat(children).hasSize(2);
    assertThat(children).allSatisfy(row -> assertThat(row.get("target_weight_kg")).isNull());
    assertThat(children.getFirst().get("exercise_id")).isEqualTo(catalogue);
    assertThat(children)
        .allSatisfy(
            row -> {
              UUID exerciseId = (UUID) row.get("exercise_id");
              assertThat(exerciseId).isNotNull().isNotEqualTo(custom);
              if (!exerciseId.equals(catalogue)) {
                assertThat(
                        jdbc.queryForObject(
                            "SELECT owner_id FROM exercises WHERE id = ?", UUID.class, exerciseId))
                    .isEqualTo(b);
              }
            });
    assertThat(
            jdbc.queryForList(
                "SELECT target_weight_kg FROM routine_exercises WHERE routine_id = ?",
                BigDecimal.class,
                routine))
        .containsExactly(new BigDecimal("60.00"), new BigDecimal("60.00"));
    mvc.perform(get(SHARES + "/outgoing").header("Authorization", aToken))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(1))
        .andExpect(jsonPath("$.items[0].id").value(share.toString()))
        .andExpect(jsonPath("$.items[0].status").value("ACCEPTED"))
        .andExpect(jsonPath("$.items[0].recipient.displayName").value("Bob"));
  }

  @Test
  void should_hidePendingEmailShareFromSharer_when_listingOutgoing() throws Exception {
    emailShare(routine, "B@Example.COM");
    assertThat(list("incoming", bToken).path("items").size()).isOne();
    assertThat(list("outgoing", aToken).path("items").isEmpty()).isTrue();
  }

  @Test
  void should_answerIdentically_when_emailUnknownOrKnown() throws Exception {
    MvcResult known = emailShare(routine, "B@Example.COM");
    MvcResult unknown = emailShare(routine, "unknown@example.com");
    assertThat(unknown.getResponse().getStatus()).isEqualTo(known.getResponse().getStatus());
    assertThat(unknown.getResponse().getContentAsByteArray())
        .isEqualTo(known.getResponse().getContentAsByteArray());
    assertThat(known.getResponse().getContentAsString()).isEqualTo("{}");
    assertThat(jdbc.queryForObject("SELECT count(*) FROM routine_shares", Integer.class)).isOne();
  }

  @Test
  void should_refuseThirdUser_when_usingAnothersEmailShare() throws Exception {
    emailShare(routine, "B@Example.COM");
    UUID share = incomingId();
    mvc.perform(get(SHARES + "/" + share).header("Authorization", cToken))
        .andExpect(status().isNotFound());
    mvc.perform(post(SHARES + "/" + share + "/accept").header("Authorization", cToken))
        .andExpect(status().isNotFound());
    assertThat(routineCount(c)).isZero();
  }

  @Test
  void should_roundTripLink_when_anyoneWithLinkAcceptsTwice() throws Exception {
    JsonNode link = link(routine, true);
    UUID first = acceptLink(link, bToken);
    UUID second = acceptLink(link, cToken);
    assertThat(first).isNotEqualTo(second);
    assertThat(jdbc.queryForObject("SELECT owner_id FROM routines WHERE id = ?", UUID.class, first))
        .isEqualTo(b);
    assertThat(
            jdbc.queryForObject("SELECT owner_id FROM routines WHERE id = ?", UUID.class, second))
        .isEqualTo(c);
    mvc.perform(get(SHARES + "/outgoing").header("Authorization", aToken))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(1))
        .andExpect(jsonPath("$.items[0].id").value(link.path("id").asText()))
        .andExpect(jsonPath("$.items[0].acceptedCount").value(2))
        .andExpect(jsonPath("$.items[0].status").value("PENDING"));
  }

  @Test
  void should_yieldOneCopy_when_twoAcceptsRaceOnSingleUseLink() throws Exception {
    JsonNode link = link(routine, false);
    CountDownLatch ready = new CountDownLatch(2);
    CountDownLatch start = new CountDownLatch(1);
    try (var executor = Executors.newFixedThreadPool(2)) {
      var first = executor.submit(() -> raceAccept(link, bToken, ready, start));
      var second = executor.submit(() -> raceAccept(link, cToken, ready, start));
      try {
        assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
      } finally {
        start.countDown();
      }
      assertThat(List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS)))
          .containsExactlyInAnyOrder(201, 404);
    }
    assertThat(routineCount(b) + routineCount(c)).isOne();
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM routine_shares WHERE status = 'ACCEPTED'", Integer.class))
        .isOne();
  }

  @Test
  void should_refuseAccept_when_concurrentDeleteOfSourceRoutineCommits() throws Exception {
    // given: a single-use link, and the sharer's delete of the source routine running but not yet
    // committed — it holds the routine row and has tombstoned the entries
    JsonNode link = link(routine, false);
    try (Connection deleting = dataSource.getConnection();
        var executor = Executors.newSingleThreadExecutor()) {
      deleting.setAutoCommit(false);
      try (var statement = deleting.createStatement()) {
        statement.executeUpdate(
            "UPDATE routine_exercises SET deleted_at = now() WHERE routine_id = '" + routine + "'");
        statement.executeUpdate(
            "UPDATE routines SET deleted_at = now(), version = version + 1 WHERE id = '"
                + routine
                + "'");
      }

      // when: B accepts meanwhile, and the delete then commits
      var accepted =
          executor.submit(
              () ->
                  mvc.perform(post(linkRoute(link) + "/accept").header("Authorization", bToken))
                      .andReturn()
                      .getResponse()
                      .getStatus());
      Thread.sleep(500);
      deleting.commit();

      // then: the accept waited for the delete and refused, rather than copying a routine that
      // was being deleted — and the single-use link was not spent
      assertThat(accepted.get(30, TimeUnit.SECONDS)).isEqualTo(404);
    }
    assertThat(routineCount(b)).isZero();
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM routine_shares WHERE status = 'ACCEPTED'", Integer.class))
        .isZero();
  }

  @Test
  void should_hideShare_when_routineDeleted() throws Exception {
    emailShare(routine, "B@Example.COM");
    UUID share = incomingId();
    mvc.perform(
            delete("/api/v1/routines/" + routine)
                .header("Authorization", aToken)
                .header("If-Match", 0))
        .andExpect(status().isNoContent());
    assertThat(list("incoming", bToken).path("items").isEmpty()).isTrue();
    mvc.perform(get(SHARES + "/" + share).header("Authorization", bToken))
        .andExpect(status().isNotFound());
    mvc.perform(post(SHARES + "/" + share + "/accept").header("Authorization", bToken))
        .andExpect(status().isNotFound());
    assertThat(routineCount(b)).isZero();
  }

  @Test
  void should_previewLinkWithoutAuth_when_tokenValid() throws Exception {
    JsonNode link = link(routine, true);
    mvc.perform(get(linkRoute(link)))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.routineName").value("Leg Day"))
        .andExpect(jsonPath("$.sharedBy.displayName").value("Alice"));
  }

  @Test
  void should_answer403_when_apiTokenCallsShareRoute() throws Exception {
    JsonNode created =
        body(
            mvc.perform(
                    post("/api/v1/api-tokens")
                        .header("Authorization", aToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Routine reader\",\"scopes\":[\"routines:read\"]}"))
                .andExpect(status().isCreated())
                .andReturn());
    String apiToken = "Bearer " + created.path("token").asText();
    mvc.perform(get("/api/v1/routines/" + routine).header("Authorization", apiToken))
        .andExpect(status().isOk());
    mvc.perform(get(SHARES + "/outgoing").header("Authorization", apiToken))
        .andExpect(status().isForbidden());
    mvc.perform(
            post("/api/v1/routines/" + routine + "/shares")
                .header("Authorization", apiToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"B@Example.COM\"}"))
        .andExpect(status().isForbidden());
    assertThat(jdbc.queryForObject("SELECT count(*) FROM routine_shares", Integer.class)).isZero();
  }

  @Test
  void should_adoptCustomExerciseOnce_when_twoEntriesReferenceIt() throws Exception {
    UUID custom = exercise(a, "Bulgarian Split Squat", "bulgarian split squat");
    entry(routine, custom, 0);
    entry(routine, custom, 1);
    UUID copy = acceptLink(link(routine, true), bToken);
    List<Map<String, Object>> children = children(copy);
    assertThat(children).hasSize(2);
    UUID adopted =
        jdbc.queryForObject("SELECT id FROM exercises WHERE owner_id = ?", UUID.class, b);
    assertThat(adopted).isNotEqualTo(custom);
    assertThat(children)
        .extracting(row -> row.get("exercise_id"))
        .containsExactly(adopted, adopted);
  }

  @Test
  void should_reuseOwnedExercise_when_customNameDiffersInCaseAndWhitespace() throws Exception {
    UUID owned = exercise(b, "Bulgarian Split Squat", "bulgarian split squat");
    UUID custom = exercise(a, "bulgarian  split squat", "bulgarian split squat");
    entry(routine, custom, 0);
    UUID copy = acceptLink(link(routine, true), bToken);
    assertThat(children(copy)).extracting(row -> row.get("exercise_id")).containsExactly(owned);
    assertThat(jdbc.queryForList("SELECT id FROM exercises WHERE owner_id = ?", UUID.class, b))
        .containsExactly(owned);
  }

  @Test
  void should_excludeExpiredAndDeletedShares_when_queryingIncomingAtExpiryBoundary()
      throws Exception {
    UUID expiredRoutine = fixture.routine(a, "Expired");
    UUID deletedRoutine = fixture.routine(a, "Deleted");
    emailShare(routine, "B@Example.COM");
    UUID live = incomingId();
    emailShare(expiredRoutine, "B@Example.COM");
    emailShare(deletedRoutine, "B@Example.COM");
    Instant now = Instant.parse("2026-10-14T12:00:00Z");
    jdbc.update("UPDATE routine_shares SET expires_at = ?", Timestamp.from(now.plusSeconds(60)));
    jdbc.update(
        "UPDATE routine_shares SET expires_at = ? WHERE routine_id = ?",
        Timestamp.from(now),
        expiredRoutine);
    jdbc.update(
        "UPDATE routines SET deleted_at = ? WHERE id = ?", Timestamp.from(now), deletedRoutine);

    assertThat(shares.findIncoming(b, now, false, null, null, PageRequest.of(0, 10)))
        .extracting(RoutineShare::getId)
        .containsExactly(live);
  }

  @Test
  void should_filterOutgoingByRoutine_when_routineIdProvided() throws Exception {
    UUID other = fixture.routine(a, "Other");
    JsonNode first = link(routine, true);
    JsonNode second = link(other, true);
    List<String> all = itemIds(list("outgoing", aToken));
    assertThat(all)
        .containsExactlyInAnyOrder(first.path("id").asText(), second.path("id").asText());
    JsonNode filtered =
        body(
            mvc.perform(
                    get(SHARES + "/outgoing")
                        .header("Authorization", aToken)
                        .param("routineId", routine.toString()))
                .andExpect(status().isOk())
                .andReturn());
    assertThat(itemIds(filtered)).containsExactly(first.path("id").asText());
    assertThat(list("outgoing", bToken).path("items").isEmpty()).isTrue();
  }

  @Test
  void should_pageIncomingExactlyOnce_when_createdAtTies() throws Exception {
    emailShare(routine, "B@Example.COM");
    UUID other = fixture.routine(a, "Other");
    emailShare(other, "B@Example.COM");
    assertTiedPages("incoming", bToken);
  }

  @Test
  void should_pageOutgoingExactlyOnce_when_createdAtTies() throws Exception {
    link(routine, true);
    link(routine, true);
    assertTiedPages("outgoing", aToken);
  }

  @Test
  void should_groupAcceptedCountPerLink_when_multipleLinksHaveAcceptances() throws Exception {
    JsonNode first = link(routine, true);
    JsonNode second = link(routine, true);
    JsonNode unused = link(routine, true);
    acceptLink(first, bToken);
    acceptLink(first, cToken);
    acceptLink(second, bToken);
    JsonNode outgoing = list("outgoing", aToken);
    assertThat(outgoing.path("items").size()).isEqualTo(3);
    Map<String, Integer> expected =
        Map.of(
            first.path("id").asText(),
            2,
            second.path("id").asText(),
            1,
            unused.path("id").asText(),
            0);
    for (JsonNode item : outgoing.path("items")) {
      assertThat(item.path("acceptedCount").asInt())
          .isEqualTo(expected.get(item.path("id").asText()));
      assertThat(item.path("status").asText()).isEqualTo("PENDING");
    }
  }

  private void assertTiedPages(String direction, String authorization) throws Exception {
    jdbc.update(
        "UPDATE routine_shares SET created_at = ?",
        Timestamp.from(Instant.parse("2026-10-14T10:00:00Z")));
    List<String> expected =
        jdbc.queryForList("SELECT id::text FROM routine_shares ORDER BY id DESC", String.class);
    assertThat(expected).hasSize(2);
    JsonNode first =
        body(
            mvc.perform(
                    get(SHARES + "/" + direction)
                        .header("Authorization", authorization)
                        .param("limit", "1"))
                .andExpect(status().isOk())
                .andReturn());
    assertThat(itemIds(first)).containsExactly(expected.getFirst());
    assertThat(first.path("hasMore").asBoolean()).isTrue();
    assertThat(first.path("nextCursor").asText()).isNotBlank();
    JsonNode second =
        body(
            mvc.perform(
                    get(SHARES + "/" + direction)
                        .header("Authorization", authorization)
                        .param("limit", "1")
                        .param("cursor", first.path("nextCursor").asText()))
                .andExpect(status().isOk())
                .andReturn());
    assertThat(itemIds(second)).containsExactly(expected.getLast());
    assertThat(second.path("hasMore").asBoolean()).isFalse();
    assertThat(second.path("nextCursor").isMissingNode() || second.path("nextCursor").isNull())
        .isTrue();
  }

  private List<String> itemIds(JsonNode page) {
    return page.path("items").valueStream().map(item -> item.path("id").asText()).toList();
  }

  private int raceAccept(
      JsonNode link, String authorization, CountDownLatch ready, CountDownLatch start)
      throws Exception {
    ready.countDown();
    if (!start.await(10, TimeUnit.SECONDS)) {
      throw new IllegalStateException("Accept race did not start");
    }
    return mvc.perform(post(linkRoute(link) + "/accept").header("Authorization", authorization))
        .andReturn()
        .getResponse()
        .getStatus();
  }

  private UUID user(String email, String name) {
    UUID id = fixture.user().id();
    jdbc.update(
        "UPDATE users SET email = ?::citext, display_name = ? WHERE id = ?", email, name, id);
    return id;
  }

  private String token(UUID id, String email) {
    return "Bearer " + AccessTokens.forStoredUser(jdbc, jwt, id, email, Role.USER);
  }

  private UUID exercise(UUID owner, String name, String normalized) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO exercises (id, owner_id, name, name_normalized, source) VALUES (?, ?, ?, ?, ?)",
        id,
        owner,
        name,
        normalized,
        owner == null ? "FREE_EXERCISE_DB" : "USER");
    return id;
  }

  private void entry(UUID routineId, UUID exerciseId, int order) {
    jdbc.update(
        "INSERT INTO routine_exercises (id, routine_id, exercise_id, order_index, target_weight_kg) VALUES (?, ?, ?, ?, 60.00)",
        UuidV7.generate(),
        routineId,
        exerciseId,
        order);
  }

  private List<Map<String, Object>> children(UUID copy) {
    return jdbc.queryForList(
        "SELECT * FROM routine_exercises WHERE routine_id = ? ORDER BY order_index", copy);
  }

  private int routineCount(UUID owner) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM routines WHERE owner_id = ?", Integer.class, owner);
  }

  private MvcResult emailShare(UUID routineId, String email) throws Exception {
    return mvc.perform(
            post("/api/v1/routines/" + routineId + "/shares")
                .header("Authorization", aToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("email", email))))
        .andExpect(status().isAccepted())
        .andReturn();
  }

  private JsonNode link(UUID routineId, boolean reusable) throws Exception {
    JsonNode result =
        body(
            mvc.perform(
                    post("/api/v1/routines/" + routineId + "/shares")
                        .header("Authorization", aToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                            json.writeValueAsString(
                                Map.of("link", Map.of("reusable", reusable, "expiresInDays", 7)))))
                .andExpect(status().isCreated())
                .andReturn());
    assertThat(result.path("url").asText()).matches("/share/[A-Za-z0-9_-]{43}");
    return result;
  }

  private String linkRoute(JsonNode link) {
    return SHARES + "/token/" + link.path("url").asText().substring("/share/".length());
  }

  private UUID incomingId() throws Exception {
    return UUID.fromString(list("incoming", bToken).at("/items/0/id").asText());
  }

  private JsonNode list(String direction, String authorization) throws Exception {
    return body(
        mvc.perform(get(SHARES + "/" + direction).header("Authorization", authorization))
            .andExpect(status().isOk())
            .andReturn());
  }

  private UUID acceptId(UUID share, String authorization) throws Exception {
    return UUID.fromString(
        body(mvc.perform(
                    post(SHARES + "/" + share + "/accept").header("Authorization", authorization))
                .andExpect(status().isCreated())
                .andReturn())
            .path("routineId")
            .asText());
  }

  private UUID acceptLink(JsonNode link, String authorization) throws Exception {
    return UUID.fromString(
        body(mvc.perform(post(linkRoute(link) + "/accept").header("Authorization", authorization))
                .andExpect(status().isCreated())
                .andReturn())
            .path("routineId")
            .asText());
  }

  private JsonNode body(MvcResult result) throws Exception {
    return json.readTree(result.getResponse().getContentAsString());
  }
}
