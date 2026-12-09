package com.reprise.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import com.reprise.exception.RateLimitedException;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

class AuthRateLimiterTest {

  private static final Instant NOW = Instant.parse("2026-08-11T09:00:00Z");

  /** Bound by AuthProperties; nothing in this class reads it. */
  private static final String RESET_URL = "https://app.reprise.io/reset-password";

  private static final int RACERS = 16;
  private static final int ROUNDS = 20;

  private static final String ACCOUNT = "ada@example.com";

  /**
   * Deliberately different from the client-address counter's five per fifteen minutes, so a test
   * that happens to be counting the wrong window fails rather than passing on a coincidence.
   */
  private static final int ACCOUNT_ATTEMPTS = 3;

  private static final Duration ACCOUNT_WINDOW = Duration.ofMinutes(30);

  /** Distinct again, for the same reason the account budget is. */
  private static final int PASSWORD_CHANGE_ATTEMPTS = 2;

  private static final Duration PASSWORD_CHANGE_WINDOW = Duration.ofMinutes(10);

  /** A clock the test moves by hand — the window is minutes long and nothing may sleep. */
  private final AtomicReference<Instant> time = new AtomicReference<>(NOW);

  private AuthRateLimiter limiter() {
    AuthProperties properties =
        new AuthProperties(
            null,
            Duration.ofMinutes(30),
            RESET_URL,
            5,
            Duration.ofMinutes(15),
            ACCOUNT_ATTEMPTS,
            ACCOUNT_WINDOW,
            PASSWORD_CHANGE_ATTEMPTS,
            PASSWORD_CHANGE_WINDOW,
            Duration.ofDays(30),
            Duration.ofDays(7));
    Clock movable =
        new Clock() {
          @Override
          public ZoneOffset getZone() {
            return ZoneOffset.UTC;
          }

          @Override
          public Clock withZone(java.time.ZoneId zone) {
            return this;
          }

          @Override
          public Instant instant() {
            return time.get();
          }
        };
    return new AuthRateLimiter(properties, movable);
  }

  @Test
  void should_allowAttempts_when_underTheLimit() {
    // given
    AuthRateLimiter limiter = limiter();

    // when / then: the fifth attempt is still allowed; the limit is 5, not 4
    assertThatCode(
            () -> {
              for (int i = 0; i < 5; i++) {
                limiter.checkClient("203.0.113.7");
              }
            })
        .doesNotThrowAnyException();
  }

  @Test
  void should_refuseTheSixtyFirstCall_when_oauthTokenWindowIsSpent() {
    // Given
    AuthRateLimiter limiter = limiter();
    for (int i = 0; i < 60; i++) {
      limiter.checkOAuthToken("203.0.113.9");
    }

    // When / Then
    assertThatThrownBy(() -> limiter.checkOAuthToken("203.0.113.9"))
        .isInstanceOf(RateLimitedException.class);
    assertThatCode(() -> limiter.checkOAuthToken("203.0.113.10")).doesNotThrowAnyException();
  }

  @Test
  void should_rejectAttempt_when_theLimitIsExceeded() {
    // given
    AuthRateLimiter limiter = limiter();
    for (int i = 0; i < 5; i++) {
      limiter.checkClient("203.0.113.7");
    }

    // when / then
    assertThatThrownBy(() -> limiter.checkClient("203.0.113.7"))
        .isInstanceOf(RateLimitedException.class);
  }

  @Test
  void should_isolateCallers_when_differentAddressesAttempt() {
    // given: one attacker must not lock out everyone else
    AuthRateLimiter limiter = limiter();
    for (int i = 0; i < 6; i++) {
      try {
        limiter.checkClient("203.0.113.7");
      } catch (RateLimitedException ignored) {
        // expected on the sixth
      }
    }

    // when / then
    assertThatCode(() -> limiter.checkClient("198.51.100.4")).doesNotThrowAnyException();
  }

  @Test
  void should_allowAttemptsAgain_when_theWindowHasPassed() {
    // given
    AuthRateLimiter limiter = limiter();
    for (int i = 0; i < 5; i++) {
      limiter.checkClient("203.0.113.7");
    }

    // when: fifteen minutes and one second later
    time.set(NOW.plus(Duration.ofMinutes(15)).plusSeconds(1));

    // then
    assertThatCode(() -> limiter.checkClient("203.0.113.7")).doesNotThrowAnyException();
  }

  /**
   * The whole point of the class is that guessing costs something, and a credential-stuffing tool
   * sends its guesses in parallel by default. Read-then-write over the cache lets every thread that
   * reads the same count write the same successor, so the window admits roughly one extra attempt
   * per racing thread — the limit becomes 5 + concurrency rather than 5. Several rounds, because
   * one lost update is a probability, not a certainty.
   */
  @Test
  void should_admitExactlyTheLimit_when_attemptsArriveTogether() throws Exception {
    // given
    ExecutorService pool = Executors.newFixedThreadPool(RACERS);
    try {
      for (int round = 0; round < ROUNDS; round++) {
        AuthRateLimiter limiter = limiter();
        CyclicBarrier gate = new CyclicBarrier(RACERS);

        // when
        long admitted =
            pool
                .invokeAll(
                    IntStream.range(0, RACERS)
                        .mapToObj(i -> admits(gate, limiter, "203.0.113.7"))
                        .toList())
                .stream()
                .filter(AuthRateLimiterTest::result)
                .count();

        // then
        assertThat(admitted).as("round %d", round).isEqualTo(5);
      }
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void should_reportTheRemainingWindow_when_rejecting() {
    // given: five attempts at NOW, a sixth five minutes into the window
    AuthRateLimiter limiter = limiter();
    for (int i = 0; i < 5; i++) {
      limiter.checkClient("203.0.113.7");
    }
    time.set(NOW.plus(Duration.ofMinutes(5)));

    // when / then: ten minutes of the fifteen-minute window remain
    assertThatThrownBy(() -> limiter.checkClient("203.0.113.7"))
        .isInstanceOf(RateLimitedException.class)
        .extracting(e -> ((RateLimitedException) e).retryAfterSeconds())
        .isEqualTo(600L);
  }

  /**
   * {@code Retry-After} is an instruction, and a client that follows it must not be punished for
   * doing so. Truncating the remainder tells the caller to come back a fraction of a second before
   * the window closes, where the only thing waiting for them is a second 429 — and a client that
   * backs off exactly as told, is refused, and backs off again is indistinguishable from one that
   * ignored the header.
   */
  @Test
  void should_roundTheRemainingWindowUp_when_itIsNotAWholeNumberOfSeconds() {
    // given: five attempts at NOW, a sixth half a second into the fifteen-minute window
    AuthRateLimiter limiter = limiter();
    for (int i = 0; i < 5; i++) {
      limiter.checkClient("203.0.113.7");
    }
    time.set(NOW.plusMillis(500));

    // when / then: 899.5 seconds remain, so the honest answer is 900 and not 899
    assertThatThrownBy(() -> limiter.checkClient("203.0.113.7"))
        .isInstanceOf(RateLimitedException.class)
        .extracting(e -> ((RateLimitedException) e).retryAfterSeconds())
        .isEqualTo(900L);
  }

  /**
   * The counter the address window cannot be: IP diversity is cheap, so an attacker who spreads one
   * account's guesses over a botnet never fills a single per-address window. The submitted address
   * is the one thing every request in that attack has in common.
   */
  @Test
  void should_refuseTheAccount_when_theGuessesArriveFromADifferentClientEachTime() {
    // given: three attempts on one account, each from a client of its own
    AuthRateLimiter limiter = limiter();
    for (int i = 0; i < ACCOUNT_ATTEMPTS; i++) {
      limiter.checkClient("203.0.113." + i);
      limiter.checkAccount(ACCOUNT);
    }

    // when / then: the fourth client's own address window is untouched and it is still refused
    assertThatCode(() -> limiter.checkClient("203.0.113.9")).doesNotThrowAnyException();
    assertThatThrownBy(() -> limiter.checkAccount(ACCOUNT))
        .isInstanceOf(RateLimitedException.class);
  }

  @Test
  void should_countOneBudget_when_theSubmittedAddressDiffersOnlyInCase() {
    // given: users.email is citext, so these three are one account. A counter keyed on the raw
    // string hands an attacker a fresh budget per casing, which is no budget at all.
    AuthRateLimiter limiter = limiter();
    limiter.checkAccount("ada@example.com");
    limiter.checkAccount("Ada@Example.com");
    limiter.checkAccount("ADA@EXAMPLE.COM");

    // when / then
    assertThatThrownBy(() -> limiter.checkAccount(ACCOUNT))
        .isInstanceOf(RateLimitedException.class);
  }

  @Test
  void should_isolateAccounts_when_anotherAddressIsSubmitted() {
    // given: one account under attack must not lock the rest of the user base out
    AuthRateLimiter limiter = limiter();
    for (int i = 0; i < ACCOUNT_ATTEMPTS; i++) {
      limiter.checkAccount(ACCOUNT);
    }

    // when / then
    assertThatCode(() -> limiter.checkAccount("grace@example.com")).doesNotThrowAnyException();
  }

  @Test
  void should_leaveTheAddressBudgetAlone_when_theAccountBudgetIsSpent() {
    // given: two windows, counted apart. A client whose neighbour exhausted an account it also
    // uses must still be able to spend its own five.
    AuthRateLimiter limiter = limiter();
    for (int i = 0; i < ACCOUNT_ATTEMPTS; i++) {
      limiter.checkAccount(ACCOUNT);
    }
    assertThatThrownBy(() -> limiter.checkAccount(ACCOUNT))
        .isInstanceOf(RateLimitedException.class);

    // when / then
    assertThatCode(
            () -> {
              for (int i = 0; i < 5; i++) {
                limiter.checkClient("203.0.113.7");
              }
            })
        .doesNotThrowAnyException();
  }

  @Test
  void should_reportTheAccountWindow_when_refusingAnAccount() {
    // given: the account window is thirty minutes, not the address window's fifteen
    AuthRateLimiter limiter = limiter();
    for (int i = 0; i < ACCOUNT_ATTEMPTS; i++) {
      limiter.checkAccount(ACCOUNT);
    }

    // when / then
    assertThatThrownBy(() -> limiter.checkAccount(ACCOUNT))
        .isInstanceOf(RateLimitedException.class)
        .extracting(e -> ((RateLimitedException) e).retryAfterSeconds())
        .isEqualTo(ACCOUNT_WINDOW.toSeconds());
  }

  @Test
  void should_allowAttemptsAgain_when_theAccountWindowHasPassed() {
    // given
    AuthRateLimiter limiter = limiter();
    for (int i = 0; i < ACCOUNT_ATTEMPTS; i++) {
      limiter.checkAccount(ACCOUNT);
    }

    // when
    time.set(NOW.plus(ACCOUNT_WINDOW).plusSeconds(1));

    // then
    assertThatCode(() -> limiter.checkAccount(ACCOUNT)).doesNotThrowAnyException();
  }

  /**
   * {@code PUT /users/me/password} verifies the current password with the same deliberately
   * expensive hash login uses, and the caller is already authenticated — so the address is the
   * wrong bucket in both directions. Several people behind one office NAT would share a budget none
   * of them spent, and one caller rotating addresses would have no budget at all.
   */
  @Test
  void should_refuseTheCaller_when_theirOwnPasswordChangeBudgetIsSpent() {
    // given
    AuthRateLimiter limiter = limiter();
    UUID caller = UUID.randomUUID();
    for (int i = 0; i < PASSWORD_CHANGE_ATTEMPTS; i++) {
      limiter.checkUser(caller);
    }

    // when / then
    assertThatThrownBy(() -> limiter.checkUser(caller))
        .isInstanceOf(RateLimitedException.class)
        .extracting(e -> ((RateLimitedException) e).retryAfterSeconds())
        .isEqualTo(PASSWORD_CHANGE_WINDOW.toSeconds());
  }

  @Test
  void should_isolateCallers_when_anotherAccountChangesItsPassword() {
    // given: the whole point of keying on the account rather than the address
    AuthRateLimiter limiter = limiter();
    UUID noisy = UUID.randomUUID();
    for (int i = 0; i < PASSWORD_CHANGE_ATTEMPTS; i++) {
      limiter.checkUser(noisy);
    }
    assertThatThrownBy(() -> limiter.checkUser(noisy)).isInstanceOf(RateLimitedException.class);

    // when / then
    assertThatCode(() -> limiter.checkUser(UUID.randomUUID())).doesNotThrowAnyException();
  }

  /**
   * Requirements 4.4 puts rate-limit hits at WARN, and until now nothing logged one — credential
   * stuffing was absorbed in silence, five attempts at a time, with the only trace a 429 the
   * attacker read and nobody else did.
   *
   * <p>Once per window and not once per request: the request that trips the limit is by definition
   * the first of many, and a line per refusal turns an attack into a log flood that costs the
   * operator the disk the attacker could not.
   */
  @Test
  void should_warnOnce_when_oneWindowIsRefusedOverAndOver() {
    // given: a spent window, then twenty more attempts against it
    ListAppender<ILoggingEvent> recorded = recordWarnings();
    try {
      AuthRateLimiter limiter = limiter();
      for (int i = 0; i < 5; i++) {
        limiter.checkClient("203.0.113.7");
      }

      // when
      for (int i = 0; i < 20; i++) {
        assertThatThrownBy(() -> limiter.checkClient("203.0.113.7"))
            .isInstanceOf(RateLimitedException.class);
      }

      // then
      assertThat(warnings(recorded)).hasSize(1);
      assertThat(warnings(recorded).getFirst()).contains("203.0.113.7");
    } finally {
      stopRecording(recorded);
    }
  }

  @Test
  void should_warnAgain_when_aLaterWindowIsAlsoExhausted() {
    // given: a window refused, then left to expire
    ListAppender<ILoggingEvent> recorded = recordWarnings();
    try {
      AuthRateLimiter limiter = limiter();
      spendAndRefuse(limiter);
      time.set(NOW.plus(Duration.ofMinutes(15)).plusSeconds(1));

      // when: the caller comes back and does it again
      spendAndRefuse(limiter);

      // then: two windows, two lines. Once per window means the flood is bounded, not that the
      // second attack goes unrecorded.
      assertThat(warnings(recorded)).hasSize(2);
    } finally {
      stopRecording(recorded);
    }
  }

  @Test
  void should_nameNoAddressOrCredential_when_anAccountWindowIsRefused() {
    // given: Requirements 4.4 — "passwords, tokens and email addresses are never logged at any
    // level" — and constraint 17. The account counter is the one whose key is derived from an
    // address somebody typed, so it is the one whose line has to be checked for leaking it.
    ListAppender<ILoggingEvent> recorded = recordWarnings();
    try {
      AuthRateLimiter limiter = limiter();
      for (int i = 0; i < ACCOUNT_ATTEMPTS; i++) {
        limiter.checkAccount(ACCOUNT);
      }

      // when
      assertThatThrownBy(() -> limiter.checkAccount(ACCOUNT))
          .isInstanceOf(RateLimitedException.class);

      // then: the line exists, says which counter fired, and names nobody
      assertThat(warnings(recorded)).hasSize(1);
      assertThat(warnings(recorded).getFirst())
          .contains("account")
          .doesNotContain(ACCOUNT)
          .doesNotContain("ada")
          .doesNotContain("example.com");
    } finally {
      stopRecording(recorded);
    }
  }

  /**
   * The line has to be worth reading. "Some account is under attack" is not an alert an operator
   * can act on: they cannot tell one account hammered through four windows from four accounts
   * hammered once, and there is nowhere else to look it up — the counter is in memory and a refused
   * request never reaches a service, so no row anywhere records which address was guessed at.
   *
   * <p>A stable fragment of a digest restores that without putting an address in the log, which
   * Requirements 4.4 forbids outright.
   */
  @Test
  void should_correlateTheWindows_when_oneAccountIsRefusedInSeveralOfThem() {
    // given
    ListAppender<ILoggingEvent> recorded = recordWarnings();
    try {
      AuthRateLimiter limiter = limiter();

      // when: one account refused in two separate windows, and a second account in the later one
      spendAndRefuseAccount(limiter, ACCOUNT);
      time.set(NOW.plus(ACCOUNT_WINDOW).plusSeconds(1));
      spendAndRefuseAccount(limiter, ACCOUNT);
      spendAndRefuseAccount(limiter, "grace@example.com");

      // then: three lines, and they can be told apart and joined up
      List<String> lines = warnings(recorded);
      assertThat(lines).hasSize(3);
      assertThat(correlatorIn(lines.get(0))).matches("[0-9a-f]{8}");
      assertThat(correlatorIn(lines.get(1)))
          .as("the same account in a later window is the same correlator")
          .isEqualTo(correlatorIn(lines.get(0)));
      assertThat(correlatorIn(lines.get(2)))
          .as("a different account is a different correlator")
          .isNotEqualTo(correlatorIn(lines.get(0)));
      // and: still no address, in any of them
      assertThat(lines).noneMatch(line -> line.contains("example.com"));
    } finally {
      stopRecording(recorded);
    }
  }

  /** The subject the WARN names, between "for " and the colon that ends it. */
  private static String correlatorIn(String line) {
    Matcher matcher = Pattern.compile(" for (\\S+):").matcher(line);
    assertThat(matcher.find()).as("no subject in: %s", line).isTrue();
    return matcher.group(1);
  }

  private void spendAndRefuseAccount(AuthRateLimiter limiter, String email) {
    for (int i = 0; i < ACCOUNT_ATTEMPTS; i++) {
      limiter.checkAccount(email);
    }
    assertThatThrownBy(() -> limiter.checkAccount(email)).isInstanceOf(RateLimitedException.class);
  }

  private void spendAndRefuse(AuthRateLimiter limiter) {
    for (int i = 0; i < 5; i++) {
      limiter.checkClient("203.0.113.7");
    }
    assertThatThrownBy(() -> limiter.checkClient("203.0.113.7"))
        .isInstanceOf(RateLimitedException.class);
  }

  private static ListAppender<ILoggingEvent> recordWarnings() {
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    ((Logger) LoggerFactory.getLogger(AuthRateLimiter.class)).addAppender(appender);
    return appender;
  }

  private static void stopRecording(ListAppender<ILoggingEvent> appender) {
    ((Logger) LoggerFactory.getLogger(AuthRateLimiter.class)).detachAppender(appender);
    appender.stop();
  }

  private static List<String> warnings(ListAppender<ILoggingEvent> appender) {
    return appender.list.stream()
        .filter(event -> event.getLevel() == Level.WARN)
        .map(ILoggingEvent::getFormattedMessage)
        .toList();
  }

  private static Callable<Boolean> admits(
      CyclicBarrier gate, AuthRateLimiter limiter, String clientIp) {
    return () -> {
      gate.await(10, TimeUnit.SECONDS);
      try {
        limiter.checkClient(clientIp);
        return true;
      } catch (RateLimitedException refused) {
        return false;
      }
    };
  }

  private static boolean result(Future<Boolean> outcome) {
    try {
      return Boolean.TRUE.equals(outcome.get());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    } catch (ExecutionException e) {
      throw new IllegalStateException(e);
    }
  }

  @Test
  void should_refuseTheSixtyFirstCall_when_oauthAuthorizeWindowIsSpent() {
    // Given
    AuthRateLimiter limiter = limiter();
    for (int i = 0; i < 60; i++) {
      limiter.checkOAuthAuthorize("203.0.113.9");
    }

    // When / Then
    assertThatThrownBy(() -> limiter.checkOAuthAuthorize("203.0.113.9"))
        .isInstanceOf(RateLimitedException.class);
    assertThatCode(() -> limiter.checkOAuthAuthorize("203.0.113.10")).doesNotThrowAnyException();
    assertThatCode(() -> limiter.checkOAuthToken("203.0.113.9")).doesNotThrowAnyException();
  }

  @Test
  void should_refuseTheTwentyFirstEmailShare_when_sentWithinOneDay() {
    AuthRateLimiter limiter = limiter();
    UUID sharer = UUID.randomUUID();
    for (int i = 0; i < 20; i++) limiter.checkShareEmail(sharer);
    assertThatThrownBy(() -> limiter.checkShareEmail(sharer))
        .isInstanceOf(RateLimitedException.class);
  }

  @Test
  void should_keepEmailAndLinkBudgetsApart_when_oneIsSpent() {
    AuthRateLimiter limiter = limiter();
    UUID sharer = UUID.randomUUID();
    for (int i = 0; i < 20; i++) limiter.checkShareEmail(sharer);
    assertThatCode(() -> limiter.checkShareLink(sharer)).doesNotThrowAnyException();
  }

  @Test
  void should_notSpendTheLoginBudget_when_previewingShareLinks() {
    AuthRateLimiter limiter = limiter();
    for (int i = 0; i < 60; i++) limiter.checkShareToken("203.0.113.9");
    assertThatCode(() -> limiter.checkClient("203.0.113.9")).doesNotThrowAnyException();
    assertThatThrownBy(() -> limiter.checkShareToken("203.0.113.9"))
        .isInstanceOf(RateLimitedException.class);
  }
}
