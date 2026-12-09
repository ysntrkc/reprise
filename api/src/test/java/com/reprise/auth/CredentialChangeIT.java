package com.reprise.auth;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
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
import org.springframework.transaction.support.TransactionTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;
import com.reprise.user.CredentialsChangeRecorder;

import tools.jackson.databind.ObjectMapper;

/**
 * "A password change ends every session" through the real filter chain, for the one session it
 * could not previously reach: the access token already in the caller's hands.
 *
 * <p>Sweeping the refresh tokens ends every session that can be <em>renewed</em>. It cannot touch
 * an access token, which is a signed bearer credential no table is consulted for — so one issued
 * minutes before a deliberate password change went on working for the rest of its fifteen minutes.
 * Every access token now carries {@code users.credentials_changed_at} as a claim and the filter
 * refuses one that does not match the row. Nothing short of driving both endpoints through the
 * chain proves it: the claim, the stamp, the cache and its eviction all have to line up, and a unit
 * test can pin at most one of them at a time.
 *
 * <p>Every test warms the cache with a request that succeeds before it changes anything. Without
 * that, a passing test would be indistinguishable from one where the entry was simply never there.
 *
 * <p>Deliberately not {@code @Transactional}: each request commits its own work and the assertions
 * come back through HTTP. The tables are truncated around each test instead.
 *
 * <p>Rate limits, both of them. Every counted request carries an address of this class's own and a
 * different one per test — see {@link AbstractIntegrationTest#asClient(int)}. The per-account
 * budget cannot be stamped away, so each test uses an address of its own instead and none spends
 * more than <strong>2 of the 20</strong> it has. {@code PUT /users/me/password} is counted per
 * authenticated user id, five per fifteen minutes, and every test inserts an account of its own.
 */
@AutoConfigureMockMvc
class CredentialChangeIT extends AbstractIntegrationTest {

  private static final String PASSWORD = "the password I had";
  private static final String NEW_PASSWORD = "a whole new password";

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private PasswordEncoder passwordEncoder;
  @Autowired private ObjectMapper objectMapper;

  /** Constraint 9: the suite never calls {@code Instant.now()}, tests included. */
  @Autowired private Clock clock;

  @Autowired private CredentialsChangeRecorder credentialsChangeRecorder;
  @Autowired private TransactionTemplate transactions;

  @BeforeEach
  @AfterEach
  void emptyTheSystem() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_refuseTheAccessTokenAlreadyInPlay_when_theOwnerChangesTheirPassword()
      throws Exception {
    // given: an account, a session, and a request that has already succeeded on it — so the
    // stamp is cached and the refusal below cannot be a cold cache in disguise
    String email = "change-holder@example.com";
    insertUser(email);
    String access = logIn(email, 0);
    mockMvc.perform(profile(access)).andExpect(status().isOk());

    // when
    mockMvc
        .perform(changePassword(access, PASSWORD, NEW_PASSWORD))
        .andExpect(status().isNoContent());

    // then: the token that made the change is over too. Fifteen minutes of retained access after
    // a deliberate password change is the whole of what this closes — and it is exactly the
    // window in which somebody who has just been locked out would use what they still hold.
    mockMvc.perform(profile(access)).andExpect(status().isUnauthorized());
  }

  @Test
  void should_refuseTheAccessTokenAlreadyInPlay_when_thePasswordIsRecovered() throws Exception {
    // given: recovery is what someone does when they believe the account is taken, so the
    // session the thief is holding is the one that matters most
    String email = "recovery-holder@example.com";
    UUID userId = insertUser(email);
    String access = logIn(email, 1);
    mockMvc.perform(profile(access)).andExpect(status().isOk());
    String link = seedResetToken(userId);

    // when
    mockMvc.perform(reset(link, 1)).andExpect(status().isNoContent());

    // then
    mockMvc.perform(profile(access)).andExpect(status().isUnauthorized());
  }

  @Test
  void should_admitTheOwnerImmediately_when_theyLogInAgainAfterTheChange() throws Exception {
    // given: the half a check that refused everything would also pass. The pair handed back by
    // the login below is minted from the row the change has just stamped, in the same
    // microsecond resolution the column stores — a claim that disagreed by a nanosecond would
    // leave the owner unable to use the account they just recovered.
    String email = "change-and-return@example.com";
    insertUser(email);
    String access = logIn(email, 2);
    mockMvc
        .perform(changePassword(access, PASSWORD, NEW_PASSWORD))
        .andExpect(status().isNoContent());

    // when
    String fresh = logIn(email, 2, NEW_PASSWORD);

    // then
    mockMvc
        .perform(profile(fresh))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.email").value(email));
  }

  @Test
  void should_leaveEveryOtherAccountAlone_when_onePasswordChanges() throws Exception {
    // given: two accounts with a live session each. The stamp is per row and the cache is keyed
    // per account, so a change to one must not be an eviction — or a refusal — for the other.
    String owner = "change-owner@example.com";
    String neighbour = "change-neighbour@example.com";
    insertUser(owner);
    insertUser(neighbour);
    String ownerAccess = logIn(owner, 3);
    String neighbourAccess = logIn(neighbour, 3);
    mockMvc.perform(profile(neighbourAccess)).andExpect(status().isOk());

    // when
    mockMvc
        .perform(changePassword(ownerAccess, PASSWORD, NEW_PASSWORD))
        .andExpect(status().isNoContent());

    // then
    mockMvc.perform(profile(neighbourAccess)).andExpect(status().isOk());
  }

  @Test
  void should_keepTheSessionAlive_when_theProfileIsPatched() throws Exception {
    // given: a rename is not a credential change and must not sign anybody out. It is also the
    // near miss @DynamicUpdate exists for: a static UPDATE carries every mapped column, so a
    // patch would write back the stamp it loaded — and readmit, for the rest of their fifteen
    // minutes, the access tokens a password change committing alongside it had just ended.
    String email = "patch-holder@example.com";
    insertUser(email);
    String access = logIn(email, 4);
    mockMvc.perform(profile(access)).andExpect(status().isOk());

    // when
    mockMvc
        .perform(
            patch("/api/v1/users/me")
                .header("Authorization", "Bearer " + access)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"displayName\":\"Renamed\"}"))
        .andExpect(status().isOk());

    // then
    mockMvc.perform(profile(access)).andExpect(status().isOk());
  }

  @Test
  void should_refuseTheAccessTokenAlreadyInPlay_when_theAccountIsDeleted() throws Exception {
    // given: a warm cache entry — the account was using itself right up to the moment it was
    // removed, which is exactly the state a purge finds. Nothing in the cache can see a DELETE:
    // the row stops existing and an entry loaded a moment earlier still looks like a live
    // account, so without the forget() below the filter authenticates a token whose account is
    // gone even though UserService eventually returns 401.
    String email = "deleted-holder@example.com";
    UUID userId = insertUser(email);
    String access = logIn(email, 5);
    mockMvc.perform(profile(access)).andExpect(status().isOk());

    // when: the same transaction shape AccountPurgeService now uses — deletion and retirement of
    // the cached stamp together, so eviction is hung on the delete's own commit
    transactions.executeWithoutResult(
        status -> {
          jdbc.update("DELETE FROM refresh_tokens WHERE user_id = ?", userId);
          jdbc.update("DELETE FROM users WHERE id = ?", userId);
          credentialsChangeRecorder.forget(userId);
        });

    // then: no row is no stamp, and no stamp is a refusal — the ordinary 401, not a 404 from
    // whichever endpoint the principal happened to reach
    mockMvc.perform(profile(access)).andExpect(status().isUnauthorized());
  }

  @Test
  void should_refuseWithTheOrdinary401_when_theAccountIsDeletedWithoutRetiringItsStamp()
      throws Exception {
    // given: the state above minus the forget() call AccountPurgeService makes. It remains opt-in,
    // so an operator's DELETE, a migration, or this suite's own TRUNCATE can leave a warm entry
    // the cache cannot tell from a live account, for up to MAX_STALENESS.
    String email = "orphan-holder@example.com";
    UUID userId = insertUser(email);
    String access = logIn(email, 6);
    mockMvc.perform(profile(access)).andExpect(status().isOk());

    // when: no forget(), deliberately — this test is about what the endpoint answers once the
    // filter has already admitted a principal that no longer resolves
    transactions.executeWithoutResult(
        status -> {
          jdbc.update("DELETE FROM refresh_tokens WHERE user_id = ?", userId);
          jdbc.update("DELETE FROM users WHERE id = ?", userId);
        });

    // then: 401, and the same document a missing token gets. GET /users/me is documented 200 or
    // 401; a 404 here is both off-contract and a refusal that names its own cause to whoever is
    // holding the token (constraint 16).
    mockMvc
        .perform(profile(access))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
        .andExpect(jsonPath("$.detail").value("Authentication is required"));
  }

  private MockHttpServletRequestBuilder profile(String accessToken) {
    return get("/api/v1/users/me").header("Authorization", "Bearer " + accessToken);
  }

  private MockHttpServletRequestBuilder changePassword(
      String accessToken, String current, String replacement) {
    return put("/api/v1/users/me/password")
        .header("Authorization", "Bearer " + accessToken)
        .contentType(MediaType.APPLICATION_JSON)
        .content(
            "{\"currentPassword\":\"" + current + "\",\"newPassword\":\"" + replacement + "\"}");
  }

  private MockHttpServletRequestBuilder reset(String rawToken, int caller) {
    return post("/api/v1/auth/password/reset")
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"token\":\"" + rawToken + "\",\"newPassword\":\"" + NEW_PASSWORD + "\"}")
        .with(asClient(caller));
  }

  private String logIn(String email, int caller) throws Exception {
    return logIn(email, caller, PASSWORD);
  }

  private String logIn(String email, int caller, String password) throws Exception {
    String body =
        mockMvc
            .perform(
                post("/api/v1/auth/login")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}")
                    .with(asClient(caller)))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    return objectMapper.readTree(body).get("accessToken").asText();
  }

  /**
   * Inserts a live reset offer and answers the raw value to present. Seeded rather than driven
   * through {@code /password/forgot} so this class needs no hold of the mail port, and so no test
   * here has to wait for one.
   */
  private String seedResetToken(UUID userId) {
    String raw = "reset-" + UUID.randomUUID();
    jdbc.update(
        "INSERT INTO password_reset_tokens (id, user_id, token_hash, expires_at)"
            + " VALUES (?, ?, ?, ?)",
        UuidV7.generate(),
        userId,
        TokenHasher.sha256Hex(raw),
        OffsetDateTime.ofInstant(clock.instant().plus(Duration.ofMinutes(30)), ZoneOffset.UTC));
    return raw;
  }

  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        passwordEncoder.encode(PASSWORD),
        "Credential Probe");
    return id;
  }
}
