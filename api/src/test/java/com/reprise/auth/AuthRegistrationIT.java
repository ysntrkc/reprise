package com.reprise.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.auth.dto.request.CreateInviteRequest;
import com.reprise.auth.dto.request.RegisterRequest;
import com.reprise.auth.dto.response.TokenPairResponse;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.UnauthenticatedException;
import com.reprise.fixture.CapturedLog;
import com.reprise.fixture.StagedWindow;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Registration against a real PostgreSQL, because the three claims that matter here cannot be made
 * against mocks: that one invitation admits exactly one account under concurrency, that the
 * duplicate-email check folds case the way the {@code citext} column does, and that a browser's
 * User-Agent fits the column it is stored in.
 *
 * <p>Deliberately not {@code @Transactional}: these tests need committed rows for other threads to
 * see, so the tables are truncated around each one instead of rolled back.
 *
 * <p>Every MockMvc request carries an address of this class's own, and a different one per test
 * method: {@code /auth/register} is rate-limited at five requests per address per fifteen minutes,
 * the window outlives the whole suite and nothing resets it between classes. See {@link
 * AbstractIntegrationTest#asClient(int)}. No method here sends more than three. The race tests go
 * through {@code AuthService} directly and meet no limiter at all.
 */
@AutoConfigureMockMvc
@TestPropertySource(properties = "app.auth.bootstrap-invite-code=it-bootstrap")
class AuthRegistrationIT extends AbstractIntegrationTest {

  private static final String BOOTSTRAP = "it-bootstrap";
  private static final String PASSWORD = "correct horse battery";

  /** The one address two registrations are made to want at the same moment. */
  private static final String TWIN = "twin@example.com";

  /**
   * Held at INFO below while everything else under {@code org.hibernate} is raised to DEBUG. This
   * is the category {@code EntityPrinter} logs to, and at DEBUG it prints "Listing entities:"
   * followed by every flushed entity's whole state — for {@code User} that is the submitted address
   * <em>and</em> the bcrypt hash. Printing entity state is what that logger exists to do, so
   * raising it and then asserting no address appeared would be asserting against the instruction
   * this test itself gave. The leak this test is about is the opposite kind: somebody else's
   * formatter carrying a value into a line nobody chose — pgjdbc's {@code Detail: Key (email)=(…)},
   * which Hibernate prints at ERROR before any code here has seen the exception. That path runs at
   * ERROR and is unaffected by this.
   *
   * <p>Hibernate 7 is where this started mattering: the same printer under Boot 3's Hibernate 6 did
   * not reach a DEBUG-enabled {@code org.hibernate} in this suite, and the upgrade turned a passing
   * assertion into a failing one without anything in this project changing.
   *
   * <p>{@code org.hibernate.orm.core} is broader than the one message, and that cost is real —
   * nothing else logged under it is captured while this test runs. There is no finer category:
   * {@code EntityPrinter} logs through {@code CoreMessageLogger}, whose name this is.
   *
   * <p>Its cousin is recorded in {@code application-dev.yml}: {@code org.hibernate.orm.jdbc.bind}
   * is deliberately absent there for the same reason, and this category belongs on the same list of
   * things nobody turns on.
   */
  private static final String HIBERNATE_ENTITY_DUMP = "org.hibernate.orm.core";

  /**
   * Must stay below the connection pool's maximum. A racer that loses the bootstrap lock waits
   * while still holding its connection, so a field wider than the pool would starve the winner of
   * the connection it needs to commit, and the race would hang rather than fail.
   */
  private static final int RACERS = 6;

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private ObjectMapper objectMapper;
  @Autowired private AuthService authService;
  @Autowired private InviteService inviteService;
  @Autowired private TransactionTemplate transactions;

  @BeforeEach
  @AfterEach
  void emptyTheSystem() {
    // CASCADE rather than an ordered delete: every table that references users is empty in this
    // suite, and naming them one by one would rot as the schema grows.
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_createTheFirstAdministrator_when_theBootstrapCodeIsPresented() throws Exception {
    // given / when
    String body =
        mockMvc
            .perform(register(BOOTSTRAP, "owner@example.com", "Owner", 1))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.user.role").value("ADMIN"))
            .andExpect(jsonPath("$.expiresIn").value(900))
            .andReturn()
            .getResponse()
            .getContentAsString();

    // then: the account is really there, and nothing that could authenticate it came back
    assertThat(count("SELECT count(*) FROM users WHERE role = 'ADMIN'")).isOne();
    assertThat(body).doesNotContain(PASSWORD).doesNotContain("$2a$");
    assertThat(objectMapper.readTree(body).path("refreshToken").asText()).isNotBlank();
  }

  @Test
  void should_admitTheHolderAndSpendTheSeat_when_registeringWithAnInvitation() throws Exception {
    // given
    UUID owner = bootstrap("owner@example.com", 2);
    String code = issueInvite(owner);

    // when
    mockMvc
        .perform(register(code, "friend@example.com", "Friend", 2))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.user.role").value("USER"));

    // then: an invited account is an ordinary one, and its seat is gone
    assertThat(count("SELECT count(*) FROM users")).isEqualTo(2);
    assertThat(acceptedBy(code))
        .isEqualTo(
            jdbc.queryForObject(
                "SELECT id FROM users WHERE email = CAST(? AS citext)",
                UUID.class,
                "friend@example.com"));
    // and: presenting the same code again is refused, not admitted a second time
    mockMvc
        .perform(register(code, "second@example.com", "Second", 2))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void should_refuseRegistration_when_theEmailDiffersOnlyInCase() throws Exception {
    // given: an account stored in lower case, and a perfectly good invitation
    UUID owner = bootstrap("ada@example.com", 3);
    String code = issueInvite(owner);

    // when / then: users.email is citext, so this address is taken — a duplicate check that
    // compared case-sensitively would pass here and fail on the unique index instead, as a 500
    mockMvc
        .perform(register(code, "Ada@Example.com", "Ada", 3))
        .andExpect(status().isUnauthorized());
    assertThat(count("SELECT count(*) FROM users")).isOne();
  }

  @Test
  void should_answerIdentically_when_theEmailIsTakenAndWhenTheInviteIsUnknown() throws Exception {
    // given
    UUID owner = bootstrap("ada@example.com", 4);
    String code = issueInvite(owner);

    // when
    JsonNode takenEmail = refusalOf(register(code, "Ada@Example.com", "Ada", 4));
    JsonNode unknownInvite = refusalOf(register("rpi_never-issued", "new@example.com", "New", 4));

    // then: holding one open invitation must not turn registration into a directory lookup.
    // traceId is per-request and instance is the same path, so the rest of the document is
    // the whole of what a caller can compare.
    assertThat(takenEmail.path("detail")).isEqualTo(unknownInvite.path("detail"));
    assertThat(takenEmail.path("code")).isEqualTo(unknownInvite.path("code"));
    assertThat(takenEmail.path("title")).isEqualTo(unknownInvite.path("title"));
    assertThat(takenEmail.path("status")).isEqualTo(unknownInvite.path("status"));
    // and: the refused attempt did not spend the invitation of whoever holds it
    assertThat(acceptedBy(code)).isNull();
  }

  @Test
  void should_logIn_when_theEmailIsGivenInAnotherCasing() throws Exception {
    // given
    bootstrap("ada@example.com", 0);

    // when / then: the login lookup goes through the same cast as the duplicate check.
    // asClient keeps this attempt out of the rate limiter's shared default-address window —
    // see AbstractIntegrationTest#asClient.
    mockMvc
        .perform(
            post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"ADA@EXAMPLE.COM\",\"password\":\"" + PASSWORD + "\"}")
                .with(asClient(0)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.user.email").value("ada@example.com"));
  }

  @Test
  void should_storeATruncatedUserAgent_when_theHeaderIsLongerThanTheColumn() throws Exception {
    // given: refresh_tokens.user_agent is varchar(255) and the header is unbounded
    String longAgent = "Mozilla/5.0 ".repeat(40);

    // when
    mockMvc
        .perform(
            register(BOOTSTRAP, "owner@example.com", "Owner", 5).header("User-Agent", longAgent))
        .andExpect(status().isCreated());

    // then: without the truncation this insert fails and a correct registration answers 500
    assertThat(jdbc.queryForObject("SELECT user_agent FROM refresh_tokens", String.class))
        .hasSize(255)
        .isEqualTo(longAgent.substring(0, 255));
  }

  @Test
  void should_admitExactlyOneAccount_when_registrationsRaceForOneInvitation() throws Exception {
    // given: one seat, several holders of the same code arriving together
    UUID owner = bootstrap("owner@example.com", 6);
    String code = issueInvite(owner);

    // when
    long admitted =
        race(
            IntStream.range(0, RACERS)
                .mapToObj(i -> request(code, "racer" + i + "@example.com"))
                .toList());

    // then: an invitation is one seat. Checking that it is open and then consuming it in two
    // steps lets every racer pass the check before any of them consumes it.
    assertThat(admitted).isOne();
    assertThat(count("SELECT count(*) FROM users")).isEqualTo(2);
    assertThat(acceptedBy(code)).isNotNull();
  }

  @Test
  void should_mintExactlyOneAdministrator_when_bootstrapRegistrationsRace() throws Exception {
    // given: an empty system and several callers holding the bootstrap code

    // when
    long admitted =
        race(
            IntStream.range(0, RACERS)
                .mapToObj(i -> request(BOOTSTRAP, "owner" + i + "@example.com"))
                .toList());

    // then: the gate is "no user exists yet", and an unlocked read of that answers yes to
    // every racer at once — which hands out the administrator role more than once
    assertThat(admitted).isOne();
    assertThat(count("SELECT count(*) FROM users WHERE role = 'ADMIN'")).isOne();
    assertThat(count("SELECT count(*) FROM users")).isOne();
  }

  @Test
  void should_refuseInTheWordsOfABadInvite_when_theAddressIsTakenBetweenTheCheckAndTheInsert() {
    // given: an open invitation, and a first registration for the same address holding its row
    // uncommitted. The arriving registration's own duplicate check cannot see that row — READ
    // COMMITTED — so it passes the check exactly as the review said it would, and meets
    // uk_users_email at the insert instead.
    UUID owner = bootstrap("owner@example.com", 10);
    String code = issueInvite(owner);
    try (CapturedLog log =
            CapturedLog.raisingToDebug("org.hibernate", "com.reprise", "org.postgresql")
                .silencing(HIBERNATE_ENTITY_DUMP);
        StagedWindow<Void> firstRegistration =
            StagedWindow.open(
                transactions,
                jdbc,
                "the first registration",
                () -> {
                  insertUser(TWIN);
                  return null;
                })) {
      Future<TokenPairResponse> second =
          firstRegistration.meet(
              "the second registration", () -> authService.register(request(code, TWIN), "junit"));

      // when
      firstRegistration.release();

      // then: the refusal every other registration refusal uses, in the invite's own words.
      // A DataIntegrityViolationException escaping here is a 500 where the rest of the endpoint
      // answers 401 — constraint 16, distinguishable by the one path a caller can provoke.
      assertThatThrownBy(() -> StagedWindow.await(second))
          .isInstanceOf(UnauthenticatedException.class)
          .hasMessage(InviteService.REFUSAL);

      // and: nothing carried the submitted address into a log line, at any level. Constraint 17
      // and Requirements 4.4, which is unqualified — and the leak is not in code this project
      // wrote: pgjdbc puts `Detail: Key (email)=(...)` in the message and Hibernate prints that
      // message at ERROR before anything here has seen the exception.
      assertThat(log.lines())
          .as("the submitted address reached a log line")
          .noneMatch(line -> line.contains(TWIN));
    }
  }

  @Test
  void should_escapeRatherThanCountAsARefusal_when_aRacerFailsUnexpectedly() {
    // given: an attempt that fails the way a 500 fails rather than the way a refusal does —
    // a display name one character longer than the column that has to hold it
    UUID owner = bootstrap("owner@example.com", 9);
    String code = issueInvite(owner);
    RegisterRequest tooLong =
        new RegisterRequest(code, "long@example.com", PASSWORD, "n".repeat(81));

    // when / then: the two race tests above rest on this helper, and they are evidence for
    // constraint 16 under concurrency only for as long as a tallied refusal is the documented
    // refusal. A catch wide enough to take any RuntimeException counts this racer as correctly
    // turned away, so both of them would go on reporting "exactly one admitted" while the other
    // five callers got an error page — the tests passing, and the claim they make untrue.
    assertThatThrownBy(() -> race(List.of(tooLong)))
        .isInstanceOf(ExecutionException.class)
        .rootCause()
        .isNotInstanceOf(UnauthenticatedException.class);
  }

  @Test
  void should_refuseTheSeat_when_theInvitationWasSpentAfterTheCheck() {
    // given: the invitation was open when this caller checked it, and taken by the time the
    // caller got round to consuming it
    UUID owner = bootstrap("owner@example.com", 7);
    String code = issueInvite(owner);
    Invite seen = inviteService.requireOpenInvite(code, "second@example.com");
    UUID first = insertUser("first@example.com");
    inviteService.markAccepted(seen, first);

    // when / then: refused in the same words as an unknown code — never a silent overwrite
    UUID second = insertUser("second@example.com");
    assertThatThrownBy(() -> inviteService.markAccepted(seen, second))
        .isInstanceOf(UnauthenticatedException.class)
        .hasMessage(InviteService.REFUSAL);
    assertThat(acceptedBy(code)).isEqualTo(first);
  }

  @Test
  void should_notResurrectTheInvitation_when_itWasRevokedAfterTheCheck() {
    // given: an administrator revoked the invitation between the check and the consumption
    UUID owner = bootstrap("owner@example.com", 8);
    String code = issueInvite(owner);
    Invite seen = inviteService.requireOpenInvite(code, "late@example.com");
    inviteService.revoke(seen.getId());
    UUID late = insertUser("late@example.com");

    // when / then: saving the detached copy would merge it, and a merge of an entity whose row
    // has gone re-inserts it — a revoked invitation coming back as an accepted one
    assertThatThrownBy(() -> inviteService.markAccepted(seen, late))
        .isInstanceOf(UnauthenticatedException.class);
    assertThat(count("SELECT count(*) FROM invites")).isZero();
  }

  private long race(List<RegisterRequest> attempts) throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(attempts.size());
    CyclicBarrier gate = new CyclicBarrier(attempts.size());
    try {
      List<Future<Boolean>> outcomes =
          pool.invokeAll(attempts.stream().map(request -> attempt(gate, request)).toList());
      long admitted = 0;
      for (Future<Boolean> outcome : outcomes) {
        if (Boolean.TRUE.equals(outcome.get())) {
          admitted++;
        }
      }
      return admitted;
    } finally {
      pool.shutdownNow();
    }
  }

  /**
   * One racer. Answers true if it was admitted and false only if it was turned away in the words
   * constraint 16 prescribes — {@link UnauthenticatedException} and nothing wider.
   *
   * <p>The width of this catch is what the two race tests above are worth. They exist to show that
   * one seat admits one account and that every other caller is refused <em>identically</em>; a
   * {@code catch (RuntimeException)} counts a constraint violation surfacing as a 500 as a refusal
   * just as happily, so both tests would still report "exactly one admitted" in a system that
   * answered five callers with an error page. Anything that is not the documented refusal escapes
   * through {@code Future.get} instead and fails the test as itself.
   */
  private Callable<Boolean> attempt(CyclicBarrier gate, RegisterRequest request) {
    return () -> {
      gate.await(10, TimeUnit.SECONDS);
      try {
        authService.register(request, "race");
        return true;
      } catch (UnauthenticatedException refused) {
        return false;
      }
    };
  }

  private RegisterRequest request(String code, String email) {
    return new RegisterRequest(code, email, PASSWORD, "Racer");
  }

  @Test
  void should_authenticateTheNewAccountAtOnce_when_registrationHandsBackItsPair() throws Exception {
    // given: registration stamps users.credentials_changed_at and mints an access token carrying
    // that same value, in one transaction. The two are compared for equality on every request,
    // so a stamp written at nanosecond resolution and stored at microsecond resolution would
    // leave this pair refused the instant it was used — registered, and immediately signed out.
    String body =
        mockMvc
            .perform(register(BOOTSTRAP, "instant@example.com", "Owner", 6))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
    String access = objectMapper.readTree(body).path("accessToken").asText();

    // when / then
    mockMvc
        .perform(get("/api/v1/users/me").header("Authorization", "Bearer " + access))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.email").value("instant@example.com"));
  }

  private MockHttpServletRequestBuilder register(
      String code, String email, String displayName, int caller) throws Exception {
    return post("/api/v1/auth/register")
        .contentType(MediaType.APPLICATION_JSON)
        .content(
            objectMapper.writeValueAsString(
                new RegisterRequest(code, email, PASSWORD, displayName)))
        .with(asClient(caller));
  }

  private JsonNode refusalOf(MockHttpServletRequestBuilder request) throws Exception {
    return objectMapper.readTree(
        mockMvc
            .perform(request)
            .andExpect(status().isUnauthorized())
            .andReturn()
            .getResponse()
            .getContentAsString());
  }

  /** Registers the first account through the API, which is the only way to obtain an ADMIN. */
  private UUID bootstrap(String email, int caller) {
    try {
      mockMvc.perform(register(BOOTSTRAP, email, "Owner", caller)).andExpect(status().isCreated());
    } catch (Exception e) {
      throw new IllegalStateException("bootstrap registration failed", e);
    }
    return jdbc.queryForObject(
        "SELECT id FROM users WHERE email = CAST(? AS citext)", UUID.class, email);
  }

  private String issueInvite(UUID owner) {
    return inviteService.issue(owner, new CreateInviteRequest(null, 7)).code();
  }

  private UUID insertUser(String email) {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        email,
        "$2a$12$notarealhash",
        "Probe");
    return id;
  }

  private UUID acceptedBy(String code) {
    return jdbc.queryForObject(
        "SELECT accepted_by FROM invites WHERE code_hash = ?",
        UUID.class,
        TokenHasher.sha256Hex(code));
  }

  private long count(String sql) {
    Long count = jdbc.queryForObject(sql, Long.class);
    return count == null ? 0 : count;
  }
}
