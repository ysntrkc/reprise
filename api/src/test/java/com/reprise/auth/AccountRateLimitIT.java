package com.reprise.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.assertj.core.data.Offset;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The per-account window, and the one property it exists to keep: running out of budget must not
 * tell a caller whether the address they typed belongs to an account.
 *
 * <p>A counter keyed on the submitted address is the only thing that stands behind a distributed
 * attack — IP diversity is cheap, so a botnet never fills a per-address window — and it is also the
 * one place a counter could leak what the identical 401 refuses to say. If attempts against a known
 * address were counted and attempts against an unknown one were not, the 429 would be a membership
 * test for a user base of single digits.
 *
 * <p>The budget is three here rather than the configured twenty, and the per-address budget is
 * raised out of the way, so that what these tests observe is unambiguously the account window and
 * not its neighbour. Both are overridden together, which gives this class a context of its own and
 * therefore a limiter of its own; every test still uses addresses nobody else in the class has
 * touched, because the window is fifteen minutes of a real clock and nothing resets it between
 * tests. See {@link AbstractIntegrationTest#asClient(int)} for the same trap on the address
 * counter.
 *
 * <p>Deliberately not {@code @Transactional}: the assertions read back through HTTP requests of
 * their own, so the table is truncated around each test instead.
 */
@AutoConfigureMockMvc
@TestPropertySource(properties = {"app.auth.account-attempts=3", "app.auth.client-attempts=1000"})
class AccountRateLimitIT extends AbstractIntegrationTest {

  private static final int ACCOUNT_ATTEMPTS = 3;

  private static final String PASSWORD = "the password I chose";
  private static final String WRONG = "not the password I chose";

  /** Fields that differ between any two responses by construction and carry no verdict. */
  private static final String TRACE_ID = "traceId";

  private static final String RETRY_AFTER_SECONDS = "retryAfterSeconds";

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private ObjectMapper objectMapper;
  @Autowired private PasswordEncoder passwordEncoder;

  @BeforeEach
  @AfterEach
  void emptyTheSystem() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_refuseOnTheSameAttemptWithTheSameDocument_when_oneAddressHasAnAccountAndOneDoesNot()
      throws Exception {
    // given: one address that exists and one that does not, guessed at separately so each has a
    // budget of its own to run out of
    String known = "known-1@example.com";
    String ghost = "ghost-1@example.com";
    insertUser(known);

    // when: the same number of attempts against each
    for (int i = 0; i < ACCOUNT_ATTEMPTS; i++) {
      mockMvc.perform(login(known, WRONG, 0)).andExpect(status().isUnauthorized());
      mockMvc.perform(login(ghost, WRONG, 0)).andExpect(status().isUnauthorized());
    }
    MvcResult refusedKnown = mockMvc.perform(login(known, WRONG, 0)).andReturn();
    MvcResult refusedGhost = mockMvc.perform(login(ghost, WRONG, 0)).andReturn();

    // then: both run out on the same attempt. Were the counter to skip addresses with no
    // account, this one would still be a 401 — and "I ran out of guesses" would mean "this
    // address is real".
    assertThat(refusedKnown.getResponse().getStatus()).isEqualTo(429);
    assertThat(refusedGhost.getResponse().getStatus()).isEqualTo(429);
    // and: the two documents are the same document. traceId is per request and the countdown is
    // a function of the wall clock, so those two are compared separately below; everything a
    // caller could read a verdict out of — type, title, status, detail, code, instance — is not
    // merely similar but equal.
    assertThat(comparableBody(refusedKnown)).isEqualTo(comparableBody(refusedGhost));
    // and: the countdown is a countdown, not a signal. It is measured from the first attempt in
    // each window, and those were milliseconds apart, so it is asserted as a bounded remainder
    // rather than as an exact match.
    assertThat(retryAfter(refusedKnown)).isCloseTo(retryAfter(refusedGhost), Offset.offset(5L));
    assertThat(refusedKnown.getResponse().getHeader("Retry-After")).isNotNull();
    assertThat(refusedGhost.getResponse().getHeader("Retry-After")).isNotNull();
  }

  @Test
  void should_refuseBeforeTheCredentialIsVerified_when_theAccountWindowIsSpent() throws Exception {
    // given: an account whose budget is spent, and the right password for it. If the limiter ran
    // after the credential had been looked at, this request would succeed — and every refused
    // request would cost a bcrypt for a real address and nothing for an invented one, which is a
    // stopwatch answering the question the 401 refuses to.
    String known = "known-2@example.com";
    insertUser(known);
    for (int i = 0; i < ACCOUNT_ATTEMPTS - 1; i++) {
      mockMvc.perform(login(known, WRONG, 1)).andExpect(status().isUnauthorized());
    }
    long verifiedNanos = timed(login(known, WRONG, 1), 401);

    // when
    long refusedNanos = timed(login(known, PASSWORD, 1), 429);

    // then: the correct password buys nothing, and no session was minted by the attempt
    assertThat(count("SELECT count(*) FROM refresh_tokens")).isZero();
    // and: the refusal cost nothing like a verification. bcrypt at strength 12 is deliberately
    // some hundreds of milliseconds and a map lookup is microseconds, so the margin here is two
    // orders of magnitude — a refusal that had paid for a hash could not fit inside half of one.
    assertThat(refusedNanos)
        .as("the 429 took %d ns against a verified 401 at %d ns", refusedNanos, verifiedNanos)
        .isLessThan(verifiedNanos / 2);
  }

  @Test
  void should_refuseTheAccount_when_everyGuessArrivesFromADifferentClient() throws Exception {
    // given: the attack the per-address window cannot see. Each of these requests is the first
    // and only one from its own client address, so no address window is ever more than one deep.
    String known = "known-3@example.com";
    insertUser(known);

    // when
    for (int caller = 0; caller < ACCOUNT_ATTEMPTS; caller++) {
      mockMvc.perform(login(known, WRONG, 10 + caller)).andExpect(status().isUnauthorized());
    }

    // then: counted against the account regardless of where it came from
    mockMvc.perform(login(known, WRONG, 20)).andExpect(status().isTooManyRequests());
  }

  /** Everything in the problem document that is not per-request noise. */
  private ObjectNode comparableBody(MvcResult result) throws Exception {
    ObjectNode body = (ObjectNode) objectMapper.readTree(result.getResponse().getContentAsString());
    body.remove(TRACE_ID);
    body.remove(RETRY_AFTER_SECONDS);
    return body;
  }

  private long retryAfter(MvcResult result) throws Exception {
    return objectMapper
        .readTree(result.getResponse().getContentAsString())
        .path(RETRY_AFTER_SECONDS)
        .asLong();
  }

  /**
   * Nanoseconds spent inside the request, having first pinned the status it answered with.
   *
   * <p>The one piece of wall-clock arithmetic in this suite, and the only place constraint 9's
   * injected {@code Clock} cannot serve: what is being measured is real elapsed time through the
   * whole stack, which a clock the test controls by definition does not advance. {@code nanoTime}
   * is a monotonic interval source rather than {@code Instant.now()} — it names no instant and
   * cannot be frozen because there is nothing about it to freeze.
   *
   * <p>The assertion built on it is self-calibrating: it compares a 429 against a 401 measured in
   * the same run on the same machine, so it needs no absolute threshold and the true margin is two
   * orders of magnitude. That is what lets it stay non-flaky while remaining the only assertion in
   * the suite that would catch the limiter moving to <em>after</em> credential verification.
   */
  private long timed(MockHttpServletRequestBuilder request, int expectedStatus) throws Exception {
    long start = System.nanoTime();
    mockMvc.perform(request).andExpect(status().is(expectedStatus));
    return System.nanoTime() - start;
  }

  private MockHttpServletRequestBuilder login(String email, String password, int caller) {
    return post("/api/v1/auth/login")
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}")
        .with(asClient(caller));
  }

  private void insertUser(String email) {
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        UuidV7.generate(),
        email,
        passwordEncoder.encode(PASSWORD),
        "Probe");
  }

  private long count(String sql) {
    Long count = jdbc.queryForObject(sql, Long.class);
    return count == null ? 0 : count;
  }
}
