package com.reprise.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.reprise.AbstractIntegrationTest;
import com.reprise.auth.dto.request.RegisterRequest;
import com.reprise.notification.EmailSender;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The journey the testing strategy names as covered flow 1, walked end to end over HTTP against a
 * real PostgreSQL: register → authenticated request → rotate → log out → refused, plus the three
 * boundaries the same journey depends on — a replayed generation ending its family, an invitation
 * admitting exactly one guest, and the bootstrap closing behind the first account.
 *
 * <p>Every other test in this package proves one endpoint or one race. This one proves they
 * compose: that the token pair registration hands back is the pair {@code /users/me} accepts, that
 * the successor rotation issues is usable in its predecessor's place, and that logging out really
 * ends the chain rather than one link of it. Nothing here is stubbed except the mail port, and only
 * because a recovery link cannot be read out of a socket nobody is listening on.
 *
 * <p>Deliberately not {@code @Transactional}: each request commits its own work, and a test-managed
 * transaction would hide from the JDBC assertions exactly the rows the flow was performed to
 * create. The system is emptied around every test instead — the bootstrap gate is "no account
 * exists", so a leftover row from a neighbour would silently turn scenario 1 into scenario 4.
 *
 * <p>Every request carries an address of this class's own, and a different one per test method:
 * {@code /auth/login}, {@code /auth/register} and {@code /auth/password/*} admit five requests per
 * address per fifteen minutes, the window outlives the whole suite and nothing resets it between
 * classes. See {@link AbstractIntegrationTest#asClient(int)}. The unlimited endpoints are stamped
 * too, so the rule here is "always stamp" rather than a per-endpoint judgement that rots the day
 * another endpoint is limited — which is exactly what happened to {@code /auth/register}. The
 * recovery journey takes a second slot for its logins rather than spending all five of one: no
 * method should sit on the limit, because the next endpoint to be counted would tip it over.
 */
@AutoConfigureMockMvc
@TestPropertySource(properties = "app.auth.bootstrap-invite-code=flow-bootstrap")
class AuthFlowIT extends AbstractIntegrationTest {

  private static final String BOOTSTRAP = "flow-bootstrap";
  private static final String OWNER = "flow-owner@example.com";
  private static final String GUEST = "flow-guest@example.com";
  private static final String THIRD = "flow-third@example.com";
  private static final String PASSWORD = "the first password";
  private static final String NEW_PASSWORD = "a replacement password";
  private static final String LINK = "?token=";
  private static final String AUTHORIZATION = "Authorization";

  /** The two statuses a token pair arrives with: registration creates, rotation does not. */
  private static final int CREATED = 201;

  private static final int OK = 200;

  /** Message bodies the application handed to the mail port, in order. */
  private static final List<String> SENT = new CopyOnWriteArrayList<>();

  /** Declares the override; the bean itself comes from {@link #emailSender()} below. */
  @TestBean private EmailSender emailSender;

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private ObjectMapper objectMapper;

  static EmailSender emailSender() {
    return (to, subject, body) -> SENT.add(body);
  }

  @BeforeEach
  @AfterEach
  void emptyTheSystem() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    SENT.clear();
  }

  @Test
  void should_carryOneAccountFromRegistrationToLogout_when_theJourneyIsWalked() throws Exception {
    // given: an empty system, so the bootstrap code creates the first administrator
    JsonNode first =
        bodyOf(
            mockMvc
                .perform(register(BOOTSTRAP, OWNER, 0))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.user.role").value("ADMIN"))
                .andExpect(jsonPath("$.expiresIn").value(900)));
    assertThat(first.toString()).doesNotContain(PASSWORD).doesNotContain("$2a$");

    // when: the pair it was handed is used to read the profile it belongs to
    mockMvc
        .perform(me(first.path("accessToken").asText(), 0))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(userId(first)))
        .andExpect(jsonPath("$.email").value(OWNER))
        .andExpect(jsonPath("$.role").value("ADMIN"));

    // and: rotating it yields a pair that identifies the same account
    JsonNode second = pairFrom(refresh(refreshToken(first), 0), OK);
    assertThat(refreshToken(second)).isNotBlank().isNotEqualTo(refreshToken(first));
    mockMvc
        .perform(me(second.path("accessToken").asText(), 0))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(userId(first)));

    // then: logging out ends the session, and the refresh token cannot rotate back into life
    mockMvc
        .perform(logout(second.path("accessToken").asText(), refreshToken(second), 0))
        .andExpect(status().isNoContent());
    mockMvc
        .perform(refresh(refreshToken(second), 0))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
  }

  @Test
  void should_endTheWholeFamily_when_aSpentRefreshTokenIsPresentedAgain() throws Exception {
    // given: one rotation has happened, so the first generation is spent and the client holds
    // its successor — the ordinary state in which a copied token gets replayed
    JsonNode first = pairFrom(register(BOOTSTRAP, OWNER, 1), CREATED);
    JsonNode second = pairFrom(refresh(refreshToken(first), 1), OK);

    // when: the spent generation comes back. Whoever sent it, one of the two parties holding
    // this chain is not its owner, and the server cannot tell which.
    mockMvc
        .perform(refresh(refreshToken(first), 1))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

    // then: the successor the legitimate client is holding is refused too — containment, not a
    // log line — and no generation of the chain is left live
    mockMvc.perform(refresh(refreshToken(second), 1)).andExpect(status().isUnauthorized());
    assertThat(count("SELECT count(*) FROM refresh_tokens WHERE revoked_at IS NULL")).isZero();
  }

  @Test
  void should_admitExactlyOneGuest_when_anInvitationIsIssuedAndRedeemed() throws Exception {
    // given: the administrator the bootstrap created
    String adminToken =
        pairFrom(register(BOOTSTRAP, OWNER, 2), CREATED).path("accessToken").asText();

    // when: they issue an invitation and its holder registers
    JsonNode invite =
        bodyOf(
            mockMvc
                .perform(
                    post("/api/v1/invites")
                        .header(AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expiresInDays\":14}")
                        .with(asClient(2)))
                .andExpect(status().isCreated()));
    String code = invite.path("code").asText();
    assertThat(code).startsWith("rpi_");
    mockMvc
        .perform(register(code, GUEST, 2))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.user.role").value("USER"))
        .andExpect(jsonPath("$.user.email").value(GUEST));

    // then: an invitation is one seat, and it has been taken
    mockMvc.perform(register(code, THIRD, 2)).andExpect(status().isUnauthorized());
    assertThat(count("SELECT count(*) FROM users")).isEqualTo(2);
    // and: the administrator's listing shows the state and never the credential again
    assertThat(inviteListing(adminToken, 2)).doesNotContain(code).doesNotContain("rpi_");
    // and: the guest can come back tomorrow with the password they chose. Nothing above would
    // notice a registration that stored an unusable hash — every assertion so far is satisfied
    // by a 201 and a token pair, and the account only has to work on the second visit.
    mockMvc
        .perform(login(GUEST, PASSWORD, 2))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.user.email").value(GUEST))
        .andExpect(jsonPath("$.user.role").value("USER"));
  }

  @Test
  void should_refuseTheBootstrapCode_when_anAccountAlreadyExists() throws Exception {
    // given: the escape hatch has been used once
    mockMvc.perform(register(BOOTSTRAP, OWNER, 3)).andExpect(status().isCreated());

    // when / then: it exists for an empty system and closes behind the first account, so a
    // deployment that leaves the property set is not holding an open door
    mockMvc
        .perform(register(BOOTSTRAP, GUEST, 3))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    assertThat(count("SELECT count(*) FROM users")).isOne();
  }

  @Test
  void should_leaveTheOldCredentialsDead_when_thePasswordIsRecovered() throws Exception {
    // given: an account with a session open on some device
    JsonNode pair = pairFrom(register(BOOTSTRAP, OWNER, 4), CREATED);

    // when: its owner follows the link that arrives by mail
    mockMvc.perform(forgot(OWNER, 4)).andExpect(status().isNoContent());
    mockMvc.perform(reset(tokenFromTheLastEmail(), 4)).andExpect(status().isNoContent());

    // then: the password that registered the account no longer opens it, and the new one does
    mockMvc.perform(login(OWNER, PASSWORD, 5)).andExpect(status().isUnauthorized());
    mockMvc
        .perform(login(OWNER, NEW_PASSWORD, 5))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.user.email").value(OWNER));
    // and: so is the session that existed before it — recovery is what somebody does when they
    // believe their account is taken, and leaving the thief signed in would defeat it
    mockMvc.perform(refresh(refreshToken(pair), 4)).andExpect(status().isUnauthorized());
  }

  private MockHttpServletRequestBuilder register(String code, String email, int caller)
      throws Exception {
    return post("/api/v1/auth/register")
        .contentType(MediaType.APPLICATION_JSON)
        .content(
            objectMapper.writeValueAsString(new RegisterRequest(code, email, PASSWORD, "Walker")))
        .with(asClient(caller));
  }

  private MockHttpServletRequestBuilder login(String email, String password, int caller) {
    return post("/api/v1/auth/login")
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}")
        .with(asClient(caller));
  }

  private MockHttpServletRequestBuilder refresh(String refreshToken, int caller) {
    return post("/api/v1/auth/refresh")
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"refreshToken\":\"" + refreshToken + "\"}")
        .with(asClient(caller));
  }

  private MockHttpServletRequestBuilder logout(
      String accessToken, String refreshToken, int caller) {
    return post("/api/v1/auth/logout")
        .header(AUTHORIZATION, "Bearer " + accessToken)
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"refreshToken\":\"" + refreshToken + "\"}")
        .with(asClient(caller));
  }

  private MockHttpServletRequestBuilder me(String accessToken, int caller) {
    return get("/api/v1/users/me")
        .header(AUTHORIZATION, "Bearer " + accessToken)
        .with(asClient(caller));
  }

  private MockHttpServletRequestBuilder forgot(String email, int caller) {
    return post("/api/v1/auth/password/forgot")
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"email\":\"" + email + "\"}")
        .with(asClient(caller));
  }

  private MockHttpServletRequestBuilder reset(String token, int caller) {
    return post("/api/v1/auth/password/reset")
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"token\":\"" + token + "\",\"newPassword\":\"" + NEW_PASSWORD + "\"}")
        .with(asClient(caller));
  }

  /**
   * The token pair a successful call carries, parsed. The expected status is a parameter rather
   * than {@code is2xxSuccessful}: registration answers 201 and rotation 200, and a helper that
   * accepted either would let one of them silently become the other.
   */
  private JsonNode pairFrom(MockHttpServletRequestBuilder request, int expectedStatus)
      throws Exception {
    JsonNode pair = bodyOf(mockMvc.perform(request).andExpect(status().is(expectedStatus)));
    assertThat(pair.path("accessToken").asText()).isNotBlank();
    return pair;
  }

  private JsonNode bodyOf(ResultActions result) throws Exception {
    return objectMapper.readTree(result.andReturn().getResponse().getContentAsString());
  }

  private String inviteListing(String adminToken, int caller) throws Exception {
    return mockMvc
        .perform(
            get("/api/v1/invites")
                .header(AUTHORIZATION, "Bearer " + adminToken)
                .with(asClient(caller)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].acceptedAt").isNotEmpty())
        .andReturn()
        .getResponse()
        .getContentAsString();
  }

  /**
   * The raw reset token, taken from the message body because that is the only place it exists — the
   * row holds a digest, so there is nothing to read out of the database.
   */
  private String tokenFromTheLastEmail() {
    assertThat(SENT).hasSize(1);
    String body = SENT.get(SENT.size() - 1);
    assertThat(body).contains(LINK);
    return body.substring(body.lastIndexOf(LINK) + LINK.length());
  }

  private static String refreshToken(JsonNode pair) {
    return pair.path("refreshToken").asText();
  }

  private static String userId(JsonNode pair) {
    return pair.path("user").path("id").asText();
  }

  private long count(String sql) {
    Long count = jdbc.queryForObject(sql, Long.class);
    return count == null ? 0 : count;
  }
}
