package com.reprise.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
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
import com.reprise.user.CredentialsChangedAtReader;
import com.reprise.user.Role;

/** Drives the real filter chain: no mocks, no addFilters = false. */
@AutoConfigureMockMvc
class SecurityChainIT extends AbstractIntegrationTest {

  /**
   * The "Auth: None" half of {@code /api/v1/auth}, verbatim from the API-endpoints document. Every
   * one of them now has a controller, so an empty body reaches it and is rejected as invalid: 400
   * is the proof that the request got past the chain rather than being refused by it. What matters
   * is that none of these is 401 or 403.
   */
  private static final List<String> PUBLIC_AUTH_PATHS =
      List.of(
          "/api/v1/auth/register",
          "/api/v1/auth/login",
          "/api/v1/auth/refresh",
          "/api/v1/auth/password/forgot",
          "/api/v1/auth/password/reset");

  /**
   * This class's own accounts. They exist as rows because an access token carries its account's
   * credential stamp and the filter refuses a token whose subject has no row — so a token minted
   * for an invented id is a 401, and every test below that expects the chain to <em>admit</em> a
   * caller would be passing for the wrong reason.
   */
  private static final String MEMBER_EMAIL = "chain-member@example.com";

  private static final String ADMIN_EMAIL = "chain-admin@example.com";

  @Autowired private MockMvc mockMvc;
  @Autowired private JwtService jwtService;
  @Autowired private JwtProperties jwtProperties;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private CredentialsChangedAtReader credentials;

  /** Constraint 9: the suite never calls {@code Instant.now()}, tests included. */
  @Autowired private Clock clock;

  @BeforeEach
  @AfterEach
  void removeTheProbeAccounts() {
    jdbc.update(
        "DELETE FROM users WHERE email IN (CAST(? AS citext), CAST(? AS citext))",
        MEMBER_EMAIL,
        ADMIN_EMAIL);
  }

  @Test
  void should_identifyTheCaller_when_tokenIsValid() throws Exception {
    // given
    UUID userId = insertUser(MEMBER_EMAIL, Role.USER);
    String token = AccessTokens.forStoredUser(jdbc, jwtService, userId, MEMBER_EMAIL, Role.USER);

    // when / then
    mockMvc
        .perform(get("/api/v1/probe/whoami").header("Authorization", "Bearer " + token))
        .andExpect(status().isOk())
        .andExpect(content().string("\"" + userId + "\""));
  }

  @Test
  void should_identifyTheCaller_when_theSchemeIsWrittenInAnotherCase() throws Exception {
    // given: RFC 7235 §2.1 makes the auth-scheme case-insensitive, and RFC 9110 repeats it. A
    // client that sends "bearer" is not doing anything unusual — several HTTP libraries
    // normalise header values to lower case — and it met the same 401 as a forged token, with
    // nothing in the response or the log to say the credential was fine and the spelling was
    // not.
    UUID userId = insertUser(MEMBER_EMAIL, Role.USER);
    String token = AccessTokens.forStoredUser(jdbc, jwtService, userId, MEMBER_EMAIL, Role.USER);

    // when / then
    for (String scheme : List.of("bearer", "BEARER", "BeArEr")) {
      mockMvc
          .perform(get("/api/v1/probe/whoami").header("Authorization", scheme + " " + token))
          .andExpect(status().isOk())
          .andExpect(content().string("\"" + userId + "\""));
    }
  }

  @Test
  void should_refuseAnonymousAccess_when_aPublicAuthPathIsCalledWithAnotherMethod()
      throws Exception {
    // given / when / then: the five paths are public because the document marks them "Auth:
    // None", and that is a statement about POST — the only method any of them maps. Permitting
    // every method on them publishes whatever a later commit maps on the same path, without
    // anyone deciding to, and the actuator rules two lines above already pin GET for exactly
    // that reason. Deny by default means the method is part of the decision.
    for (String path : PUBLIC_AUTH_PATHS) {
      mockMvc
          .perform(get(path))
          .andExpect(status().isUnauthorized())
          .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }
  }

  @Test
  void should_return401Problem_when_tokenIsAbsent() throws Exception {
    // given / when / then
    mockMvc
        .perform(get("/api/v1/probe/whoami"))
        .andExpect(status().isUnauthorized())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
  }

  @Test
  void should_return401Problem_when_tokenIsMalformed() throws Exception {
    // given / when / then: a garbage header must never reach the catch-all as a 500
    mockMvc
        .perform(get("/api/v1/probe/whoami").header("Authorization", "Bearer not.a.jwt"))
        .andExpect(status().isUnauthorized())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
  }

  @Test
  void should_return401Problem_when_tokenHasExpired() throws Exception {
    // given: a token minted by a service whose clock sits an hour in the past
    JwtService expiredIssuer =
        new JwtService(
            jwtProperties,
            Clock.fixed(clock.instant().minus(Duration.ofHours(1)), ZoneOffset.UTC),
            credentials);
    // No account, and none needed: expiry is decided while the token is being parsed, long
    // before anything is looked up for its subject.
    String stale =
        expiredIssuer.issueAccessToken(
            UuidV7.generate(), "old@example.com", Role.USER, Instant.EPOCH);

    // when / then
    mockMvc
        .perform(get("/api/v1/probe/whoami").header("Authorization", "Bearer " + stale))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void should_admitAnAdministrator_when_theTokenCarriesTheAdminRole() throws Exception {
    // given: the role claim only means something if it becomes the authority the chain names.
    // Nothing else here would notice a missing ROLE_ prefix — every other endpoint is happy
    // with any authenticated caller — and the mistake locks every administrator out.
    UUID adminId = insertUser(ADMIN_EMAIL, Role.ADMIN);
    String token = AccessTokens.forStoredUser(jdbc, jwtService, adminId, ADMIN_EMAIL, Role.ADMIN);

    // when / then: the handler answered, which it only does for a request the chain admitted.
    // This asserted 404 while /api/v1/invites had no controller; InviteController now maps it,
    // so 200 is the whole proof — and the sibling test below shows the very same request refused
    // with 403 when the only difference is the role in the token.
    //
    // Deliberately nothing about the body. What the listing contains is InviteControllerIT's
    // question, and an assertion on its shape here would fail this security test the day the DTO
    // changes, for a reason that has nothing to do with the chain.
    mockMvc
        .perform(get("/api/v1/invites").header("Authorization", "Bearer " + token))
        .andExpect(status().isOk());
  }

  @Test
  void should_return403Problem_when_anAdminEndpointIsCalledWithAUserToken() throws Exception {
    // given
    UUID userId = insertUser(MEMBER_EMAIL, Role.USER);
    String token = AccessTokens.forStoredUser(jdbc, jwtService, userId, MEMBER_EMAIL, Role.USER);

    // when / then: authenticated but not entitled — a scope problem, not a login prompt
    mockMvc
        .perform(get("/api/v1/invites").header("Authorization", "Bearer " + token))
        .andExpect(status().isForbidden())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("INSUFFICIENT_SCOPE"));
  }

  @Test
  void should_allowUnauthenticatedAccess_when_pathIsAPublicAuthEndpoint() throws Exception {
    // given: the five endpoints the API contract marks "Auth: None" — nobody can hold a token
    // before any of them runs. Named one by one rather than matched by a wildcard, because
    // /api/v1/auth is not a uniformly public space: see the logout test below.
    for (String path : PUBLIC_AUTH_PATHS) {
      // when: three of these five are rate-limited, so they are called from an address of this
      // class's own — see AbstractIntegrationTest#asClient
      int status =
          mockMvc
              .perform(
                  post(path)
                      .contentType(MediaType.APPLICATION_JSON)
                      .content("{}")
                      .with(asClient(0)))
              .andReturn()
              .getResponse()
              .getStatus();

      // then: the request reached the dispatcher — the chain permitted it — rather than
      // being denied before a handler could be chosen
      assertThat(status).as(path).isEqualTo(400);
    }
  }

  @Test
  void should_return401Problem_when_logoutIsCalledAnonymously() throws Exception {
    // given / when / then: the sixth auth endpoint is documented "Auth: JWT" — a session can
    // only be ended by whoever holds it, and revocation is authenticated work. The handler now
    // exists and takes @AuthenticationPrincipal, so a wildcard permit over /api/v1/auth/**
    // would silently hand it a null principal: an anonymous caller would get a 500 from an
    // endpoint that is supposed to refuse them.
    mockMvc
        .perform(post("/api/v1/auth/logout").contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isUnauthorized())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
  }

  @Test
  void should_refuseTheUserSpaceBeforeAnyHandler_when_calledAnonymously() throws Exception {
    // given / when / then: /api/v1/users/** is not in the public list and the chain is what has
    // to say so. Asserting it on /users/me cannot: UserService answers the ordinary 401 for a
    // principal that does not resolve, so an explicit `permitAll` over this space would leave
    // that assertion green. A path under it with no handler separates the two — refused by the
    // chain it is 401, permitted by the chain it reaches the dispatcher and is a 404. Adding
    // that permitAll was caught only in UserProfileIT before this, and as a 403.
    mockMvc
        .perform(get("/api/v1/users/no-handler-maps-this"))
        .andExpect(status().isUnauthorized())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
  }

  @Test
  void should_leaveTheErrorEndpointToItsController_when_calledAnonymously() throws Exception {
    // given / when / then: the AuthorizationFilter runs on ERROR dispatches too, and the
    // context is not carried into one — so an /error behind authenticated() answers 401 in
    // place of whatever the original request was meant to say, to a caller who was
    // authenticated. MockMvc cannot stage a container error dispatch, so this asserts the rule
    // at the only point it is reachable: /error belongs to the error controller, not the chain.
    mockMvc.perform(get("/error")).andExpect(status().isInternalServerError());
  }

  private UUID insertUser(String email, Role role) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name, role)"
            + " VALUES (?, ?::citext, ?, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Chain Probe",
        role.name());
    return id;
  }
}
