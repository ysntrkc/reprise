package com.reprise.symptom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.fixture.AccessTokens;
import com.reprise.security.CurrentUser;
import com.reprise.security.JwtService;
import com.reprise.security.crypto.EncryptedStringConverter;
import com.reprise.user.Role;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** The symptom REST routes end to end, with two real users (spec 2026-10-04 §8). */
@AutoConfigureMockMvc
@TestPropertySource(properties = "app.features.mcp-write-tools=true")
class SymptomRestIT extends AbstractIntegrationTest {

  private static final String ENTRIES = "/api/v1/symptoms";
  private static final String ISSUES = "/api/v1/symptom-issues";
  private static final Instant CLIENT_AT = Instant.parse("2020-04-05T12:00:00Z");

  @Autowired private MockMvc mvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private ObjectMapper json;
  @Autowired private SymptomService service;
  @Autowired private JwtService jwtService;
  @Autowired private EncryptedStringConverter converter;

  private UUID userA;
  private UUID userB;

  @BeforeEach
  void twoUsers() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    userA = fixture.user().id();
    userB = fixture.user().id();
  }

  @AfterEach
  void clearUsers() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_listOnlyTheCallersLiveEntriesNewestFirst_when_paging() throws Exception {
    // Given: three of A's entries, one tombstoned, and one of B's
    UUID older = entry(userA, "2020-03-01", "A older", null);
    UUID newer = entry(userA, "2020-03-03", "A newer", null);
    UUID sameDay = entry(userA, "2020-03-03", "A same day", null);
    UUID gone = entry(userA, "2020-03-02", "A gone", null);
    jdbc.update("UPDATE symptom_entries SET deleted_at = now() WHERE id = ?", gone);
    entry(userB, "2020-03-03", "B private", null);

    // When: A reads the first page of two
    String first =
        mvc.perform(get(ENTRIES).param("limit", "2").with(as(userA)))
            .andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(content().string(not(containsString("B private"))))
            .andReturn()
            .getResponse()
            .getContentAsString();
    JsonNode page = json.readTree(first);

    // Then: occurredOn desc, then id desc. Two UUIDv7s minted in the same millisecond differ only
    // in
    // random bits, so the shared day's order is the ids' byte order (Postgres compares uuid
    // bytewise,
    // which is the order of their lowercase hex strings), not the order they were created in.
    boolean sameDayFirst = sameDay.toString().compareTo(newer.toString()) > 0;
    UUID top = sameDayFirst ? sameDay : newer;
    assertThat(page.get("items").get(0).get("id").asText()).isEqualTo(top.toString());
    assertThat(page.get("items").get(1).get("id").asText())
        .isEqualTo((sameDayFirst ? newer : sameDay).toString());
    assertThat(page.get("items").get(0).get("description").asText())
        .isEqualTo(sameDayFirst ? "A same day" : "A newer");
    assertThat(page.get("hasMore").asBoolean()).isTrue();

    // And: the cursor yields the rest, without the tombstone
    mvc.perform(
            get(ENTRIES)
                .param("limit", "2")
                .param("cursor", page.get("nextCursor").asText())
                .with(as(userA)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(1))
        .andExpect(jsonPath("$.items[0].id").value(older.toString()))
        .andExpect(jsonPath("$.hasMore").value(false));
  }

  @Test
  void should_applyAnInclusiveRange_when_fromAndToAreGiven() throws Exception {
    // Given
    entry(userA, "2020-03-01", "before", null);
    UUID inside = entry(userA, "2020-03-02", "inside", null);
    entry(userA, "2020-03-03", "after", null);

    // When/Then
    mvc.perform(get(ENTRIES).param("from", "2020-03-02").param("to", "2020-03-02").with(as(userA)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(1))
        .andExpect(jsonPath("$.items[0].id").value(inside.toString()));
  }

  @Test
  void should_filterBeforePagingAndKeepOwnerScope_when_regionAndSeverityAreSupplied()
      throws Exception {
    UUID low = filteredEntry(userA, "2020-03-01", "KNEE_LEFT", 2);
    UUID five = filteredEntry(userA, "2020-03-02", "KNEE_LEFT", 5);
    UUID seven = filteredEntry(userA, "2020-03-03", "KNEE_LEFT", 7);
    UUID back = filteredEntry(userA, "2020-03-04", "LOWER_BACK", 8);
    UUID outside = filteredEntry(userA, "2020-02-28", "KNEE_LEFT", 9);
    filteredEntry(userB, "2020-03-03", "KNEE_LEFT", 9);
    UUID gone = filteredEntry(userA, "2020-03-03", "KNEE_LEFT", 10);
    jdbc.update("UPDATE symptom_entries SET deleted_at = now() WHERE id = ?", gone);

    mvc.perform(get(ENTRIES).param("bodyRegion", "KNEE_LEFT").with(as(userA)))
        .andExpect(status().isOk())
        .andExpect(
            jsonPath("$.items[*].id")
                .value(
                    org.hamcrest.Matchers.contains(
                        seven.toString(), five.toString(), low.toString(), outside.toString())));
    mvc.perform(get(ENTRIES).param("minSeverity", "5").with(as(userA)))
        .andExpect(status().isOk())
        .andExpect(
            jsonPath("$.items[*].id")
                .value(
                    org.hamcrest.Matchers.contains(
                        back.toString(), seven.toString(), five.toString(), outside.toString())));
    mvc.perform(
            get(ENTRIES)
                .param("bodyRegion", "KNEE_LEFT")
                .param("minSeverity", "5")
                .param("from", "2020-03-01")
                .param("to", "2020-03-03")
                .with(as(userA)))
        .andExpect(status().isOk())
        .andExpect(
            jsonPath("$.items[*].id")
                .value(org.hamcrest.Matchers.contains(seven.toString(), five.toString())));

    JsonNode first = filteredPage(null);
    assertThat(first.get("items").size()).isOne();
    assertThat(first.get("items").get(0).get("id").asText()).isEqualTo(seven.toString());
    assertThat(first.get("hasMore").asBoolean()).isTrue();
    JsonNode second = filteredPage(first.get("nextCursor").asText());
    assertThat(second.get("items").size()).isOne();
    assertThat(second.get("items").get(0).get("id").asText()).isEqualTo(five.toString());
    assertThat(second.get("hasMore").asBoolean()).isFalse();
  }

  private JsonNode filteredPage(String cursor) throws Exception {
    var request =
        get(ENTRIES)
            .param("bodyRegion", "KNEE_LEFT")
            .param("minSeverity", "5")
            .param("from", "2020-03-01")
            .param("to", "2020-03-03")
            .param("limit", "1")
            .with(as(userA));
    if (cursor != null) {
      request.param("cursor", cursor);
    }
    return json.readTree(
        mvc.perform(request)
            .andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", "no-store"))
            .andReturn()
            .getResponse()
            .getContentAsString());
  }

  private UUID filteredEntry(UUID user, String day, String region, int severity) {
    UUID id = entry(user, day, "filter fixture", null);
    jdbc.update(
        "UPDATE symptom_entries SET body_region = ?, severity = ? WHERE id = ?",
        region,
        severity,
        id);
    return id;
  }

  @Test
  void should_return404_when_theEntryIsAnotherUsersOrDeleted() throws Exception {
    // Given
    UUID mine = entry(userA, "2020-03-01", "mine", null);
    UUID theirs = entry(userB, "2020-03-01", "theirs", null);
    UUID gone = entry(userA, "2020-03-01", "gone", null);
    jdbc.update("UPDATE symptom_entries SET deleted_at = now() WHERE id = ?", gone);

    // When/Then
    mvc.perform(get(ENTRIES + "/{id}", mine).with(as(userA)))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.description").value("mine"));
    mvc.perform(get(ENTRIES + "/{id}", theirs).with(as(userA)))
        .andExpect(status().isNotFound())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(content().string(not(containsString("theirs"))));
    mvc.perform(get(ENTRIES + "/{id}", gone).with(as(userA))).andExpect(status().isNotFound());
  }

  @Test
  void should_listTheCallersIssuesNewestOpenedFirst_when_listingIssues() throws Exception {
    // Given
    UUID older = issue(userA, "Old shoulder", "2020-01-01", "2020-02-01");
    UUID newer = issue(userA, "Left knee", "2020-03-01", null);
    issue(userB, "B private issue", "2020-03-02", null);

    // When/Then
    mvc.perform(get(ISSUES).with(as(userA)))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(content().string(not(containsString("B private issue"))))
        .andExpect(jsonPath("$.items.length()").value(2))
        .andExpect(jsonPath("$.items[0].id").value(newer.toString()))
        .andExpect(jsonPath("$.items[0].title").value("Left knee"))
        .andExpect(jsonPath("$.items[0].resolvedOn").doesNotExist())
        .andExpect(jsonPath("$.items[1].id").value(older.toString()))
        .andExpect(jsonPath("$.items[1].resolvedOn").value("2020-02-01"));
  }

  @Test
  void should_answerOnlyAProblem_when_oneEntryCannotBeDecrypted() throws Exception {
    // Given: two entries, the later one's ciphertext corrupted
    entry(userA, "2020-03-01", "A readable text", null);
    UUID broken = entry(userA, "2020-03-02", "A broken text", null);
    jdbc.update(
        "UPDATE symptom_entries SET description_encrypted = ? WHERE id = ?",
        new byte[] {0x01, 0x02},
        broken);

    // When/Then: no partial page
    mvc.perform(get(ENTRIES).with(as(userA)))
        .andExpect(status().isInternalServerError())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.code").value("FIELD_DECRYPTION_FAILED"))
        .andExpect(content().string(not(containsString("A readable text"))));
  }

  @Test
  void should_pageTheIssuesAndHideTombstones_when_limitIsOne() throws Exception {
    // Given: two issues opened the same day, an older one, and a tombstoned one
    UUID older = issue(userA, "Older", "2020-01-01", null);
    UUID gone = issue(userA, "Gone", "2020-03-01", null);
    jdbc.update("UPDATE symptom_issues SET deleted_at = now() WHERE id = ?", gone);
    UUID sameDayA = issue(userA, "Same day A", "2020-02-01", null);
    UUID sameDayB = issue(userA, "Same day B", "2020-02-01", null);
    // Same openedOn, so the higher id leads. Two UUIDv7s minted in one millisecond have no fixed
    // order, so which one that is is read from the ids, not from the order they were created in.
    boolean aLeads = sameDayA.toString().compareTo(sameDayB.toString()) > 0;
    UUID sameDayFirst = aLeads ? sameDayA : sameDayB;
    UUID sameDaySecond = aLeads ? sameDayB : sameDayA;

    // When: A pages one at a time
    JsonNode page1 = json.readTree(pageOfIssues(null));
    JsonNode page2 = json.readTree(pageOfIssues(page1.get("nextCursor").asText()));
    JsonNode page3 = json.readTree(pageOfIssues(page2.get("nextCursor").asText()));

    // Then: openedOn desc, then id desc; the tombstone never appears
    assertThat(page1.get("items").get(0).get("id").asText()).isEqualTo(sameDayFirst.toString());
    assertThat(page1.get("hasMore").asBoolean()).isTrue();
    assertThat(page2.get("items").get(0).get("id").asText()).isEqualTo(sameDaySecond.toString());
    assertThat(page2.get("hasMore").asBoolean()).isTrue();
    assertThat(page3.get("items").get(0).get("id").asText()).isEqualTo(older.toString());
    assertThat(page3.get("hasMore").asBoolean()).isFalse();
  }

  @Test
  void should_readOnlyItsOwnersDiary_when_aSymptomsReadTokenCalls() throws Exception {
    // Given: a symptoms:read token of A's, and an entry each
    UUID mine = entry(userA, "2020-03-01", "A via token", null);
    entry(userB, "2020-03-01", "B via token", null);
    String token = createToken(userA, "symptoms:read");

    // When/Then
    mvc.perform(get(ENTRIES).header("Authorization", "Bearer " + token))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(1))
        .andExpect(jsonPath("$.items[0].id").value(mine.toString()))
        .andExpect(content().string(not(containsString("B via token"))));
    mvc.perform(get(ISSUES).header("Authorization", "Bearer " + token)).andExpect(status().isOk());
  }

  @Test
  void should_refuseTheDiary_when_theTokenLacksSymptomsRead() throws Exception {
    // Given
    String token = createToken(userA, "sessions:read");

    // When/Then
    mvc.perform(get(ENTRIES).header("Authorization", "Bearer " + token))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("INSUFFICIENT_SCOPE"));
  }

  private String pageOfIssues(String cursor) throws Exception {
    var request = get(ISSUES).param("limit", "1").with(as(userA));
    if (cursor != null) {
      request = request.param("cursor", cursor);
    }
    return mvc.perform(request)
        .andExpect(status().isOk())
        .andReturn()
        .getResponse()
        .getContentAsString();
  }

  private String createToken(UUID userId, String scope) throws Exception {
    String email =
        jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, userId);
    String jwt = AccessTokens.forStoredUser(jdbc, jwtService, userId, email, Role.USER);
    var created =
        mvc.perform(
                post("/api/v1/api-tokens")
                    .header("Authorization", "Bearer " + jwt)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"name\":\"Diary\",\"scopes\":[\"" + scope + "\"]}"))
            .andExpect(status().isCreated())
            .andReturn();
    return json.readTree(created.getResponse().getContentAsString()).get("token").asText();
  }

  @Test
  void should_storeTheEntryEncryptedAndAnswerItsLocation_when_creating() throws Exception {
    // Given
    UUID id = UuidV7.generate();

    // When
    String location =
        mvc.perform(
                post(ENTRIES)
                    .with(as(userA))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(body(id, "ache on the stairs", null)))
            .andExpect(status().isCreated())
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.id").value(id.toString()))
            .andExpect(jsonPath("$.description").value("ache on the stairs"))
            .andExpect(jsonPath("$.version").exists())
            .andReturn()
            .getResponse()
            .getHeader("Location");

    // Then: the Location is a real route, and the column holds ciphertext, not the text
    assertThat(location).isEqualTo("/api/v1/symptoms/" + id);
    mvc.perform(get(location).with(as(userA))).andExpect(status().isOk());
    byte[] stored =
        jdbc.queryForObject(
            "SELECT description_encrypted FROM symptom_entries WHERE id = ?", byte[].class, id);
    assertThat(new String(stored, StandardCharsets.UTF_8)).doesNotContain("ache on the stairs");
    assertThat(
            jdbc.queryForObject(
                "SELECT client_updated_at IS NOT NULL FROM symptom_entries WHERE id = ?",
                Boolean.class,
                id))
        .isTrue();
  }

  @Test
  void should_return409_when_theIdIsRepeated() throws Exception {
    // Given
    UUID id = UuidV7.generate();
    mvc.perform(
            post(ENTRIES)
                .with(as(userA))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(id, "first", null)))
        .andExpect(status().isCreated());

    // When/Then
    mvc.perform(
            post(ENTRIES)
                .with(as(userA))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(id, "second", null)))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("DUPLICATE_RESOURCE"));
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM symptom_entries WHERE id = ?", Integer.class, id))
        .isOne();
  }

  @Test
  void should_return422WithoutWriting_when_theIssueIsAnotherUsers() throws Exception {
    // Given
    UUID theirIssue = issue(userB, "B knee", "2020-03-01", null);
    UUID id = UuidV7.generate();

    // When/Then
    mvc.perform(
            post(ENTRIES)
                .with(as(userA))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(id, "linked", theirIssue)))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.code").value("BUSINESS_RULE_VIOLATION"))
        .andExpect(
            jsonPath("$.detail")
                .value(
                    "A referenced session, exercise or issue does not exist or is not visible to"
                        + " this account"));
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM symptom_entries WHERE id = ?", Integer.class, id))
        .isZero();
  }

  @Test
  void should_forbidStorageOnRefusals_when_theHandlerNeverRuns() throws Exception {
    // Given/When/Then: a bad severity is refused by SymptomValidation inside the handler
    mvc.perform(
            post(ENTRIES)
                .with(as(userA))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"id\":\"%s\",\"occurredOn\":\"2020-03-01\",\"bodyRegion\":\"KNEE_LEFT\",\"severity\":11}"
                        .formatted(UuidV7.generate())))
        .andExpect(status().isBadRequest())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.errors[0].field").value("severity"));
    // And: unreadable JSON never reaches the handler, yet is still not storable
    mvc.perform(post(ENTRIES).with(as(userA)).contentType(MediaType.APPLICATION_JSON).content("{"))
        .andExpect(status().isBadRequest())
        .andExpect(header().string("Cache-Control", containsString("no-store")));
    mvc.perform(get(ENTRIES + "/not-a-uuid").with(as(userA)))
        .andExpect(status().isBadRequest())
        .andExpect(header().string("Cache-Control", containsString("no-store")));
  }

  @Test
  void should_createThroughASymptomsWriteToken_when_theSwitchIsOn() throws Exception {
    // Given
    String token = createToken(userA, "symptoms:write");
    UUID id = UuidV7.generate();

    // When/Then
    mvc.perform(
            post(ENTRIES)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(id, "via token", null)))
        .andExpect(status().isCreated());
    assertThat(
            jdbc.queryForObject("SELECT user_id FROM symptom_entries WHERE id = ?", UUID.class, id))
        .isEqualTo(userA);
  }

  @Test
  void should_mergeAPartialPatchAndKeepBothTextColumnsEncrypted_when_theOwnerEdits()
      throws Exception {
    // Given
    UUID id = entry(userA, "2020-03-01", "old note", null);
    int version = version(id);

    // When/Then: only the named fields change.
    mvc.perform(
            patch(ENTRIES + "/{id}", id)
                .with(as(userA))
                .header("If-Match", version)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"description\":\"ache on stairs\",\"customExerciseName\":\"step-down\"}"))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.occurredOn").value("2020-03-01"))
        .andExpect(jsonPath("$.bodyRegion").value("KNEE_LEFT"))
        .andExpect(jsonPath("$.severity").value(4))
        .andExpect(jsonPath("$.description").value("ache on stairs"))
        .andExpect(jsonPath("$.customExerciseName").value("step-down"))
        .andExpect(jsonPath("$.version").value(version + 1));
    var stored =
        jdbc.queryForMap(
            "SELECT description_encrypted, custom_exercise_name_encrypted FROM symptom_entries WHERE id = ?",
            id);
    assertThat(converter.convertToEntityAttribute((byte[]) stored.get("description_encrypted")))
        .isEqualTo("ache on stairs");
    assertThat(
            converter.convertToEntityAttribute(
                (byte[]) stored.get("custom_exercise_name_encrypted")))
        .isEqualTo("step-down");
  }

  @Test
  void should_return404WithoutChangingTheRow_when_anotherUserPatchesIt() throws Exception {
    // Given: B has A's id and even its current version.
    UUID id = entry(userA, "2020-03-01", "private", null);
    String before = storedEntry(id);

    // When/Then
    mvc.perform(entryPatch(id, "{\"severity\":1}").with(as(userB)).header("If-Match", version(id)))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.serverVersion").doesNotExist())
        .andExpect(content().string(not(containsString("private"))));
    assertThat(storedEntry(id)).isEqualTo(before);
  }

  @Test
  void should_validateTheMergedState_when_thePatchAddsAnExerciseToACustomName() throws Exception {
    // Given
    UUID id = entry(userA, "2020-03-01", "old note", null);
    mvc.perform(
            entryPatch(id, "{\"customExerciseName\":\"step-down\"}")
                .with(as(userA))
                .header("If-Match", version(id)))
        .andExpect(status().isOk());

    // When/Then: the conflict is with a field that was omitted from the patch.
    mvc.perform(
            entryPatch(id, "{\"relatedExerciseId\":\"%s\"}".formatted(UuidV7.generate()))
                .with(as(userA))
                .header("If-Match", version(id)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("customExerciseName"));
  }

  @Test
  void should_rejectAFieldNamedTwice_when_aPatchSetsItAndClearsIt() throws Exception {
    // Given
    UUID id = entry(userA, "2020-03-01", "old note", null);

    // When/Then
    mvc.perform(
            entryPatch(id, "{\"description\":\"new note\",\"clearFields\":[\"description\"]}")
                .with(as(userA))
                .header("If-Match", version(id)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("description"));
  }

  @Test
  void should_return422WithoutChangingEntry_when_thePatchLinksAnotherUsersIssue() throws Exception {
    // Given
    UUID id = entry(userA, "2020-03-01", "old note", null);
    UUID theirIssue = issue(userB, "B private issue", "2020-03-01", null);
    String before = storedEntry(id);

    // When/Then
    mvc.perform(
            entryPatch(id, "{\"issueId\":\"%s\"}".formatted(theirIssue))
                .with(as(userA))
                .header("If-Match", version(id)))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.code").value("BUSINESS_RULE_VIOLATION"))
        .andExpect(content().string(not(containsString("B private issue"))));
    assertThat(storedEntry(id)).isEqualTo(before);
  }

  @Test
  void should_clearAnOptionalField_when_namedInClearFields() throws Exception {
    // Given
    UUID id = entry(userA, "2020-03-01", "old note", null);

    // When/Then
    mvc.perform(
            entryPatch(id, "{\"clearFields\":[\"description\"]}")
                .with(as(userA))
                .header("If-Match", version(id)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.description").doesNotExist());
    assertThat(
            jdbc.queryForObject(
                "SELECT description_encrypted FROM symptom_entries WHERE id = ?", byte[].class, id))
        .isNull();
  }

  @Test
  void should_publishATombstoneInTheChangeFeed_when_theOwnerDeletes() throws Exception {
    // Given: the entry is already in a client's mirror.
    UUID id = entry(userA, "2020-03-01", "old note", null);
    var feed = get("/api/v1/sync/pull").param("types", "SYMPTOM_ENTRY").with(as(userA));
    String initial =
        mvc.perform(feed)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.changes[0].id").value(id.toString()))
            .andReturn()
            .getResponse()
            .getContentAsString();
    String cursor = json.readTree(initial).get("nextCursor").asText();

    // When
    mvc.perform(delete(ENTRIES + "/{id}", id).with(as(userA)).header("If-Match", version(id)))
        .andExpect(status().isNoContent());

    // Then: the next incremental pull gets a tombstone, not the old private fields.
    mvc.perform(feed.param("cursor", cursor))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.changes").isEmpty())
        .andExpect(jsonPath("$.deletions[0].entityType").value("SYMPTOM_ENTRY"))
        .andExpect(jsonPath("$.deletions[0].entityId").value(id.toString()))
        .andExpect(jsonPath("$.deletions[0].deletedAt").exists())
        .andExpect(content().string(not(containsString("old note"))));
    mvc.perform(get(ENTRIES + "/{id}", id).with(as(userA))).andExpect(status().isNotFound());
  }

  @Test
  void should_return404WithoutChangingTheRow_when_anotherUserDeletesIt() throws Exception {
    // Given
    UUID id = entry(userA, "2020-03-01", "private", null);
    String before = storedEntry(id);

    // When/Then
    mvc.perform(delete(ENTRIES + "/{id}", id).with(as(userB)).header("If-Match", version(id)))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.serverVersion").doesNotExist());
    assertThat(storedEntry(id)).isEqualTo(before);
  }

  @Test
  void should_returnTheCurrentVersionWithoutWriting_when_aSymptomWriteIsStale() throws Exception {
    // Given
    UUID id = entry(userA, "2020-03-01", "old note", null);
    int previous = version(id);
    mvc.perform(entryPatch(id, "{\"severity\":2}").with(as(userA)).header("If-Match", previous))
        .andExpect(status().isOk());
    String before = storedEntry(id);

    // When/Then: neither a stale edit nor a stale delete can overwrite the newer row.
    for (var request : List.of(entryPatch(id, "{\"severity\":3}"), delete(ENTRIES + "/{id}", id))) {
      mvc.perform(request.with(as(userA)).header("If-Match", previous))
          .andExpect(status().isConflict())
          .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"))
          .andExpect(jsonPath("$.serverVersion").value(previous + 1))
          .andExpect(jsonPath("$.description").doesNotExist());
    }
    assertThat(storedEntry(id)).isEqualTo(before);
  }

  @Test
  void should_return400WithoutWriting_when_thePatchNamesNoField() throws Exception {
    // Given
    UUID id = entry(userA, "2020-03-01", "unchanged", null);
    String before = storedEntry(id);

    // When/Then: an empty patch would bump the version and re-sync every device for nothing.
    for (String body : List.of("{}", "{\"clearFields\":[]}")) {
      mvc.perform(entryPatch(id, body).with(as(userA)).header("If-Match", version(id)))
          .andExpect(status().isBadRequest());
    }
    assertThat(storedEntry(id)).isEqualTo(before);
  }

  @Test
  void should_return404WithoutChangingTheRow_when_theEntryIsAlreadyDeleted() throws Exception {
    // Given
    UUID id = entry(userA, "2020-03-01", "gone", null);
    mvc.perform(delete(ENTRIES + "/{id}", id).with(as(userA)).header("If-Match", version(id)))
        .andExpect(status().isNoContent());
    String before = storedEntry(id);

    // When/Then
    mvc.perform(entryPatch(id, "{\"severity\":2}").with(as(userA)).header("If-Match", version(id)))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.serverVersion").doesNotExist());
    mvc.perform(delete(ENTRIES + "/{id}", id).with(as(userA)).header("If-Match", version(id)))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.serverVersion").doesNotExist());
    assertThat(storedEntry(id)).isEqualTo(before);
  }

  @Test
  void should_clearADevicesMutationId_when_theOwnerPatchesOrDeletesOverRest() throws Exception {
    // Given: two entries a device last wrote with an id whose answer it never received.
    UUID patched = entry(userA, "2020-03-01", "patched", null);
    UUID deleted = entry(userA, "2020-03-02", "deleted", null);
    jdbc.update(
        "UPDATE symptom_entries SET client_mutation_id = ? WHERE id IN (?, ?)",
        UuidV7.generate(),
        patched,
        deleted);

    // When: an MCP or REST client edits one and deletes the other.
    mvc.perform(
            entryPatch(patched, "{\"severity\":2}")
                .with(as(userA))
                .header("If-Match", version(patched)))
        .andExpect(status().isOk());
    mvc.perform(
            delete(ENTRIES + "/{id}", deleted).with(as(userA)).header("If-Match", version(deleted)))
        .andExpect(status().isNoContent());

    // Then: each stamp names the REST write and carries no id, so the device cannot take that
    // write for its own lost push and drop it.
    for (UUID id : List.of(patched, deleted)) {
      assertThat(
              jdbc.queryForMap(
                  "SELECT version, client_stamp_version, client_mutation_id"
                      + " FROM symptom_entries WHERE id = ?",
                  id))
          .containsEntry("client_stamp_version", version(id))
          .containsEntry("client_mutation_id", null);
    }
  }

  private String storedEntry(UUID id) {
    return jdbc.queryForObject(
        "SELECT to_jsonb(symptom_entries)::text FROM symptom_entries WHERE id = ?",
        String.class,
        id);
  }

  private int version(UUID id) {
    return jdbc.queryForObject(
        "SELECT version FROM symptom_entries WHERE id = ?", Integer.class, id);
  }

  private static MockHttpServletRequestBuilder entryPatch(UUID id, String body) {
    return patch(ENTRIES + "/{id}", id).contentType(MediaType.APPLICATION_JSON).content(body);
  }

  private static String body(UUID id, String description, UUID issueId) {
    return ("{\"id\":\"%s\",\"occurredOn\":\"2020-03-01\",\"bodyRegion\":\"KNEE_LEFT\","
            + "\"severity\":4,\"description\":\"%s\"%s}")
        .formatted(id, description, issueId == null ? "" : ",\"issueId\":\"" + issueId + "\"");
  }

  private UUID entry(UUID user, String day, String description, UUID issueId) {
    UUID id = UuidV7.generate();
    service.createEntry(
        user,
        new SymptomEntryPayload(
            id,
            LocalDate.parse(day),
            "KNEE_LEFT",
            (short) 4,
            description,
            null,
            null,
            null,
            issueId,
            null,
            null,
            null,
            null),
        CLIENT_AT,
        null);
    return id;
  }

  private UUID issue(UUID user, String title, String openedOn, String resolvedOn) {
    UUID id = UuidV7.generate();
    service.createIssue(
        user,
        new SymptomIssuePayload(
            id,
            title,
            "KNEE_LEFT",
            LocalDate.parse(openedOn),
            resolvedOn == null ? null : LocalDate.parse(resolvedOn),
            null,
            null,
            null,
            null),
        CLIENT_AT,
        null);
    return id;
  }

  private static RequestPostProcessor as(UUID userId) {
    CurrentUser principal = new CurrentUser(userId, userId + "@example.com", Role.USER);
    return authentication(new UsernamePasswordAuthenticationToken(principal, null, List.of()));
  }
}
