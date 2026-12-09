package com.reprise.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

/**
 * One fixed window over one key space: the mechanism {@link AuthRateLimiter} builds its counters
 * out of. Each instance owns its cache, so counters can carry different limits and no key of one
 * can collide with a key of another.
 *
 * <p>The split from {@code AuthRateLimiter} is policy from mechanism. What is counted, what it is
 * keyed on, what a budget costs an attacker and what the ceiling buys are arguments about
 * adversaries and live there; how a window is advanced atomically and when it reopens is arithmetic
 * and lives here. Nothing in this file knows what an account or a client address is.
 *
 * <p>It refuses by <em>returning</em> a {@link Refusal} rather than throwing or logging. The caller
 * owns both: the exception is an HTTP concern, and the warning has to be emitted under {@code
 * AuthRateLimiter}'s logger — that is the name an operator filters on, and it should not change
 * because the code behind it was rearranged.
 *
 * <p>Package-private and unexported. Nothing outside {@code com.reprise.security} constructs one.
 *
 * @see AuthRateLimiter
 */
final class FixedWindowCounter {

  /** Added to a remainder before truncation, which turns {@code toSeconds()} into a ceiling. */
  private static final long ALMOST_A_SECOND = 999_999_999L;

  private final String name;
  private final Cache<String, Window> windows;
  private final int maxAttempts;
  private final Duration window;
  private final Clock clock;

  /**
   * @param name what this counter counts, as it appears in a warning
   * @param maximumKeys the cache bound. Supplied rather than chosen here because the number is a
   *     judgement about attackers, and it is argued where the other such judgements are — see
   *     {@code AuthRateLimiter.MAX_TRACKED_KEYS}.
   */
  FixedWindowCounter(String name, int maxAttempts, Duration window, int maximumKeys, Clock clock) {
    this.name = name;
    this.maxAttempts = maxAttempts;
    this.window = window;
    this.clock = clock;
    this.windows = Caffeine.newBuilder().maximumSize(maximumKeys).expireAfterWrite(window).build();
  }

  /**
   * Counts one attempt against this key. Empty when it is admitted.
   *
   * <p>{@code compute} rather than a read followed by a write: Caffeine performs the function
   * atomically for the key, and a credential-stuffing tool sends its guesses in parallel. Reading
   * the count and writing its successor as two steps lets every racing request read the same count
   * and write the same successor, so the window admits one extra attempt per thread — a limit of
   * five becomes five plus however many connections the attacker opened. Proved by {@code
   * AuthRateLimiterTest.should_admitExactlyTheLimit_when_attemptsArriveTogether}.
   *
   * <p>The refusal is decided inside the function and acted on outside it, rather than thrown from
   * within. Throwing out of {@code compute} leaves the mapping untouched, which was exactly right
   * while there was nothing to remember about a refusal — but the window has to record that it has
   * already been warned about, or a flood becomes one log line per request. It still neither
   * extends the window nor counts towards it: {@code startedAt} and {@code count} are carried over
   * unchanged and only the flag is set. Deciding rather than acting inside the function also keeps
   * an appender off the per-key lock every racing request is serialising on.
   */
  Optional<Refusal> count(String key) {
    Instant now = clock.instant();
    AtomicBoolean firstRefusal = new AtomicBoolean();
    Window updated = windows.asMap().compute(key, (ignored, w) -> next(w, now, firstRefusal));
    if (!updated.refusing()) {
      return Optional.empty();
    }
    Duration remaining = window.minus(Duration.between(updated.startedAt(), now));
    return Optional.of(new Refusal(retryAfterSeconds(remaining), firstRefusal.get()));
  }

  String name() {
    return name;
  }

  int maxAttempts() {
    return maxAttempts;
  }

  Duration window() {
    return window;
  }

  private Window next(Window current, Instant now, AtomicBoolean firstRefusal) {
    if (current == null || !current.covers(now, window)) {
      return new Window(now, 1, false);
    }
    if (current.count() < maxAttempts) {
      return new Window(current.startedAt(), current.count() + 1, false);
    }
    firstRefusal.set(!current.refusing());
    return current.refusing() ? current : new Window(current.startedAt(), current.count(), true);
  }

  /**
   * Rounded <em>up</em>, and never below one. {@code Duration.toSeconds()} truncates towards zero,
   * so a window with 899.5 seconds left would tell the caller to wait 899 — and a client that obeys
   * the header wakes a fraction of a second early, meets a second 429, and looks exactly like one
   * that ignored it. Rounding up costs at most one extra second of waiting and makes the header
   * mean what it says: after this many seconds, the window really is open.
   */
  private static long retryAfterSeconds(Duration remaining) {
    return Math.max(1, remaining.plusNanos(ALMOST_A_SECOND).toSeconds());
  }

  /**
   * A refused attempt. {@code firstInWindow} is true for exactly one refusal per window per key —
   * {@code compute} is atomic, so of any number of racing callers exactly one observes the
   * transition — which is what lets the caller warn once about an attack rather than once per
   * request in it.
   */
  record Refusal(long retryAfterSeconds, boolean firstInWindow) {}

  /**
   * {@code refusing} is not "over the limit" — it is "this window has already been refused once and
   * reported". It is what makes the transition observable exactly once, which matters because the
   * request that trips a limit is by definition the first of many and a flood must not become a log
   * flood.
   */
  private record Window(Instant startedAt, int count, boolean refusing) {
    boolean covers(Instant now, Duration length) {
      return startedAt.plus(length).isAfter(now);
    }
  }
}
