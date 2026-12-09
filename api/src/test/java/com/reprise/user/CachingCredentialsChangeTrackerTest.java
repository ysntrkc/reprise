package com.reprise.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;

import com.reprise.common.util.UuidV7;

/**
 * The cache behind {@code users.credentials_changed_at}. A stale entry here is not a slow request:
 * it readmits an access token a password change was supposed to have ended, so what these tests pin
 * is <em>when</em> the entry is dropped rather than only that it is.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CachingCredentialsChangeTrackerTest {

  private static final Instant SET_AT = Instant.parse("2026-08-11T09:00:00.123456Z");
  private static final Instant CHANGED_AT = Instant.parse("2026-08-12T10:30:00.654321Z");

  /**
   * Generous by three orders of magnitude over what the staged interleavings below actually take,
   * because it is only ever reached when the thing under test has failed: a read that never
   * returns, or an eviction queued behind one.
   */
  private static final long TIMEOUT_SECONDS = 10;

  @Mock private UserRepository userRepository;

  private CachingCredentialsChangeTracker tracker;
  private User user;

  private final TickingClock clock = new TickingClock(SET_AT);

  /** Two, and exactly two: one carries the parked read, the other the eviction that meets it. */
  private ExecutorService pool;

  @BeforeEach
  void setUp() {
    tracker = new CachingCredentialsChangeTracker(userRepository, clock::nanos);
    pool = Executors.newFixedThreadPool(2);
    user = new User();
    user.setId(UuidV7.generate());
    user.setEmail("user@example.com");
    user.setCredentialsChangedAt(SET_AT);
    given(userRepository.findCredentialsChangedAtById(user.getId()))
        .willReturn(Optional.of(SET_AT));
  }

  @AfterEach
  void leaveNoSynchronizationBehind() {
    pool.shutdownNow();
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.clearSynchronization();
    }
  }

  @Test
  void should_readTheRowOnce_when_theSameAccountIsCheckedTwice() {
    // given / when: every authenticated request asks this question, so the common path must not
    // be a database read
    Optional<Instant> first = tracker.forUser(user.getId());
    Optional<Instant> second = tracker.forUser(user.getId());

    // then
    assertThat(first).contains(SET_AT);
    assertThat(second).contains(SET_AT);
    verify(userRepository, times(1)).findCredentialsChangedAtById(user.getId());
  }

  @Test
  void should_answerEmpty_when_theAccountHasNoRow() {
    // given: a token whose account has been purged
    UUID unknown = UuidV7.generate();
    given(userRepository.findCredentialsChangedAtById(unknown)).willReturn(Optional.empty());

    // when / then: empty is a refusal at the caller, never "unchanged"
    assertThat(tracker.forUser(unknown)).isEmpty();
  }

  @Test
  void should_readTheRowAgain_when_theAccountHadNoRowLastTime() {
    // given: an absence is not cached, so a row that appears afterwards is seen. Caching one
    // would make an account created between two requests unauthenticatable for the whole window.
    UUID id = UuidV7.generate();
    given(userRepository.findCredentialsChangedAtById(id)).willReturn(Optional.empty());
    tracker.forUser(id);
    given(userRepository.findCredentialsChangedAtById(id)).willReturn(Optional.of(SET_AT));

    // when / then
    assertThat(tracker.forUser(id)).contains(SET_AT);
  }

  @Test
  void should_dropTheCachedStamp_when_aChangeIsRecordedAndCommitted() {
    // given: the entry is warm, exactly as it would be for a caller who was using the account
    // right up to the moment they changed the password
    tracker.forUser(user.getId());
    given(userRepository.findCredentialsChangedAtById(user.getId()))
        .willReturn(Optional.of(CHANGED_AT));

    // when
    inTransaction(TransactionSynchronization.STATUS_COMMITTED);

    // then: the next request reads the new stamp, and every access token minted against the old
    // one stops matching
    assertThat(tracker.forUser(user.getId())).contains(CHANGED_AT);
  }

  @Test
  void should_discardTheStampItRead_when_anEvictionArrivedWhileTheReadWasInFlight()
      throws Exception {
    // given: a read of this account in flight, parked where the SELECT sits, holding the stamp
    // as it stood *before* the password change
    CountDownLatch reading = new CountDownLatch(1);
    CountDownLatch releaseTheRead = new CountDownLatch(1);
    parkTheRead(reading, releaseTheRead, SET_AT);
    Future<Optional<Instant>> inFlight = pool.submit(() -> tracker.forUser(user.getId()));
    assertThat(reading.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();

    // when: the change commits and evicts while that read is parked, and only afterwards does
    // the read come back with the value it took before the commit
    pool.submit(() -> inTransaction(TransactionSynchronization.STATUS_COMMITTED))
        .get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    releaseTheRead.countDown();
    inFlight.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

    // then: nothing that read before the eviction may be installed after it. Plain cache-aside
    // (getIfPresent -> read -> put) reinstalls the retired stamp here with nothing left to
    // remove it, and JwtService goes on admitting the access token the change ended, for the
    // whole of MAX_STALENESS.
    given(userRepository.findCredentialsChangedAtById(user.getId()))
        .willReturn(Optional.of(CHANGED_AT));
    assertThat(tracker.forUser(user.getId())).contains(CHANGED_AT);
  }

  @Test
  void should_evictWithoutWaitingForTheReadInFlight_when_aChangeCommitsMidRead() throws Exception {
    // given: the same parked read — a connection Hikari has not handed over yet, or the socket
    // wait of the SELECT itself
    CountDownLatch reading = new CountDownLatch(1);
    CountDownLatch releaseTheRead = new CountDownLatch(1);
    parkTheRead(reading, releaseTheRead, SET_AT);
    Future<Optional<Instant>> inFlight = pool.submit(() -> tracker.forUser(user.getId()));
    assertThat(reading.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();

    // when: the writing transaction commits while that read is still parked
    Future<?> eviction =
        pool.submit(() -> inTransaction(TransactionSynchronization.STATUS_COMMITTED));

    // then: the eviction does not queue behind the read. Running the read inside the cache's own
    // per-key computation put it inside a ConcurrentHashMap bin monitor, so this eviction — the
    // committing request's own thread, still holding its JDBC connection — waited for the whole
    // SELECT. On Java 21 a virtual thread blocked in a monitor pins its carrier, so that wait is
    // not this request's latency, it is every request on the instance.
    try {
      eviction.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    } catch (TimeoutException e) {
      throw new AssertionError("the eviction waited for a read that had not returned", e);
    } finally {
      releaseTheRead.countDown();
    }
    inFlight.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
  }

  @Test
  void should_keepTheCachedStampUntilTheTransactionCompletes_when_aChangeIsRecorded() {
    // given: the entry is warm and the change has been recorded but not committed
    tracker.forUser(user.getId());
    TransactionSynchronizationManager.initSynchronization();
    tracker.recordChange(user, CHANGED_AT);
    given(userRepository.findCredentialsChangedAtById(user.getId()))
        .willReturn(Optional.of(SET_AT));

    // when: a request arrives while the writing transaction is still open
    Optional<Instant> midFlight = tracker.forUser(user.getId());

    // then: the old value, which is also the committed one — evicting here instead would let
    // this very read reload the pre-commit row and reinstall it *after* the commit, leaving the
    // cache stale for the whole window with nothing left to evict it
    assertThat(midFlight).contains(SET_AT);
    verify(userRepository, times(1)).findCredentialsChangedAtById(user.getId());
  }

  @Test
  void should_dropTheCachedStamp_when_theRecordingTransactionRollsBack() {
    // given: a password change that failed after stamping — a constraint violation, a refusal
    // raised further down
    tracker.forUser(user.getId());

    // when
    inTransaction(TransactionSynchronization.STATUS_ROLLED_BACK);

    // then: the entry goes anyway. It costs one read of a row that did not change, and it means
    // the eviction never has to be right about whether the write survived.
    tracker.forUser(user.getId());
    verify(userRepository, times(2)).findCredentialsChangedAtById(user.getId());
  }

  @Test
  void should_stampTheAccountAtMicrosecondResolution_when_aChangeIsRecorded() {
    // given: a Clock can carry nanoseconds and PostgreSQL stores microseconds, so an untruncated
    // stamp is one value in the token and another in the row the moment it round-trips — and the
    // token minted by the very transaction that set it would be refused
    Instant withNanos = CHANGED_AT.plusNanos(789);
    TransactionSynchronizationManager.initSynchronization();

    // when
    tracker.recordChange(user, withNanos);

    // then
    assertThat(user.getCredentialsChangedAt()).isEqualTo(withNanos.truncatedTo(ChronoUnit.MICROS));
    assertThat(user.getCredentialsChangedAt()).isNotEqualTo(withNanos);
  }

  @Test
  void should_refuseToRecord_when_thereIsNoTransactionToEvictAfter() {
    // given / when / then: without a transaction there is no completion to hang the eviction on,
    // so the stamp would reach the row while the cache kept answering with the old one. Loud, at
    // the first call, rather than a silent no-op of the kind lockFamily's javadoc warns about.
    assertThatThrownBy(() -> tracker.recordChange(user, CHANGED_AT))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("transaction");
  }

  @Test
  void should_dropTheCachedStamp_when_theAccountIsForgottenAndTheTransactionCommits() {
    // given: a warm entry for an account a purge is about to remove. Nothing in the cache can
    // see a DELETE — the row simply stops existing — so a purge that did not say so would leave
    // this entry standing and the account's access token admitted until it expired.
    tracker.forUser(user.getId());
    given(userRepository.findCredentialsChangedAtById(user.getId())).willReturn(Optional.empty());

    // when
    TransactionSynchronizationManager.initSynchronization();
    try {
      tracker.forget(user.getId());
      TransactionSynchronizationUtils.triggerAfterCompletion(
          TransactionSynchronization.STATUS_COMMITTED);
    } finally {
      TransactionSynchronizationManager.clearSynchronization();
    }

    // then: no row, so no stamp, so the token that named this account is refused
    assertThat(tracker.forUser(user.getId())).isEmpty();
  }

  @Test
  void should_refuseToForget_when_thereIsNoTransactionToEvictAfter() {
    // given / when / then: the same reason recordChange refuses. An eviction before the DELETE
    // commits is worse than none — a concurrent request reloads the row that is still there.
    assertThatThrownBy(() -> tracker.forget(user.getId()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("transaction");
  }

  @Test
  void should_dropTheCachedStampAtCommit_when_laterAfterCommitCallbacksAreSlow() {
    // given: afterCompletion is reached only once every afterCommit callback has run, so an
    // eviction registered only there waits for whatever else that round holds. Not an
    // @TransactionalEventListener(AFTER_COMMIT) doing the slow work — PasswordResetMailer is one
    // and those are dispatched from the afterCompletion round, which is precisely why evicting
    // here precedes them whatever @Order they carry.
    tracker.forUser(user.getId());
    given(userRepository.findCredentialsChangedAtById(user.getId()))
        .willReturn(Optional.of(CHANGED_AT));

    // when: the commit has happened and nothing else has run yet
    TransactionSynchronizationManager.initSynchronization();
    try {
      tracker.recordChange(user, CHANGED_AT);
      TransactionSynchronizationUtils.triggerAfterCommit();

      // then: already gone, before any other listener gets a turn. Safe at this point precisely
      // because the commit is done: a reader that repopulates now reads the new value.
      assertThat(tracker.forUser(user.getId())).contains(CHANGED_AT);
    } finally {
      TransactionSynchronizationManager.clearSynchronization();
    }
  }

  @Test
  void should_dropTheCachedStampBeforeAnyOtherCallback_when_oneWasRegisteredFirst() {
    // given: a warm entry, and a hand-written synchronization that overrides afterCommit() and is
    // registered before the stamp is taken. Deliberately not an @TransactionalEventListener, which
    // is what the first version of this test claimed to be imitating: those are dispatched from
    // the afterCompletion round and were never in this race. Spring sorts synchronizations by
    // Ordered and TransactionSynchronization defaults to LOWEST_PRECEDENCE, so without an explicit
    // order the eviction runs last among the callbacks that *are* in it, and this one reads the
    // retired stamp.
    tracker.forUser(user.getId());
    TransactionSynchronizationManager.initSynchronization();
    try {
      AtomicReference<Optional<Instant>> seenByTheOtherCallback = new AtomicReference<>();
      TransactionSynchronizationManager.registerSynchronization(
          new TransactionSynchronization() {
            @Override
            public void afterCommit() {
              seenByTheOtherCallback.set(tracker.forUser(user.getId()));
            }
          });
      tracker.recordChange(user, CHANGED_AT);
      given(userRepository.findCredentialsChangedAtById(user.getId()))
          .willReturn(Optional.of(CHANGED_AT));

      // when
      TransactionSynchronizationUtils.triggerAfterCommit();

      // then: it read the committed value, because the eviction had already run
      assertThat(seenByTheOtherCallback.get()).contains(CHANGED_AT);
    } finally {
      TransactionSynchronizationManager.clearSynchronization();
    }
  }

  @Test
  void should_dropTheCachedStamp_when_anEarlierCallbackThrowsOutOfTheCommitRound() {
    // given: TransactionSynchronizationUtils.invokeAfterCommit is a bare loop over the sorted
    // synchronizations with no exception handling — checked against the bytecode of spring-tx
    // 6.2.7, not assumed — so a callback that throws skips every one after it. Unordered, the
    // eviction was among those that could be skipped, and the retired stamp would then stand
    // until afterCompletion. Registered before the stamp, so an unordered eviction would sort
    // after it — this is the second of the two things the ordering actually buys.
    tracker.forUser(user.getId());
    TransactionSynchronizationManager.initSynchronization();
    try {
      TransactionSynchronizationManager.registerSynchronization(
          new TransactionSynchronization() {
            @Override
            public void afterCommit() {
              throw new IllegalStateException("a listener failed after the commit");
            }
          });
      tracker.recordChange(user, CHANGED_AT);
      given(userRepository.findCredentialsChangedAtById(user.getId()))
          .willReturn(Optional.of(CHANGED_AT));

      // when
      assertThatThrownBy(TransactionSynchronizationUtils::triggerAfterCommit)
          .isInstanceOf(IllegalStateException.class);

      // then: the eviction had already run, because it runs first
      assertThat(tracker.forUser(user.getId())).contains(CHANGED_AT);
    } finally {
      TransactionSynchronizationManager.clearSynchronization();
    }
  }

  @Test
  void should_dropTheCachedStamp_when_theBackstopWindowHasPassed() {
    // given: the backstop for the cases the eviction cannot reach — a second instance, a bulk
    // DELETE that never called forget. It is the actual bound on those, so it is asserted rather
    // than trusted: without it a stale entry would stand until the process restarted.
    tracker.forUser(user.getId());
    given(userRepository.findCredentialsChangedAtById(user.getId()))
        .willReturn(Optional.of(CHANGED_AT));

    // when: exactly the window later, with no eviction of any kind. Exactly, not a second past:
    // a bracket of (59s, 61s] would leave the constant free to drift within it unnoticed.
    clock.advance(Duration.ofMinutes(1));

    // then
    assertThat(tracker.forUser(user.getId())).contains(CHANGED_AT);
  }

  @Test
  void should_keepTheCachedStamp_when_theBackstopWindowHasNotPassed() {
    // given: the other side of the boundary — otherwise a cache that expired everything at once
    // would satisfy the test above and cost a read per request
    tracker.forUser(user.getId());

    // when: one nanosecond short of it
    clock.advance(Duration.ofMinutes(1).minusNanos(1));
    tracker.forUser(user.getId());

    // then
    verify(userRepository, times(1)).findCredentialsChangedAtById(user.getId());
  }

  /**
   * A clock a test can move. Caffeine's expiry reads a nanosecond ticker, and the production ticker
   * is {@code System.nanoTime()}, which nothing can advance — so the bound would otherwise be
   * assertable only by sleeping a minute.
   */
  private static final class TickingClock {

    private Instant now;

    private TickingClock(Instant start) {
      this.now = start;
    }

    private void advance(Duration by) {
      now = now.plus(by);
    }

    private long nanos() {
      return now.getEpochSecond() * 1_000_000_000L + now.getNano();
    }
  }

  /**
   * Stubs the repository read so that it announces itself and then blocks until the test lets it
   * go. This is the only way to hold the window open deterministically: the two tests above are
   * about what happens <em>during</em> a read, and a read that is over before the eviction arrives
   * proves nothing.
   */
  private void parkTheRead(CountDownLatch reading, CountDownLatch release, Instant answer) {
    given(userRepository.findCredentialsChangedAtById(user.getId()))
        .willAnswer(
            invocation -> {
              reading.countDown();
              assertThat(release.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
                  .as("the parked read was never released")
                  .isTrue();
              return Optional.of(answer);
            });
  }

  private void inTransaction(int completionStatus) {
    TransactionSynchronizationManager.initSynchronization();
    try {
      tracker.recordChange(user, CHANGED_AT);
      TransactionSynchronizationUtils.triggerAfterCompletion(completionStatus);
    } finally {
      TransactionSynchronizationManager.clearSynchronization();
    }
  }
}
