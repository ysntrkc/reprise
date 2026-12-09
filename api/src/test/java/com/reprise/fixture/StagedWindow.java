package com.reprise.fixture;

import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * One transaction held open on a thread of its own, so that a second caller really does meet it
 * inside the window rather than arriving after it was safely done.
 *
 * <p>Four integration tests on this branch stage the same interleaving, and each had grown its own
 * copy of the machinery: a pair of latches, a pool, a {@link TransactionTemplate} callback that
 * counts one down and blocks on the other, and — in three of them — a poll of {@code
 * pg_stat_activity} for a backend waiting on a lock. The copies had drifted. Two returned a {@code
 * boolean} the caller had to remember to assert, one threw, and one asserted it several statements
 * after the outcome it was supposed to precede.
 *
 * <p><b>The property this class exists to keep is that a race test which never raced fails, loudly,
 * as itself.</b> A staging that quietly does not happen turns a concurrency test into a sequential
 * one that passes forever while proving nothing. So neither check is optional here and neither
 * returns a value: {@link #open} throws if the held body never reaches the window, and {@link
 * #meet} throws if the arrival never blocks behind it. A caller cannot forget to assert what it is
 * not handed.
 *
 * <h2>Which backend is waiting</h2>
 *
 * <p>The hand-rolled copies asked whether <em>any</em> backend in this database was waiting on
 * <em>any</em> lock, so an unrelated waiter satisfied them. This one names the holder: {@link
 * #meet} asks for a backend that {@code pg_blocking_pids} reports as blocked by the exact backend
 * holding this window open.
 *
 * <p>That pid is obtainable honestly, and only because of which transaction it belongs to. The
 * <em>holder</em> runs inside a {@link TransactionTemplate} the test itself opened, so asking that
 * connection for {@code pg_backend_pid()} replaces nothing — the boundary was the test's already.
 * The <em>arrival's</em> pid is not reachable the same way: wrapping the arrival in a test-owned
 * transaction would substitute the test's boundary for the production one under test, and for an
 * arrival that is expected to be refused it does not even work — {@code AuthService.login} carries
 * no {@code noRollbackFor}, so the refusal marks the joined transaction rollback-only and the outer
 * {@code execute} throws {@code UnexpectedRollbackException} rather than returning the pid.
 * Confirmed against a real container, both halves, before this class was written.
 *
 * <p>So the guarantee is one step short of perfect and is worth stating exactly: <b>some backend is
 * waiting on a lock this window's holder is holding</b> — not "this particular {@code Future}'s
 * backend is". Within one of these tests nothing else contends for that lock, and an arrival that
 * finished without ever blocking is caught separately by the {@code isDone} check below, so the gap
 * is narrow. It is not zero, and closing it would cost more than it buys.
 */
public final class StagedWindow<T> implements AutoCloseable {

  private static final int POLL_ATTEMPTS = 500;
  private static final long POLL_INTERVAL_MILLIS = 20;
  private static final long TIMEOUT_SECONDS = 20;

  /**
   * Counts backends stuck behind this window's holder. {@code pg_blocking_pids} is the whole
   * difference between this and the "any waiter anywhere" predicate it replaces.
   */
  private static final String BLOCKED_BY =
      "SELECT count(*) FROM pg_stat_activity"
          + " WHERE datname = current_database() AND wait_event_type = 'Lock'"
          + " AND ? = ANY(pg_blocking_pids(pid))";

  private final JdbcTemplate jdbc;
  private final String subject;

  /** One arrival per window — see {@link #meet} for why a second cannot be staged honestly. */
  private final AtomicBoolean theOnlyArrival = new AtomicBoolean();

  private final ExecutorService pool = Executors.newFixedThreadPool(2);
  private final CountDownLatch release = new CountDownLatch(1);
  private final AtomicLong holderPid = new AtomicLong();
  private final Future<T> holder;

  private StagedWindow(
      JdbcTemplate jdbc, String subject, TransactionTemplate transactions, Supplier<T> body) {
    this.jdbc = jdbc;
    this.subject = subject;
    CountDownLatch staged = new CountDownLatch(1);
    this.holder = pool.submit(() -> hold(transactions, body, staged));
    awaitStaged(staged);
  }

  /**
   * Runs {@code body} in a transaction and then holds that transaction open until {@link #release}
   * or {@link #close}. Returns once the body has run and the window is open, and throws rather than
   * returning if it never gets that far.
   *
   * @param subject names the held side for the failure messages — "the rotation", "the reset"
   * @throws AssertionError if the body finishes, fails, or hangs without reaching the window
   */
  public static <T> StagedWindow<T> open(
      TransactionTemplate transactions, JdbcTemplate jdbc, String subject, Supplier<T> body) {
    return new StagedWindow<>(jdbc, subject, transactions, body);
  }

  /**
   * Submits an arrival and returns once it is blocked on a lock this window's holder holds.
   *
   * <p>The arrival is left running: it is still blocked when this returns, and only {@link
   * #release} lets it through. That is the point — the caller's assertions are written against an
   * interleaving that is currently happening, not one that might have.
   *
   * <p><b>One arrival per window.</b> A second is refused rather than staged; the body below says
   * why, and {@code StagedWindowIT} pins that it is refused in the fixture's own words.
   *
   * @param arrivalName names the arriving side for the failure message — "the replay", "the login"
   * @throws AssertionError if the arrival never blocks behind the holder, which is exactly the
   *     silent degradation into a sequential test that these tests exist to catch
   * @throws IllegalStateException if this window has already staged an arrival
   */
  public <A> Future<A> meet(String arrivalName, Callable<A> arrival) {
    if (!theOnlyArrival.compareAndSet(false, true)) {
      // Refused here rather than let through to fail as something else. The pool holds two
      // threads — one for the held transaction, one for the arrival — so a second arrival would
      // queue behind the first, never block on a lock, and be reported ten seconds later as
      // "never waited on ... the window was not staged": the message this class uses to announce
      // a production regression, printed for a limit of the fixture. And it could not work
      // anyway: blockedByHolder() counts backends, so the first arrival's block satisfies the
      // poll for the second, which would return before its own arrival had blocked at all.
      throw new IllegalStateException(
          "StagedWindow stages one arrival; "
              + arrivalName
              + " is the second on "
              + subject
              + ". Open a window per arrival, or widen this class deliberately.");
    }
    Future<A> arrived = pool.submit(arrival);
    for (int attempt = 0; attempt < POLL_ATTEMPTS; attempt++) {
      if (blockedByHolder() > 0) {
        return arrived;
      }
      if (arrived.isDone()) {
        throw new AssertionError(
            arrivalName + " never waited on " + subject + " — the window was not staged");
      }
      sleep();
    }
    throw new AssertionError(
        arrivalName
            + " never waited on "
            + subject
            + " — the window was not staged (gave up after "
            + POLL_ATTEMPTS * POLL_INTERVAL_MILLIS
            + " ms)");
  }

  /**
   * Lets the held transaction commit and answers what its body returned. Idempotent, so a test may
   * call it where it reads best and still leave the try-with-resources to do it.
   */
  public T release() {
    release.countDown();
    return await(holder);
  }

  /** Joins a future with this class's timeout, unwrapping the cause a test wants to read. */
  public static <A> A await(Future<A> future) {
    try {
      return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    } catch (ExecutionException e) {
      throw rethrow(e);
    } catch (TimeoutException e) {
      throw new AssertionError("timed out waiting for a staged thread to finish", e);
    }
  }

  @Override
  public void close() {
    release.countDown();
    pool.shutdownNow();
  }

  /** The body of the held thread: run, publish the backend it ran on, then park. */
  private T hold(TransactionTemplate transactions, Supplier<T> body, CountDownLatch staged) {
    return transactions.execute(
        status -> {
          T value = body.get();
          // Read after the body, never before: by now the body's own statements have bound this
          // transaction's connection, so the JdbcTemplate borrows that one rather than a second
          // connection from the pool. Verified against a real container by asking the same
          // connection for the advisory locks the body had just taken, and finding them.
          holderPid.set(backendPid());
          staged.countDown();
          awaitRelease();
          return value;
        });
  }

  private void awaitStaged(CountDownLatch staged) {
    try {
      for (int attempt = 0; attempt < POLL_ATTEMPTS; attempt++) {
        if (staged.await(POLL_INTERVAL_MILLIS, TimeUnit.MILLISECONDS)) {
          return;
        }
        if (holder.isDone()) {
          // Surfaces the body's own failure if it had one; otherwise it simply never staged.
          await(holder);
          break;
        }
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    } finally {
      if (staged.getCount() > 0) {
        close();
      }
    }
    throw new AssertionError(subject + " never reached the window — it was not staged");
  }

  private void awaitRelease() {
    try {
      if (!release.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
        throw new IllegalStateException("timed out holding " + subject + " open");
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }

  private long backendPid() {
    Long pid = jdbc.queryForObject("SELECT pg_backend_pid()", Long.class);
    return pid == null ? 0 : pid;
  }

  private long blockedByHolder() {
    Long waiting = jdbc.queryForObject(BLOCKED_BY, Long.class, holderPid.get());
    return waiting == null ? 0 : waiting;
  }

  private static void sleep() {
    try {
      Thread.sleep(POLL_INTERVAL_MILLIS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }

  private static RuntimeException rethrow(ExecutionException e) {
    Throwable cause = e.getCause();
    if (cause instanceof RuntimeException runtime) {
      return runtime;
    }
    if (cause instanceof Error error) {
      throw error;
    }
    return new IllegalStateException(cause);
  }
}
