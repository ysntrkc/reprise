package com.reprise.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.fixture.AccessTokens;
import com.reprise.security.JwtService;
import com.reprise.user.Role;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The invite endpoints through the real filter chain, because the rule under test is an
 * authorisation rule: {@code SecurityConfig} restricts {@code /api/v1/invites/**} to {@code ADMIN},
 * and a {@code @WebMvcTest} slice would carry Boot's default chain instead of that one. Nothing
 * here is stubbed — the rows really land in PostgreSQL, which is also what makes the "the raw code
 * is never stored" claim evidence rather than assertion.
 *
 * <p>Deliberately not {@code @Transactional}: each request commits its own work, and a rolled-back
 * test transaction would leave the JDBC assertions reading rows Hibernate had not flushed yet. The
 * probe account and its invitations are deleted around every test instead.
 *
 * <p>No {@code asClient} stamps here: none of these three endpoints is rate limited.
 */
@AutoConfigureMockMvc
class InviteControllerIT extends AbstractIntegrationTest {

  /** This class's own address, so its cleanup cannot reach another class's probe account. */
  private static final String ADMIN_EMAIL = "invite-endpoints@example.com";

  /** An ordinary account of this class's own, for the half of the boundary that is refused. */
  private static final String MEMBER_EMAIL = "invite-member@example.com";

  /**
   * Stands in for whatever the rest of the suite leaves behind: created and removed here, never
   * counted. {@link #invitesBoundTo} exists to not see it.
   */
  private static final String OUTSIDER_EMAIL = "invite-outsider@example.com";

  /** A well-formed {@code char(64)} digest of nothing; no request here ever presents it. */
  private static final String SOME_DIGEST = "0".repeat(64);

  private static final String INVITED_EMAIL = "friend@example.com";
  private static final String CREATE_BODY =
      "{\"email\":\"" + INVITED_EMAIL + "\",\"expiresInDays\":14}";

  @Autowired private MockMvc mockMvc;
  @Autowired private JwtService jwtService;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private ObjectMapper objectMapper;

  private UUID adminId;
  private String adminToken;

  @BeforeEach
  void anAdministratorExists() {
    removeTheProbeRows();
    adminId = insertAdministrator();
    adminToken = AccessTokens.forStoredUser(jdbc, jwtService, adminId, ADMIN_EMAIL, Role.ADMIN);
  }

  @AfterEach
  void removeTheProbeRows() {
    // Invitations first: invites.created_by is a plain foreign key with no ON DELETE CASCADE, so
    // a row left behind by any of the three accounts would make the users delete below fail.
    jdbc.update(
        "DELETE FROM invites WHERE created_by IN"
            + " (SELECT id FROM users WHERE email IN"
            + " (CAST(? AS citext), CAST(? AS citext), CAST(? AS citext)))",
        ADMIN_EMAIL,
        MEMBER_EMAIL,
        OUTSIDER_EMAIL);
    jdbc.update(
        "DELETE FROM users WHERE email IN (CAST(? AS citext), CAST(? AS citext), CAST(? AS citext))",
        ADMIN_EMAIL,
        MEMBER_EMAIL,
        OUTSIDER_EMAIL);
  }

  @Test
  void should_return201WithTheRawCodeOnce_when_administratorCreatesAnInvite() throws Exception {
    // given: a token whose role is ADMIN

    // when
    JsonNode created = issue();

    // then: the code came back in this one response, and the row holds only its digest — the
    // seat is attributed to the administrator who issued it, not to whoever redeems it
    UUID id = UUID.fromString(created.path("id").asText());
    assertThat(created.path("code").asText()).startsWith("rpi_");
    assertThat(created.path("email").asText()).isEqualTo(INVITED_EMAIL);
    assertThat(createdBy(id)).isEqualTo(adminId);
    assertThat(codeHash(id)).isEqualTo(TokenHasher.sha256Hex(created.path("code").asText()));
  }

  @Test
  void should_return403Problem_when_anOrdinaryUserTriesToInvite() throws Exception {
    // given: a real account, because an access token now carries its row's credential stamp and
    // one minted for an invented id is refused at the filter — a 401, which is not the refusal
    // this test is about
    UUID memberId = insertMember();
    String token = AccessTokens.forStoredUser(jdbc, jwtService, memberId, MEMBER_EMAIL, Role.USER);

    // when / then: the invite-only boundary is not a chain letter. Authenticated but not
    // entitled, so a scope problem rather than a login prompt.
    mockMvc
        .perform(create(token))
        .andExpect(status().isForbidden())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("INSUFFICIENT_SCOPE"));

    // and: the refusal happened before any seat was handed out
    assertThat(invitesBoundTo(INVITED_EMAIL)).isZero();
  }

  @Test
  void should_return403AndIssueNothing_when_theAdminPrincipalIsOfAnotherType() throws Exception {
    // given: a caller the chain admits as ADMIN whose principal is not a CurrentUser. There is
    // one principal type today and the next one is planned — the API token an MCP client
    // presents — so a handler will meet this. @AuthenticationPrincipal resolves a principal it
    // cannot assign to null rather than failing, so the dereference in the handler was an NPE
    // and the caller got a 500 for a request the endpoint has no answer for.

    // when / then
    mockMvc
        .perform(
            post("/api/v1/invites")
                .with(user("not-a-current-user").roles("ADMIN"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(CREATE_BODY))
        .andExpect(status().isForbidden())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("INSUFFICIENT_SCOPE"));

    // and: nothing was handed out on the way to the failure
    assertThat(invitesBoundTo(INVITED_EMAIL)).isZero();
  }

  @Test
  void should_return401Problem_when_nobodyIsAuthenticated() throws Exception {
    // given / when / then
    mockMvc
        .perform(
            post("/api/v1/invites").contentType(MediaType.APPLICATION_JSON).content(CREATE_BODY))
        .andExpect(status().isUnauthorized())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

    assertThat(invitesBoundTo(INVITED_EMAIL)).isZero();
  }

  @Test
  void should_neverReturnTheCodeAgain_when_invitesAreListed() throws Exception {
    // given: an invite exists and its code has already been shown once
    JsonNode created = issue();

    // when / then: the listing carries state, never the credential
    mockMvc
        .perform(get("/api/v1/invites").header("Authorization", "Bearer " + adminToken))
        .andExpect(status().isOk())
        .andExpect(content().string(containsString(created.path("id").asText())))
        .andExpect(content().string(containsString(INVITED_EMAIL)))
        .andExpect(content().string(not(containsString(created.path("code").asText()))))
        .andExpect(content().string(not(containsString("rpi_"))));
  }

  @Test
  void should_return204AndDropTheRow_when_anOpenInviteIsRevoked() throws Exception {
    // given
    UUID id = UUID.fromString(issue().path("id").asText());

    // when / then
    mockMvc
        .perform(delete("/api/v1/invites/{id}", id).header("Authorization", "Bearer " + adminToken))
        .andExpect(status().isNoContent())
        .andExpect(content().string(""));

    // and: the seat is really gone, so the code that was handed out no longer opens anything
    assertThat(invitesWithId(id)).isZero();
  }

  @Test
  void should_countOnlyTheInvitationsItIssued_when_theSuiteLeftOneBoundToTheSameAddress() {
    // given: a row indistinguishable from a leaked seat except that this class did not issue it.
    // Four tests in this class read "nothing was handed out" off invitesBoundTo, and its cleanup
    // removes only its own rows — so a helper that counted the whole table would let anything
    // else in the suite turn those four red, and would report a leak that belonged to somebody
    // else if one ever happened.
    insertOutsider();

    // when / then
    assertThat(invitesBoundTo(INVITED_EMAIL)).isZero();
  }

  @Test
  void should_return400Problem_when_theRequestedLifetimeIsOutOfRange() throws Exception {
    // given: nothing but @Valid stands between this request and an invitation open for a decade

    // when / then
    mockMvc
        .perform(
            post("/api/v1/invites")
                .header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + INVITED_EMAIL + "\",\"expiresInDays\":4000}"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("expiresInDays"));

    assertThat(invitesBoundTo(INVITED_EMAIL)).isZero();
  }

  private JsonNode issue() throws Exception {
    String body =
        mockMvc
            .perform(create(adminToken))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.code").value(startsWith("rpi_")))
            .andReturn()
            .getResponse()
            .getContentAsString();
    return objectMapper.readTree(body);
  }

  private MockHttpServletRequestBuilder create(String token) {
    return post("/api/v1/invites")
        .header("Authorization", "Bearer " + token)
        .contentType(MediaType.APPLICATION_JSON)
        .content(CREATE_BODY);
  }

  private UUID insertMember() {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        MEMBER_EMAIL,
        "$2a$12$notarealhash",
        "Invite Member");
    return id;
  }

  /** An account and an invitation of its own, bound to the address this class watches. */
  private void insertOutsider() {
    UUID outsider = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        outsider,
        OUTSIDER_EMAIL,
        "$2a$12$notarealhash",
        "Invite Outsider");
    jdbc.update(
        "INSERT INTO invites (id, code_hash, created_by, email) VALUES (?, ?, ?, ?::citext)",
        UuidV7.generate(),
        SOME_DIGEST,
        outsider,
        INVITED_EMAIL);
  }

  private UUID insertAdministrator() {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name, role)"
            + " VALUES (?, ?::citext, ?, ?, ?)",
        id,
        ADMIN_EMAIL,
        "$2a$12$notarealhash",
        "Invite Admin",
        Role.ADMIN.name());
    return id;
  }

  private UUID createdBy(UUID id) {
    return jdbc.queryForObject("SELECT created_by FROM invites WHERE id = ?", UUID.class, id);
  }

  private String codeHash(UUID id) {
    return jdbc.queryForObject("SELECT code_hash FROM invites WHERE id = ?", String.class, id);
  }

  /**
   * Invitations bound to this address that <em>this class</em> could have issued — the two accounts
   * it creates and deletes around every test. Scoped rather than counted table-wide because the
   * cleanup is scoped: the two must agree, or the helper answers for a table this class does not
   * own and every {@code isZero()} below becomes a claim about the whole suite.
   *
   * <p>Both issuers, not only the administrator. The 403 above is the ordinary member being
   * refused, so the seat that must not exist afterwards is one that would have been attributed to
   * <em>them</em>, and a scope of the administrator alone would look past exactly the leak that
   * test is about.
   */
  private long invitesBoundTo(String email) {
    return count(
        "SELECT count(*) FROM invites WHERE email = CAST(? AS citext) AND created_by IN"
            + " (SELECT id FROM users WHERE email IN (CAST(? AS citext), CAST(? AS citext)))",
        email,
        ADMIN_EMAIL,
        MEMBER_EMAIL);
  }

  private long invitesWithId(UUID id) {
    return count("SELECT count(*) FROM invites WHERE id = ?", id);
  }

  private long count(String sql, Object... arguments) {
    Long count = jdbc.queryForObject(sql, Long.class, arguments);
    return count == null ? 0 : count;
  }
}
