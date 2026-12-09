package com.reprise.auth;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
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
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.fixture.AccessTokens;
import com.reprise.security.JwtService;
import com.reprise.user.Role;

/**
 * The limiter through the real chain, on each of the three things it counts: the client address on
 * login and registration, the submitted account beside it, and the authenticated caller on {@code
 * PUT /users/me/password}.
 *
 * <p>Every request here is stamped with an address belonging to this class alone — see {@link
 * AbstractIntegrationTest#asClient(int)} for why the shared default would couple this class to
 * whatever else logs in. The addresses in the bodies belong to this class alone for the same
 * reason, now that they are counted too.
 */
@AutoConfigureMockMvc
class RateLimitIT extends AbstractIntegrationTest {

  private static final String KNOWN_EMAIL = "rate-limit-probe@example.com";

  /** A second account, so "one caller's budget is not their neighbour's" can be asserted. */
  private static final String OTHER_EMAIL = "rate-limit-neighbour@example.com";

  /**
   * A third account, with a password somebody actually knows, for the alternating test below. The
   * two tests that log in successfully use one of these each rather than sharing: the account
   * counter is twenty per submitted address per fifteen minutes and is shared by every test in this
   * class, so keeping each test's six-or-fewer attempts on an address of its own leaves that window
   * nowhere near spent whatever order the methods run in.
   */
  private static final String LOGIN_EMAIL = "rate-limit-member@example.com";

  /** A well-formed bcrypt digest of something else entirely. */
  private static final String SOME_HASH =
      "$2a$12$C6UzMDM.H6dfI/f/IKcEe.Nx1Xo9dZ9J7uHhKPEHOoU0JZ2f5R0kK";

  private static final String PASSWORD = "the password I chose";
  private static final String WRONG = "wrong-password";

  /** The three accounts this class creates, as a sub-select the cleanup and nothing else uses. */
  private static final String PROBE_ACCOUNTS =
      "SELECT id FROM users WHERE email IN"
          + " (CAST(? AS citext), CAST(? AS citext), CAST(? AS citext))";

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtService jwtService;
  @Autowired private PasswordEncoder passwordEncoder;

  @BeforeEach
  @AfterEach
  void removeTheProbeAccounts() {
    // Sessions first: the tests below log in for real, and a successful login commits a
    // refresh_tokens row whose fk_refresh_tokens_user has no ON DELETE CASCADE — so deleting the
    // account without it fails on the constraint rather than cleaning up.
    jdbc.update(
        "DELETE FROM refresh_tokens WHERE user_id IN (" + PROBE_ACCOUNTS + ")",
        KNOWN_EMAIL,
        OTHER_EMAIL,
        LOGIN_EMAIL);
    jdbc.update(
        "DELETE FROM users WHERE id IN (" + PROBE_ACCOUNTS + ")",
        KNOWN_EMAIL,
        OTHER_EMAIL,
        LOGIN_EMAIL);
  }

  @Test
  void should_return429WithRetryAfter_when_loginIsAttemptedTooOften() throws Exception {
    // given: five failures are allowed
    for (int i = 0; i < 5; i++) {
      mockMvc.perform(login("nobody@example.com", 0)).andExpect(status().isUnauthorized());
    }

    // when / then: the sixth is refused before the password is even checked
    mockMvc
        .perform(login("nobody@example.com", 0))
        .andExpect(status().isTooManyRequests())
        .andExpect(header().exists("Retry-After"))
        .andExpect(jsonPath("$.code").value("RATE_LIMITED"))
        .andExpect(jsonPath("$.retryAfterSeconds").exists());

    // and: everyone else is still served. The window is per address for exactly this reason —
    // a limiter that counted every request into one bucket would let one attacker lock the
    // whole user base out of an application whose users are single digits.
    mockMvc.perform(login("nobody@example.com", 1)).andExpect(status().isUnauthorized());
  }

  @Test
  void should_countKnownAndUnknownAddressesAlike_when_attemptsAlternate() throws Exception {
    // given: one account that exists and one that does not, addressed alternately from a single
    // caller. A limiter that counted only attempts against *known* accounts would answer the
    // question the identical 401 refuses to: run out of budget and the address is real, keep
    // guessing for free and it is not. Constraint 16, at the one place a counter could leak it.
    //
    // The known account is given its real password, so its three attempts SUCCEED. That is the
    // second failure mode this test has to see and could not while all six attempts failed: a
    // limiter that counted only refusals would leave the same three uncounted, and running out
    // of budget would then mean "the address you have been typing is not one of ours".
    createProbeAccount(LOGIN_EMAIL, passwordEncoder.encode(PASSWORD));

    // when: five attempts, three of them accepted and two of them refused
    for (int i = 0; i < 5; i++) {
      if (i % 2 == 0) {
        mockMvc.perform(login(LOGIN_EMAIL, PASSWORD, 2)).andExpect(status().isOk());
      } else {
        mockMvc.perform(login("ghost@example.com", WRONG, 2)).andExpect(status().isUnauthorized());
      }
    }

    // then: five attempts is five attempts, whatever each of them was answered with. Were either
    // the successes or the known half left uncounted, at most three would have landed and this
    // would still be a 401.
    mockMvc.perform(login("ghost@example.com", WRONG, 2)).andExpect(status().isTooManyRequests());
  }

  @Test
  void should_spendTheSameBudget_when_everyAttemptIsAccepted() throws Exception {
    // given: an account and the password it really has. The documented limit is five requests per
    // address per fifteen minutes and not five failures — AuthController.login says so, and
    // AuthRateLimiter.checkClient repeats it — but nothing pinned it, and "successes are free" is
    // both the obvious optimisation and a way to make the counter branch on whether a credential
    // was good. A counter that branches on an outcome is one step from a counter that branches on
    // whether the account exists.
    createProbeAccount(KNOWN_EMAIL, passwordEncoder.encode(PASSWORD));

    // when: the whole window spent on requests that were all answered 200
    for (int attempt = 0; attempt < 5; attempt++) {
      mockMvc
          .perform(login(KNOWN_EMAIL, PASSWORD, 4))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.accessToken").exists());
    }

    // then: refused on the sixth, with nothing wrong with the credential
    mockMvc
        .perform(login(KNOWN_EMAIL, PASSWORD, 4))
        .andExpect(status().isTooManyRequests())
        .andExpect(jsonPath("$.code").value("RATE_LIMITED"));
  }

  @Test
  void should_return429_when_oneInviteHolderProbesAddressAfterAddress() throws Exception {
    // given: the shape of the enumeration registration used to allow for free. A caller holding
    // one open invitation presents it with a different candidate address each time; an address
    // that is taken is refused and leaves the seat unspent, so the probing costs nothing and can
    // run until it finds an address nobody has registered.
    //
    // Every probe here names an address of its own, so the per-account window is one deep and
    // cannot fire. Only the per-client window sees this attack at all.
    for (int i = 0; i < 5; i++) {
      mockMvc
          .perform(register("candidate-" + i + "@example.com", 3))
          .andExpect(status().isUnauthorized());
    }

    // when / then: the sixth probe is refused as a probe rather than as a bad invitation
    mockMvc
        .perform(register("candidate-5@example.com", 3))
        .andExpect(status().isTooManyRequests())
        .andExpect(jsonPath("$.code").value("RATE_LIMITED"));
  }

  @Test
  void should_return429ForThatCallerAlone_when_thePasswordChangeIsAttemptedTooOften()
      throws Exception {
    // given: one account, and five attempts each arriving from a client address of its own. The
    // per-address window is five deep and never sees more than one of these, so anything that
    // fires here is counting the caller rather than the connection.
    UUID owner = createProbeAccount(KNOWN_EMAIL);
    String ownerToken = AccessTokens.forStoredUser(jdbc, jwtService, owner, KNOWN_EMAIL, Role.USER);
    for (int caller = 0; caller < 5; caller++) {
      mockMvc.perform(changePassword(ownerToken, 30 + caller)).andExpect(status().isForbidden());
    }

    // when / then: the sixth is refused however it is routed — a caller rotating addresses does
    // not rotate away from their own budget
    mockMvc
        .perform(changePassword(ownerToken, 36))
        .andExpect(status().isTooManyRequests())
        .andExpect(jsonPath("$.code").value("RATE_LIMITED"));

    // and: their neighbour, sharing the very address the last attempt came from, is untouched.
    // This is the other half of "key on the user, not the connection": several people behind one
    // office NAT must not spend each other's budget.
    UUID neighbour = createProbeAccount(OTHER_EMAIL);
    String neighbourToken =
        AccessTokens.forStoredUser(jdbc, jwtService, neighbour, OTHER_EMAIL, Role.USER);
    mockMvc.perform(changePassword(neighbourToken, 36)).andExpect(status().isForbidden());
  }

  private MockHttpServletRequestBuilder register(String email, int caller) {
    return post("/api/v1/auth/register")
        .contentType(MediaType.APPLICATION_JSON)
        .content(
            "{\"inviteCode\":\"rpi_never-issued\",\"email\":\""
                + email
                + "\",\"password\":\"correct horse battery\",\"displayName\":\"Probe\"}")
        .with(asClient(caller));
  }

  /** An account whose password is nobody's: every credential sent to it is wrong. */
  private UUID createProbeAccount(String email) {
    return createProbeAccount(email, SOME_HASH);
  }

  private UUID createProbeAccount(String email, String passwordHash) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        passwordHash,
        "Probe");
    return id;
  }

  private MockHttpServletRequestBuilder changePassword(String accessToken, int caller) {
    return put("/api/v1/users/me/password")
        .header("Authorization", "Bearer " + accessToken)
        .contentType(MediaType.APPLICATION_JSON)
        .content(
            "{\"currentPassword\":\"not my password\",\"newPassword\":\"a whole new password\"}")
        .with(asClient(caller));
  }

  private MockHttpServletRequestBuilder login(String email, int caller) {
    return login(email, WRONG, caller);
  }

  private MockHttpServletRequestBuilder login(String email, String password, int caller) {
    return post("/api/v1/auth/login")
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}")
        .with(asClient(caller));
  }
}
