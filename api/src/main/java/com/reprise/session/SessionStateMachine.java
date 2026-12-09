package com.reprise.session;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

import com.reprise.exception.BusinessRuleException;
import com.reprise.session.dto.request.CompleteSessionRequest;
import com.reprise.session.dto.request.ReplaceSessionRequest;

/**
 * The two transitions {@code docs/reprise-database-schema.md}'s state diagram draws for a session —
 * {@code DRAFT ──complete()──> COMPLETED} and {@code COMPLETED ──reopen()──> DRAFT} — mutating an
 * already-loaded, already-version-checked {@link WorkoutSession} in place, together with the
 * replace path's BR-03 check ({@link #requireReplaceAllowed}).
 *
 * <p><b>The methods are {@code static}</b>, for the reason {@link SessionFieldWriter}'s are: a rule
 * reached through an injected collaborator is a rule a test that mocks every collaborator it is
 * given cannot exercise. {@code WorkoutSessionService.complete} and {@code .reopen} call these
 * directly, so {@code SessionStateMachineTest} exercises the real rule, not a stub of it.
 *
 * <p><b>Neither method calls {@link SessionFieldWriter#requireCompletionInvariant}.</b> That helper
 * checks a request's two independent, client-suppliable fields against each other; here there is
 * only one request field ({@code perceivedEffort}) and the invariant it guards — a {@code
 * COMPLETED} row must carry a non-null {@code completedAt} — is kept by construction: {@link
 * #complete} always writes both {@code status} and {@code completedAt} together, from the server's
 * own {@link Clock}, and {@link #reopen} always clears {@code completedAt} in the same call that
 * leaves {@code COMPLETED}. There is no path through either method that could produce the row the
 * helper exists to catch, so calling it here would check a fact these two methods cannot violate.
 */
final class SessionStateMachine {

  /** BR-03: a completed session may only be reopened within this long of {@code completedAt}. */
  static final Duration REOPEN_WINDOW = Duration.ofHours(48);

  /**
   * How far a client's claimed reopen instant may sit outside what the server itself knows — before
   * the row's last write, or after now — and still be taken as given. The PWA stamps from the
   * server-offset-corrected clock, so honest error is small.
   */
  static final Duration CLOCK_SKEW = Duration.ofMinutes(5);

  private SessionStateMachine() {}

  /**
   * {@code DRAFT → COMPLETED}. Refuses a session that is already {@code COMPLETED} with a 422 —
   * {@code BusinessRuleException} — rather than a silent no-op: a second {@code complete} is not
   * idempotent, because it would move {@code completedAt} to a new instant and discard the one the
   * session actually finished at.
   *
   * <p>{@code perceivedEffort} uses the same {@code setIfPresent} semantics {@link
   * SessionFieldWriter#apply(WorkoutSession, com.reprise.session.dto.request.PatchSessionRequest,
   * com.reprise.place.PlaceLinkResolver)} gives every field it names: omitting it on the request
   * leaves whatever value the session already carries — recorded earlier through {@code create} or
   * {@code patch} — untouched; supplying it overwrites. An unconditional write would erase a
   * previously recorded effort every time a caller completes a session without repeating it, which
   * is not what "optional" means anywhere else on this aggregate.
   */
  static void complete(WorkoutSession session, CompleteSessionRequest request, Clock clock) {
    if (session.getStatus() == SessionStatus.COMPLETED) {
      throw new BusinessRuleException("Session is already completed");
    }
    session.setStatus(SessionStatus.COMPLETED);
    session.setCompletedAt(clock.instant());
    if (request.perceivedEffort() != null) {
      session.setPerceivedEffort(request.perceivedEffort());
    }
  }

  /**
   * {@code COMPLETED → DRAFT}, and only within {@link #REOPEN_WINDOW} of {@code completedAt} —
   * BR-03. A session that is not {@code COMPLETED} has no {@code completedAt} to measure the window
   * from and nothing to reopen, so it is refused the same way, with the same 422.
   *
   * <p>{@code completedAt} is nulled here, not left standing: {@code chk_sessions_completed}
   * constrains only a {@code COMPLETED} row, so a {@code DRAFT} one carrying a stale completion
   * instant would pass that check while recording something false — the session has not, in fact,
   * been completed and then left alone since that instant, and a later {@code complete} on it must
   * write a completion time of its own, not inherit the one this transition erases.
   *
   * <p>The null-{@code completedAt} guard below is unreachable through this write path today:
   * {@code chk_sessions_completed} — {@code CHECK (status <> 'COMPLETED' OR completed_at IS NOT
   * NULL)}, {@code V4__create_sessions.sql} — means no row this method can load already {@code
   * COMPLETED} can carry a null {@code completedAt}. It stays as a guard rather than an assumption
   * because the alternative is an NPE inside {@link Duration#between}, which would surface as a 500
   * for a fault that is exactly as much a business-rule violation as the window itself, the moment
   * that constraint is ever loosened or bypassed.
   */
  static void reopen(WorkoutSession session, Clock clock) {
    if (session.getStatus() != SessionStatus.COMPLETED) {
      throw new BusinessRuleException("Only a completed session can be reopened");
    }
    if (session.getCompletedAt() == null) {
      throw new BusinessRuleException("Completed session has no completion time to reopen from");
    }
    requireWithinWindow(session.getCompletedAt(), clock.instant());
    session.setStatus(SessionStatus.DRAFT);
    session.setCompletedAt(null);
  }

  /**
   * BR-03 on the replace path — {@code PUT}, sync replace and import all reach it through {@code
   * SessionReplaceWriter}. See spec {@code 2026-09-28-br03-session-replace-design.md} §3.
   *
   * <p>A reopen is a replace of a {@code COMPLETED} row that asks for {@code DRAFT} (an absent
   * status defaults to it) or for a different {@code completedAt} — a reopen and re-completion
   * coalesced by the client's outbox. {@code completedAt} is compared at millisecond precision: the
   * PWA round-trips it through {@code Date}, while a completion written by {@code /complete}
   * carries microseconds.
   *
   * <p>The instant judged is the client's {@code reopenedAt}, or the server clock when absent,
   * clamped into {@code [row.updatedAt − CLOCK_SKEW, now + CLOCK_SKEW]}. The lower bound is the
   * anchor: a client can hold the version it replaces only after the server wrote it, so no honest
   * reopen precedes {@code row.updatedAt} by more than {@code CLOCK_SKEW}.
   */
  static void requireReplaceAllowed(
      WorkoutSession row, ReplaceSessionRequest request, Clock clock) {
    if (!isReopen(row, request)) {
      return;
    }
    if (row.getCompletedAt() == null) {
      throw new BusinessRuleException("Completed session has no completion time to reopen from");
    }
    requireWithinWindow(row.getCompletedAt(), judgedAt(row, request, clock));
  }

  /**
   * Whether {@link #requireReplaceAllowed} would let this replace through, reported instead of
   * thrown — the one rule, asked without a write. The import preview reaches it through {@code
   * SessionImportWriter#replaceRefusals}. With no {@code reopenedAt} on the request it judges at
   * the server clock, as the throwing form does.
   */
  static boolean replaceAllowed(WorkoutSession row, ReplaceSessionRequest request, Clock clock) {
    if (!isReopen(row, request)) {
      return true;
    }
    return row.getCompletedAt() != null
        && withinWindow(row.getCompletedAt(), judgedAt(row, request, clock));
  }

  private static Instant judgedAt(WorkoutSession row, ReplaceSessionRequest request, Clock clock) {
    Instant now = clock.instant();
    Instant claimed = request.reopenedAt() == null ? now : request.reopenedAt();
    return clamp(claimed, row.getUpdatedAt().minus(CLOCK_SKEW), now.plus(CLOCK_SKEW));
  }

  private static boolean isReopen(WorkoutSession row, ReplaceSessionRequest request) {
    if (row.getStatus() != SessionStatus.COMPLETED) {
      return false;
    }
    if (request.status() != SessionStatus.COMPLETED) {
      return true;
    }
    return !Objects.equals(toMillis(row.getCompletedAt()), toMillis(request.completedAt()));
  }

  private static Instant toMillis(Instant instant) {
    return instant == null ? null : instant.truncatedTo(ChronoUnit.MILLIS);
  }

  private static Instant clamp(Instant value, Instant floor, Instant ceiling) {
    if (value.isBefore(floor)) {
      return floor;
    }
    return value.isAfter(ceiling) ? ceiling : value;
  }

  private static boolean withinWindow(Instant completedAt, Instant at) {
    return Duration.between(completedAt, at).compareTo(REOPEN_WINDOW) <= 0;
  }

  private static void requireWithinWindow(Instant completedAt, Instant at) {
    if (!withinWindow(completedAt, at)) {
      throw new ReopenWindowClosedException();
    }
  }
}
