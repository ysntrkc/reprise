package com.reprise.user;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;

/**
 * Keeps {@code users.credentials_changed_at} in memory so that checking an access token against it
 * costs no database read, and drops the entry when the row it came from changes or goes away.
 *
 * <p>A stale entry here is not a slow request — it readmits a token a password change was supposed
 * to have ended — so the ordering below is the whole of the design:
 *
 * <ul>
 *   <li><b>A stamp read before an eviction is never installed after it — and the read itself holds
 *       no lock.</b> Those are two requirements, and satisfying the first with {@code get(key,
 *       loader)} cost the second. The read ran inside Caffeine's per-key computation, which is a
 *       {@code ConcurrentHashMap.compute}, which is a {@code synchronized} bin: correct, because
 *       {@code invalidate(key)} contends for the same monitor and so cannot slip between a reader's
 *       read and its install — and unaffordable, because <em>this is Java 21 with virtual threads
 *       enabled</em>. JEP 491 is not in this runtime, so a virtual thread that blocks in a monitor
 *       pins its carrier, and the block here is a JDBC round trip. Measured with {@code
 *       -Djdk.virtualThreadScheduler.parallelism=2}, the shape of the VPS this deploys to: an
 *       unrelated virtual thread was not scheduled for 1798 ms. The cost was never one reader's
 *       request, it was every request on the instance, and the eviction side pinned symmetrically —
 *       {@code invalidate} waiting on the same monitor from the committing thread, which is still
 *       holding its JDBC connection, measured at 249–251 ms against a 300 ms loader.
 *       <p>So the read moved out and the first requirement is kept by a different mechanism. {@link
 *       #evictions} counts every eviction this class has performed. A reader samples it
 *       <em>before</em> its read, and installs only if the count has not moved — and it tests that
 *       inside {@code asMap().compute}, which is the same per-key monitor {@code invalidate} takes,
 *       so the test and the install cannot be separated. Every writer increments the counter
 *       <em>before</em> it invalidates. Those two orderings are the whole proof: if the
 *       invalidation reaches the monitor before the install, the increment reached the counter
 *       before that, so the install sees a moved count and declines; if it reaches the monitor
 *       after, it removes what was installed. There is no third case, and neither side blocks on
 *       anything but memory. Pinned by {@code
 *       should_discardTheStampItRead_when_anEvictionArrivedWhileTheReadWasInFlight} and {@code
 *       should_evictWithoutWaitingForTheReadInFlight_when_aChangeCommitsMidRead} — the property and
 *       its cost, one test each, both watched failing.
 *       <p>Two residual costs, neither hidden. The counter is <em>global</em>, not per account, so
 *       any account's password change makes every read in flight anywhere decline to install and
 *       re-read next time; at single-digit user counts that is a handful of primary-key SELECTs a
 *       year, and a per-key counter would be per-key state to bound and expire in exactly the way
 *       this cache already is. And concurrent misses on one account no longer collapse into one
 *       load the way {@code get(key, loader)} collapsed them, so a burst of parallel requests for a
 *       cold account issues a SELECT each until one of them installs.
 *   <li><b>The eviction runs after the transaction has committed, never inside it.</b> Evicting
 *       inside would let a concurrent request reload the pre-commit row and install it
 *       <em>after</em> the eviction, leaving the cache stale with nothing left to remove it. It is
 *       registered twice over: at {@code afterCommit}, the earliest safe moment, and again at
 *       {@code afterCompletion}, which also covers a rollback. Neither is redundant, and each has
 *       tests that fail without it. Registering in the {@code afterCommit} round is what puts the
 *       eviction ahead of every {@code @TransactionalEventListener(AFTER_COMMIT)}
 *       <em>unconditionally</em> rather than by {@code @Order} — the next paragraph is why, and
 *       {@code PasswordResetMailer} is such a listener already; it also means no slow hand-written
 *       {@code afterCommit} callback can hold the eviction up, since {@code afterCompletion} is
 *       reached only once <em>every</em> callback in that round has run, and there is no such
 *       callback in this application today. Registering at {@code afterCompletion} covers what the
 *       commit round cannot reach: a rollback runs no other round, so the entry goes there too, at
 *       the cost of one wasted read. An earlier version of this paragraph justified the {@code
 *       afterCommit} half by a slow {@code AFTER_COMMIT} mail dispatch delaying it; that listener
 *       is dispatched from the {@code afterCompletion} round and never could.
 *       <p>The synchronization is also ordered {@code HIGHEST_PRECEDENCE}, and it is worth being
 *       exact about what that buys, because the obvious story is the wrong one. It is <em>not</em>
 *       what puts the eviction ahead of an {@code @TransactionalEventListener(AFTER_COMMIT)} — the
 *       house style for after-commit work, and the shape the recovery mail dispatch will take.
 *       Those never run in the {@code afterCommit} round at all: spring-tx's {@code
 *       PlatformSynchronization} overrides only {@code beforeCommit} and {@code afterCompletion},
 *       and dispatches the {@code AFTER_COMMIT} phase from inside {@code afterCompletion} once the
 *       status is committed. Evicting in the {@code afterCommit} round therefore already precedes
 *       every one of them, whatever {@code @Order} they carry and whenever their event was
 *       published. Checked against the bytecode of spring-tx 6.2.7; the first version of this
 *       paragraph reasoned about the framework instead, and was wrong.
 *       <p>What the ordering does buy is narrower, real, and has a test each. A hand-written {@code
 *       TransactionSynchronization} that overrides {@code afterCommit()} and registers before the
 *       stamp <em>is</em> in this round, and unordered would sort ahead of the eviction and read
 *       the retired value; there is none in this application. And {@code
 *       TransactionSynchronizationUtils.invokeAfterCommit} is a bare loop with no exception
 *       handling, so a callback that throws skips every callback after it — unordered, the eviction
 *       was among those that could be skipped, leaving the retired stamp standing until {@code
 *       afterCompletion}. One residual, since the claim is the point: ties break by registration
 *       order, so a hand-rolled synchronization that also claims the highest precedence
 *       <em>and</em> registers first still wins, and nothing beats {@code Integer.MIN_VALUE}
 *       registered earlier.
 *   <li><b>An absent row is not cached.</b> A read that finds no row installs nothing at all, so an
 *       account created between two requests is seen at once rather than after the entry expires.
 * </ul>
 *
 * <p>Three things this does not survive, named rather than hidden.
 *
 * <ol>
 *   <li>A crash between the commit and the eviction takes the cache with it, which is safe — the
 *       next start reads from the row.
 *   <li>A <em>second application instance</em> is not safe: nothing carries one instance's eviction
 *       to another, so its cache would answer with the old stamp until the entry expires. The
 *       deployment is a single container by design (Requirements 4.1), the same premise {@code
 *       AuthRateLimiter} rests on; if that ever stops being true, {@link #MAX_STALENESS} becomes
 *       the guarantee rather than a backstop and the invalidation has to become a shared channel.
 *   <li>A <em>deleter of the row</em> is the third. Nothing here can observe a {@code DELETE}: the
 *       row simply stops existing, and an entry loaded before it went is indistinguishable from a
 *       live account. If the caller skips {@link #forget(UUID)}, the filter <b>authenticates a
 *       token whose account is gone</b> and leaves each endpoint to discover that for itself.
 *       {@code UserService} does, and answers the ordinary 401; it used to answer 404, which is no
 *       longer the symptom to look for. {@code AccountPurgeService.purgeDueUser} calls {@link
 *       #forget(UUID)} in the delete transaction. This remains opt-in and cannot be made otherwise:
 *       a bulk {@code DELETE FROM users} emits no JPA event and takes no Java code path this class
 *       could hook. {@link #MAX_STALENESS} is the bound if it is forgotten.
 * </ol>
 */
@Component
class CachingCredentialsChangeTracker
    implements CredentialsChangedAtReader, CredentialsChangeRecorder {

  /**
   * The bound on every case the eviction above cannot reach: a second instance, a bulk {@code
   * DELETE} that never called {@link #forget(UUID)}, a future writer of the column that goes round
   * this class. Not a belt-and-braces number — for those cases it <em>is</em> how long a retired
   * access token stays usable — so it is asserted rather than trusted, which is why the cache reads
   * an injectable {@link Ticker}. A minute is far longer than the burst of requests one screen
   * makes and far shorter than the fifteen minutes an unchecked access token used to be worth.
   */
  private static final Duration MAX_STALENESS = Duration.ofMinutes(1);

  /**
   * The key space is accounts this deployment has signed a token for, so it is not attacker-sized —
   * unlike {@code AuthRateLimiter}'s, whose keys come off the wire. The bound is kept anyway, and
   * generous: past it Caffeine evicts, and an evicted key costs one read.
   */
  private static final int MAX_TRACKED_ACCOUNTS = 10_000;

  /**
   * How many entries this class has dropped, over the whole cache rather than per account. It is
   * the sequence number that lets a read happen outside the cache's lock without reopening the
   * stale-install race: sampled before a read, re-read inside the install, and always incremented
   * <em>before</em> the {@code invalidate} it belongs to. Global on purpose — a per-account counter
   * would be a second map to bound and expire, and the one thing it would buy is not re-reading an
   * unrelated account after somebody else's password change.
   */
  private final AtomicLong evictions = new AtomicLong();

  private final UserRepository userRepository;
  private final Cache<UUID, Instant> stamps;

  @Autowired
  CachingCredentialsChangeTracker(UserRepository userRepository) {
    this(userRepository, Ticker.systemTicker());
  }

  /**
   * Takes the ticker so {@link #MAX_STALENESS} can be asserted without sleeping for a minute. The
   * production ticker stays {@code System.nanoTime()} rather than becoming the injected {@code
   * Clock}: a wall clock stepped backwards by NTP would <em>extend</em> the one bound that stands
   * behind a deleted account, and monotonicity is worth more there than having a single time
   * source. Two constructors rather than one, so the annotation says which Spring uses.
   */
  CachingCredentialsChangeTracker(UserRepository userRepository, Ticker ticker) {
    this.userRepository = userRepository;
    this.stamps =
        Caffeine.newBuilder()
            .maximumSize(MAX_TRACKED_ACCOUNTS)
            .expireAfterWrite(MAX_STALENESS)
            .ticker(ticker)
            .build();
  }

  @Override
  public Optional<Instant> forUser(UUID userId) {
    Instant cached = stamps.getIfPresent(userId);
    if (cached != null) {
      return Optional.of(cached);
    }
    // Sampled before the read, not after: the whole question this answers is whether an eviction
    // arrived while the read was out.
    long before = evictions.get();
    Instant fromTheRow = read(userId);
    if (fromTheRow != null) {
      stamps.asMap().compute(userId, (key, current) -> cacheable(current, fromTheRow, before));
    }
    // The value read is returned whether or not it was cached. A read that declined to install
    // still read committed state under READ COMMITTED, and refusing to answer would turn an
    // unrelated account's password change into a failed request.
    return Optional.ofNullable(fromTheRow);
  }

  /**
   * Runs inside {@code compute}, so it holds the same per-key monitor {@code invalidate} takes —
   * which is what makes the counter test and the install one indivisible step. Returning null
   * installs nothing.
   */
  private Instant cacheable(Instant current, Instant fromTheRow, long before) {
    if (current != null) {
      // Another reader got there first. Its value was loaded after the same eviction as this one,
      // so the two agree; keeping the incumbent leaves its expiry where it was set.
      return current;
    }
    return evictions.get() == before ? fromTheRow : null;
  }

  @Override
  public void recordChange(User user, Instant at) {
    // Truncated to what PostgreSQL stores. A Clock can carry nanoseconds; the column cannot, so
    // an untruncated stamp is one value in a token minted by this transaction and another in the
    // row it round-trips through — and the token would be refused by the check it was stamped
    // for. Truncating here rather than at each caller is why this method takes the entity.
    user.setCredentialsChangedAt(at.truncatedTo(ChronoUnit.MICROS));
    evictWhenTheTransactionEnds(user.getId());
  }

  @Override
  public void forget(UUID userId) {
    evictWhenTheTransactionEnds(userId);
  }

  /** Null rather than empty, because {@link #forUser} treats it as "install nothing". */
  private Instant read(UUID userId) {
    return userRepository.findCredentialsChangedAtById(userId).orElse(null);
  }

  /**
   * The counter first, then the entry, and never the other way round. A reader that samples the
   * counter, reads, and then finds the monitor free must see the increment; if it does not, it is
   * because {@code invalidate} has not reached the monitor yet, and it will remove what the reader
   * installs.
   *
   * <p><b>No test catches these two lines being swapped</b>, and saying so is the point: the
   * interleaving that a swap breaks needs the writer parked <em>between</em> them, and there is no
   * seam to park it at. What can be done instead is done — they are the whole of one private method
   * that nothing else calls, so the swap is an edit to this javadoc's own body rather than a line
   * moved in a longer one.
   */
  private void evict(UUID userId) {
    evictions.incrementAndGet();
    stamps.invalidate(userId);
  }

  private void evictWhenTheTransactionEnds(UUID userId) {
    if (!TransactionSynchronizationManager.isSynchronizationActive()) {
      // Loud, at the first call. Without a transaction there is no commit to hang the eviction
      // on, so the write would reach the row while this cache went on answering from before it —
      // a password change that ends no sessions, or a purged account that can still sign in, and
      // nothing to see. Evicting immediately instead would be worse than useless: a concurrent
      // request would reload the row as it still stands and reinstall exactly what was dropped.
      throw new IllegalStateException(
          "CredentialsChangeRecorder must be called inside a transaction: the cached stamp is"
              + " dropped when that transaction commits, and there is nothing to drop it after");
    }
    TransactionSynchronizationManager.registerSynchronization(
        new TransactionSynchronization() {
          /**
           * First, not last, among the callbacks that are in this round — which does not include
           * {@code @TransactionalEventListener(AFTER_COMMIT)}, for the reason the class javadoc
           * gives. Spring sorts by {@link Ordered} and {@code TransactionSynchronization} defaults
           * to {@code LOWEST_PRECEDENCE}, so unordered this would run after any hand-written
           * synchronization registered before the stamp, and would be skipped altogether by one
           * that threw. Nothing weighs against evicting early once the commit is done: a callback
           * that reloads the entry reloads committed state.
           */
          @Override
          public int getOrder() {
            return Ordered.HIGHEST_PRECEDENCE;
          }

          @Override
          public void afterCommit() {
            evict(userId);
          }

          @Override
          public void afterCompletion(int status) {
            evict(userId);
          }
        });
  }
}
