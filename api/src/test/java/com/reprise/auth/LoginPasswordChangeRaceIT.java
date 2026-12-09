package com.reprise.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.auth.dto.request.LoginRequest;
import com.reprise.auth.dto.request.ResetPasswordRequest;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.UnauthenticatedException;
import com.reprise.fixture.AccessTokens;
import com.reprise.fixture.StagedWindow;
import com.reprise.security.JwtService;
import com.reprise.user.Role;

/**
 * The window between a login reading a credential and minting a session for it.
 *
 * <p>bcrypt at strength 12 costs roughly 200 ms, and {@code AuthService.login} spends it between
 * reading the stored hash and inserting a refresh token. A password reset or a {@code PUT
 * /users/me/password} committing inside that window ends every session it can see — and the one
 * this login is about to insert is not one of them. What lands is a live thirty-day session minted
 * from a password its owner has just replaced, which is the single outcome recovery exists to
 * prevent.
 *
 * <p>The window is held open by the test rather than waited for: the password encoder is replaced
 * by one that delegates to the real bcrypt and then parks the caller inside {@code matches} until
 * this test releases it. Nothing here depends on the scheduler, and a login that never reaches the
 * window fails as itself rather than passing as a race that never raced.
 *
 * <p>Deliberately not {@code @Transactional}: the threads have to see each other's committed rows,
 * so the tables are truncated around each test instead.
 *
 * <p>Logins are driven through {@code AuthService} rather than MockMvc, as {@code
 * RefreshRotationIT} drives rotation. What is under test is the service's transaction and the order
 * of the statements inside it, and the only thing the controller would add is {@code
 * AuthRateLimiter} — a singleton shared by the whole suite with a fifteen-minute window and a
 * budget of five, which this class would spend a dozen of. The one MockMvc request here is {@code
 * PUT /users/me/password}, which is limited per authenticated caller rather than per address; each
 * test inserts an account of its own, so each gets a budget of its own and spends one of it. See
 * {@link AbstractIntegrationTest#asClient(int)} for the trap being avoided.
 */
@AutoConfigureMockMvc
class LoginPasswordChangeRaceIT extends AbstractIntegrationTest {

  private static final String EMAIL = "racer@example.com";
  private static final String OLD_PASSWORD = "the password I am typing";
  private static final String NEW_PASSWORD = "a whole new password";

  /** Production strength, because the width of the window is the point. */
  private static final int BCRYPT_STRENGTH = 12;

  private static final long TIMEOUT_SECONDS = 20;

  /** Armed by a test, consumed by the next verification only. See {@link #armThePause()}. */
  private static final AtomicReference<Pause> PAUSE = new AtomicReference<>();

  /** Declares the override; the bean itself comes from {@link #passwordEncoder()} below. */
  @TestBean private PasswordEncoder passwordEncoder;

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private AuthService authService;
  @Autowired private PasswordResetService passwordResetService;
  @Autowired private JwtService jwtService;
  @Autowired private TransactionTemplate transactions;

  /**
   * Real bcrypt, at the real cost, with one addition: once armed it parks the next caller inside
   * {@code matches}. That is precisely where a login sits between reading the stored hash and
   * writing anything, so a change committed while a caller is parked there is the race itself,
   * staged rather than hoped for.
   */
  static PasswordEncoder passwordEncoder() {
    BCryptPasswordEncoder delegate = new BCryptPasswordEncoder(BCRYPT_STRENGTH);
    return new PasswordEncoder() {
      @Override
      public String encode(CharSequence rawPassword) {
        return delegate.encode(rawPassword);
      }

      @Override
      public boolean matches(CharSequence rawPassword, String encodedPassword) {
        boolean result = delegate.matches(rawPassword, encodedPassword);
        Pause pause = PAUSE.getAndSet(null);
        if (pause != null) {
          pause.entered().countDown();
          awaitQuietly(pause.release(), "timed out holding the verification open");
        }
        return result;
      }
    };
  }

  @BeforeEach
  @AfterEach
  void emptyTheSystem() {
    PAUSE.set(null);
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_mintNoSession_when_aResetCommitsDuringTheVerification() throws Exception {
    // given: an account with a reset link outstanding, and a login of the old password in
    // flight — the ordinary shape of "I asked for a reset on my phone and then typed the old
    // password on my laptop out of habit"
    UUID userId = insertUser();
    seedResetToken(userId, "reset-me");
    Pause pause = armThePause();
    ExecutorService pool = Executors.newFixedThreadPool(1);

    try {
      // when: the reset runs to completion — password replaced, every session swept — while the
      // login is parked inside the verification, holding the hash it read before any of it
      Future<Outcome> login = pool.submit(() -> attemptLogin(OLD_PASSWORD));
      assertThat(pause.entered().await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
          .as("the login never reached the verification — the window was not staged")
          .isTrue();
      passwordResetService.reset(new ResetPasswordRequest("reset-me", NEW_PASSWORD));
      pause.release().countDown();
      Outcome outcome = login.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

      // then: nothing usable is left behind. A surviving row here is not a stray record, it is a
      // thirty-day session on an account whose owner has just changed its password — exactly what
      // the sweep the reset performs is for, landing behind the snapshot that sweep was taken on.
      assertThat(liveSessions(userId))
          .as("a session minted from the old password outlived the reset")
          .isZero();
      // and: the login is refused in the words a wrong password gets. The caller did supply the
      // right password and it went stale under them, but a refusal that said so would be a
      // refusal distinguished by its cause.
      assertThat(outcome.refusal()).isEqualTo(refusalFor("not my password"));
      assertThat(outcome.refreshToken()).isNull();
    } finally {
      pause.release().countDown();
      pool.shutdownNow();
    }
  }

  @Test
  void should_mintNoSession_when_theResetIsMidSweepAsTheLoginGoesToWrite() throws Exception {
    // given: the other half of the same race — the login finishes verifying first, and the reset
    // has already swept and not yet committed when it goes to insert its token
    UUID userId = insertUser();
    seedResetToken(userId, "reset-me");

    // when: the reset's transaction is held open by the test rather than by luck, so the login
    // meets the real window and not one the scheduler happened to grant. meet() returns only
    // once the login really is blocked behind the reset, so the interleaving is established
    // before a single outcome is read rather than hoped for and asserted afterwards.
    try (StagedWindow<Void> reset =
        StagedWindow.open(
            transactions,
            jdbc,
            "the reset",
            () -> {
              passwordResetService.reset(new ResetPasswordRequest("reset-me", NEW_PASSWORD));
              return null;
            })) {
      Future<Outcome> login = reset.meet("the login", () -> attemptLogin(OLD_PASSWORD));
      reset.release();
      Outcome outcome = StagedWindow.await(login);

      // then: the sweep is one statement on one snapshot, so a token inserted behind it is
      // invisible to it and survives for its full thirty days
      assertThat(liveSessions(userId))
          .as("a session minted from the old password outlived the reset")
          .isZero();
      // and: refused in the words a wrong password gets, which is what constraint 16 turns on
      assertThat(outcome.refusal()).isEqualTo(refusalFor("not my password"));
      assertThat(outcome.refreshToken()).isNull();
    }
  }

  @Test
  void should_mintNoSession_when_theOwnerChangesThePasswordDuringTheVerification()
      throws Exception {
    // given: the second writer named in the defect. PUT /users/me/password sweeps under the same
    // lock as recovery, so it inherits the same window and needs the same proof.
    UUID userId = insertUser();
    String access = AccessTokens.forStoredUser(jdbc, jwtService, userId, EMAIL, Role.USER);
    Pause pause = armThePause();
    ExecutorService pool = Executors.newFixedThreadPool(1);

    try {
      // when
      Future<Outcome> login = pool.submit(() -> attemptLogin(OLD_PASSWORD));
      assertThat(pause.entered().await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
          .as("the login never reached the verification — the window was not staged")
          .isTrue();
      mockMvc.perform(changePassword(access)).andExpect(status().isNoContent());
      pause.release().countDown();
      Outcome outcome = login.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

      // then
      assertThat(liveSessions(userId))
          .as("a session minted from the old password outlived the change")
          .isZero();
      // and: the same refusal a wrong password gets — the writer changed, the wording must not
      assertThat(outcome.refusal()).isEqualTo(refusalFor("not my password"));
      assertThat(outcome.refreshToken()).isNull();
    } finally {
      pause.release().countDown();
      pool.shutdownNow();
    }
  }

  @Test
  void should_letTheOwnerIn_when_nothingChangesDuringTheVerification() throws Exception {
    // given: the control. The window is what makes the three tests above fail, so it has to be
    // shown that sitting in it is not itself what refuses them — a fix that turned every slow
    // login away would satisfy them all and lock the user base out.
    UUID userId = insertUser();
    Pause pause = armThePause();
    ExecutorService pool = Executors.newFixedThreadPool(1);

    try {
      // when: parked in the same window, for as long, with nobody touching the account
      Future<Outcome> login = pool.submit(() -> attemptLogin(OLD_PASSWORD));
      assertThat(pause.entered().await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
          .as("the login never reached the verification — the window was not staged")
          .isTrue();
      pause.release().countDown();
      Outcome outcome = login.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

      // then
      assertThat(outcome.refreshToken()).isNotNull();
      assertThat(liveSessions(userId)).isOne();
    } finally {
      pause.release().countDown();
      pool.shutdownNow();
    }
  }

  /** What a login did: the token it minted, or the words it was turned away with. Never both. */
  private record Outcome(String refreshToken, String refusal) {}

  /**
   * The two latches that hold one verification open: entered by the login, released by the test.
   */
  private record Pause(CountDownLatch entered, CountDownLatch release) {}

  /**
   * Arms the pause. The next credential verification — and only the next, so the reset's own
   * hashing and any later login run at full speed — is held inside {@code matches} until {@link
   * Pause#release} is counted down.
   */
  private Pause armThePause() {
    Pause pause = new Pause(new CountDownLatch(1), new CountDownLatch(1));
    PAUSE.set(pause);
    return pause;
  }

  /** Runs a login through the service, recording which way it went rather than throwing. */
  private Outcome attemptLogin(String password) {
    try {
      return new Outcome(
          authService.login(new LoginRequest(EMAIL, password), "racer").refreshToken(), null);
    } catch (UnauthenticatedException refused) {
      return new Outcome(null, refused.getMessage());
    }
  }

  /** The message a plainly wrong password earns, which every other refusal has to match. */
  private String refusalFor(String password) {
    Outcome outcome = attemptLogin(password);
    assertThat(outcome.refusal()).as("expected %s to be refused", password).isNotNull();
    return outcome.refusal();
  }

  private static void awaitQuietly(CountDownLatch latch, String message) {
    try {
      if (!latch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
        throw new IllegalStateException(message);
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }

  private MockHttpServletRequestBuilder changePassword(String accessToken) {
    return put("/api/v1/users/me/password")
        .header("Authorization", "Bearer " + accessToken)
        .contentType(MediaType.APPLICATION_JSON)
        .content(
            "{\"currentPassword\":\""
                + OLD_PASSWORD
                + "\",\"newPassword\":\""
                + NEW_PASSWORD
                + "\"}");
  }

  private UUID insertUser() {
    UUID id = UuidV7.generate();
    jdbc.update(
        "INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?::citext, ?, ?)",
        id,
        EMAIL,
        passwordEncoder.encode(OLD_PASSWORD),
        "Racing");
    return id;
  }

  /**
   * The expiry is computed by the database rather than from {@code Instant.now()}: constraint 9 is
   * unqualified, and it binds test sources too.
   */
  private void seedResetToken(UUID userId, String raw) {
    jdbc.update(
        "INSERT INTO password_reset_tokens (id, user_id, token_hash, expires_at)"
            + " VALUES (?, ?, ?, now() + interval '30 minutes')",
        UuidV7.generate(),
        userId,
        TokenHasher.sha256Hex(raw));
  }

  /** Sessions on this account that a client could still rotate: not revoked, not expired. */
  private long liveSessions(UUID userId) {
    return count(
        "SELECT count(*) FROM refresh_tokens"
            + " WHERE user_id = ? AND revoked_at IS NULL AND expires_at > now()",
        userId);
  }

  private long count(String sql, Object... args) {
    Long count = jdbc.queryForObject(sql, Long.class, args);
    return count == null ? 0 : count;
  }
}
