package com.reprise.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.auth.dto.request.ForgotPasswordRequest;
import com.reprise.auth.dto.request.RefreshRequest;
import com.reprise.auth.dto.request.ResetPasswordRequest;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.UnauthenticatedException;
import com.reprise.fixture.StagedWindow;
import com.reprise.notification.EmailSender;

/**
 * Recovery end to end against a real PostgreSQL: the link that arrives by mail really does open the
 * account, exactly once, and really does end every session that existed before it.
 *
 * <p>The mail port is replaced by a recorder rather than pointed at a server — what is under test
 * is the token in the body, not SMTP. Deliberately not {@code @Transactional}: the concurrency test
 * needs committed rows for other threads to see, so the tables are truncated around each test.
 *
 * <p>Every request here is stamped with an address of this class's own, and a different one per
 * test: five requests per address per fifteen minutes is the limit, the window outlives the whole
 * suite, and {@code /auth/password/*} spends from the same budget as login. See {@link
 * AbstractIntegrationTest#asClient(int)}.
 *
 * <p>The second budget that class describes cannot be stamped away, so it is counted here instead:
 * this class spends <strong>7 of the 20</strong> per-account requests {@code recover@example.com}
 * has in a fifteen-minute window — three {@code /password/forgot} and four {@code /auth/login}. A
 * test added below that carries the same address has thirteen to spend before it starts failing
 * somebody else's test. Update this number when you add one.
 */
@AutoConfigureMockMvc
class PasswordResetIT extends AbstractIntegrationTest {

  private static final String EMAIL = "recover@example.com";
  private static final String OLD_PASSWORD = "the password I forgot";
  private static final String NEW_PASSWORD = "a whole new password";

  /** What the second redemption of one link would choose, if it were allowed to choose anything. */
  private static final String LOSERS_PASSWORD = "the password nobody asked for";

  private static final String LINK = "?token=";

  /** Message bodies the application handed to the mail port, in order. */
  private static final List<String> SENT = new CopyOnWriteArrayList<>();

  /** Declares the override; the bean itself comes from {@link #emailSender()} below. */
  @TestBean private EmailSender emailSender;

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private PasswordEncoder passwordEncoder;
  @Autowired private RefreshRotationService rotationService;
  @Autowired private PasswordResetService passwordResetService;
  @Autowired private TransactionTemplate transactions;

  /** Constraint 9: the suite never calls {@code Instant.now()}, tests included. */
  @Autowired private Clock clock;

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
  void should_letTheOwnerInWithTheNewPasswordOnly_when_theLinkIsFollowed() throws Exception {
    // given: an account whose password is lost, and a session someone is holding
    UUID userId = insertUser();
    seedRefreshToken(userId, UUID.randomUUID(), "gen-1");

    // when
    mockMvc.perform(forgot(EMAIL, 0)).andExpect(status().isNoContent());
    String token = tokenFromTheLastEmail();
    mockMvc.perform(reset(token, NEW_PASSWORD, 0)).andExpect(status().isNoContent());

    // then: the row keeps a digest of the emailed token and never the token itself, so a copy
    // of the database cannot be redeemed against this account
    assertThat(jdbc.queryForObject("SELECT token_hash FROM password_reset_tokens", String.class))
        .isEqualTo(TokenHasher.sha256Hex(token));
    // and: the old password is over, the new one works
    mockMvc.perform(login(OLD_PASSWORD, 0)).andExpect(status().isUnauthorized());
    mockMvc.perform(login(NEW_PASSWORD, 0)).andExpect(status().isOk());
    // and: so is every session that existed before it — recovery is what somebody does when
    // they think their account is taken, and leaving the thief signed in would defeat it
    assertThatThrownBy(() -> rotationService.refresh(new RefreshRequest("gen-1"), "thief"))
        .isInstanceOf(UnauthenticatedException.class);
  }

  @Test
  void should_refuseTheSecondAttempt_when_oneLinkIsFollowedTwice() throws Exception {
    // given
    insertUser();
    mockMvc.perform(forgot(EMAIL, 1)).andExpect(status().isNoContent());
    String token = tokenFromTheLastEmail();
    mockMvc.perform(reset(token, NEW_PASSWORD, 1)).andExpect(status().isNoContent());

    // when / then: a reset link lives in a mailbox, and a mailbox outlives the reset. Single
    // use means the copy left behind in it is worth nothing.
    mockMvc
        .perform(reset(token, "yet another password", 1))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
  }

  @Test
  void should_answerIdentically_when_theAddressHasNoAccount() throws Exception {
    // given
    insertUser();

    // when
    String known = bodyOf(forgot(EMAIL, 2));
    String unknown = bodyOf(forgot("ghost@example.com", 2));

    // then: the endpoint is anonymous, so a distinguishable answer would make it a membership
    // test for a user base of single digits. The per-account counter added later does not change
    // that: it is keyed on the submitted string with no lookup, so it counts this call and the
    // ghost below identically and neither response can be told from the other.
    assertThat(known).isEqualTo(unknown);
    assertThat(known).isEmpty();
    // and: only the real address produced a message
    assertThat(SENT).hasSize(1);
  }

  @Test
  void should_sendNothing_when_theTransactionThatIssuedTheLinkRollsBack() {
    // given: an account, and the service called directly rather than over HTTP — this is about
    // the transaction boundary, and no request means no rate-limit budget spent either
    insertUser();

    // when: the issuing work joins an outer transaction that then rolls back. That is the shape
    // any later caller of requestReset has, and the shape this one already has whenever the
    // commit fails — a lost connection, a constraint, a serialisation failure. Handing the
    // message to the mail port inside the transaction means a link is on its way to somebody's
    // mailbox while the row that would honour it is being erased: they follow it, are refused
    // in the same words a forged link gets, and have no way to tell that recovery is broken
    // rather than that they were slow.
    transactions.executeWithoutResult(
        status -> {
          passwordResetService.requestReset(new ForgotPasswordRequest(EMAIL));
          status.setRollbackOnly();
        });

    // then: no row, and no message either
    assertThat(count("SELECT count(*) FROM password_reset_tokens")).isZero();
    assertThat(SENT).isEmpty();
  }

  @Test
  void should_endASessionRotatingBesideIt_when_thePasswordIsReset() throws Exception {
    // given: a live session and a valid link, with a rotation of that session in flight —
    // the ordinary case, since a client refreshes in the background while its owner is busy
    // recovering the account on another device
    UUID userId = insertUser();
    UUID family = UUID.randomUUID();
    seedRefreshToken(userId, family, "gen-1");
    seedResetToken(userId, "reset-me");

    // when: the successor is minted but not committed when the reset goes to sweep. The
    // transaction is held open by the test rather than by luck, so the window this exercises
    // is the real one and not one the scheduler happened to grant — and meet() returns only
    // once the reset really is blocked behind it, so a race that never raced fails as itself.
    try (StagedWindow<String> rotation =
        StagedWindow.open(
            transactions,
            jdbc,
            "the rotation",
            () -> rotationService.refresh(new RefreshRequest("gen-1"), "owner").refreshToken())) {
      Future<Void> reset =
          rotation.meet(
              "the reset",
              () -> {
                passwordResetService.reset(new ResetPasswordRequest("reset-me", NEW_PASSWORD));
                return null;
              });
      String gen2 = rotation.release();
      StagedWindow.await(reset);

      // then: no session survives the password change. The sweep is one statement on one
      // snapshot, so a successor committed after that snapshot was taken is invisible to it —
      // and a survivor here is not a stray row, it is the session the reset was performed to
      // end, alive for its full thirty days.
      assertThat(revokedAtOf(userId)).hasSize(2).doesNotContainNull();
      assertThatThrownBy(() -> rotationService.refresh(new RefreshRequest(gen2), "owner"))
          .isInstanceOf(UnauthenticatedException.class);
    }
  }

  @Test
  void should_spendTheLinkOnce_when_twoRedemptionsPresentItTogether() throws Exception {
    // given: one live link and two requests holding it. A double-click, a retry on gym wifi and
    // a stolen link redeemed beside its owner all arrive in exactly this shape, and reading
    // used_at before the lock is taken lets every one of them pass the check.
    UUID userId = insertUser();
    seedResetToken(userId, "reset-me");

    // when: the first redemption has done its work and not yet committed when the second
    // arrives, so the second still reads used_at IS NULL. The transaction is held open by the
    // test rather than by luck, so this is the real window and not one the scheduler granted.
    try (StagedWindow<Void> first =
        StagedWindow.open(
            transactions,
            jdbc,
            "the first redemption",
            () -> {
              passwordResetService.reset(new ResetPasswordRequest("reset-me", NEW_PASSWORD));
              return null;
            })) {
      // meet() returns only once the second redemption is blocked behind the first, and throws
      // otherwise — so the interleaving is established before a single outcome is asserted, and
      // a race that never raced fails as itself rather than as a test that proved nothing
      Future<Boolean> second =
          first.meet("the second redemption", () -> refused("reset-me", LOSERS_PASSWORD));
      first.release();

      // then: single use means single use under concurrency too. Both redemptions serialise on
      // the user lock and both commit otherwise — and the second silently replaces the password
      // the first person chose, so the owner is locked out of the account they just recovered.
      assertThat(StagedWindow.await(second)).isTrue();
      // and: the password that stands is the winner's, proved through the login path rather
      // than by reading a row — the account is what the race is actually about
      mockMvc.perform(login(NEW_PASSWORD, 3)).andExpect(status().isOk());
      mockMvc.perform(login(LOSERS_PASSWORD, 3)).andExpect(status().isUnauthorized());
    }
  }

  /**
   * True when the redemption was refused as documented; any other failure escapes rather than
   * counts.
   */
  private boolean refused(String token, String newPassword) {
    try {
      passwordResetService.reset(new ResetPasswordRequest(token, newPassword));
      return false;
    } catch (UnauthenticatedException expected) {
      return true;
    }
  }

  private String tokenFromTheLastEmail() {
    assertThat(SENT).isNotEmpty();
    String body = SENT.get(SENT.size() - 1);
    assertThat(body).contains("http://localhost:5173/reset-password" + LINK);
    return body.substring(body.lastIndexOf(LINK) + LINK.length());
  }

  private String bodyOf(MockHttpServletRequestBuilder request) throws Exception {
    return mockMvc
        .perform(request)
        .andExpect(status().isNoContent())
        .andExpect(content().string(""))
        .andReturn()
        .getResponse()
        .getContentAsString();
  }

  private MockHttpServletRequestBuilder forgot(String email, int caller) {
    return post("/api/v1/auth/password/forgot")
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"email\":\"" + email + "\"}")
        .with(asClient(caller));
  }

  private MockHttpServletRequestBuilder reset(String token, String password, int caller) {
    return post("/api/v1/auth/password/reset")
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"token\":\"" + token + "\",\"newPassword\":\"" + password + "\"}")
        .with(asClient(caller));
  }

  private MockHttpServletRequestBuilder login(String password, int caller) {
    return post("/api/v1/auth/login")
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"email\":\"" + EMAIL + "\",\"password\":\"" + password + "\"}")
        .with(asClient(caller));
  }

  private UUID insertUser() {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        EMAIL,
        passwordEncoder.encode(OLD_PASSWORD),
        "Recovering");
    return id;
  }

  private void seedRefreshToken(UUID userId, UUID familyId, String raw) {
    jdbc.update(
        "INSERT INTO refresh_tokens (id, user_id, token_hash, family_id, expires_at)"
            + " VALUES (?, ?, ?, ?, ?)",
        UuidV7.generate(),
        userId,
        TokenHasher.sha256Hex(raw),
        familyId,
        Timestamp.from(clock.instant().plus(Duration.ofDays(30))));
  }

  private void seedResetToken(UUID userId, String raw) {
    jdbc.update(
        "INSERT INTO password_reset_tokens (id, user_id, token_hash, expires_at) VALUES (?, ?, ?, ?)",
        UuidV7.generate(),
        userId,
        TokenHasher.sha256Hex(raw),
        Timestamp.from(clock.instant().plus(Duration.ofMinutes(30))));
  }

  private List<Instant> revokedAtOf(UUID userId) {
    return jdbc.query(
        "SELECT revoked_at FROM refresh_tokens WHERE user_id = ?",
        (rs, row) -> {
          Timestamp revokedAt = rs.getTimestamp("revoked_at");
          return revokedAt == null ? null : revokedAt.toInstant();
        },
        userId);
  }

  private long count(String sql) {
    Long count = jdbc.queryForObject(sql, Long.class);
    return count == null ? 0 : count;
  }
}
