package com.reprise.exception;

import jakarta.servlet.http.HttpServletRequest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The WARN Requirements 4.4 asks for on a failed login. Three decisions are settled here, and the
 * line is short because of them rather than in spite of them.
 *
 * <p><b>Where.</b> In {@link GlobalExceptionHandler}, not in {@code AuthService}, not in {@code
 * RefreshRotationService} and not in {@code AuthController}. A service raises the refusal but has
 * no client address, and the address is most of what the line is worth; the controller has one but
 * this project's controllers contain no try/catch, so the refusal is not theirs to see. The advice
 * has the address, the request URI and — the reason it wins rather than merely qualifies — every
 * refusal, including the ones no auth endpoint raises.
 *
 * <p>That makes the scope wider than login, deliberately. {@code UnauthenticatedException} is also
 * how a bad, expired or spent invitation is refused at {@code /auth/register}, how {@code
 * /auth/refresh} refuses a token it will not rotate and how {@code /auth/password/reset} refuses a
 * spent link. That is the right scope: an attacker working through reset links is the same event as
 * one working through passwords, and a line that fired only for login would be silent for the
 * endpoint that has no rate limit at all. A wrong current password on {@code PUT
 * /users/me/password} is not among them: that caller is already signed in and is refused with a 403
 * {@code IncorrectCurrentPasswordException}, which this advice does not log.
 *
 * <p>Two things the advice does <em>not</em> see, so that nobody reads this as complete coverage. A
 * bearer token rejected by {@code JwtAuthenticationFilter} never reaches an advice — the filter
 * catches its own refusal, logs it at DEBUG and lets the entry point answer. And {@code
 * /auth/logout} raises nothing: it is idempotent by design, and the register's claim that it raises
 * this exception is wrong — its only refusal is the {@code ForbiddenOperationException} that {@code
 * CurrentUser.require} throws for a principal of the wrong type, which is a 403 and a different
 * event.
 *
 * <p><b>How much.</b> One line per refusal, with no second suppression mechanism, which is
 * deliberately not the shape of {@code AuthRateLimiter}'s warning. That one collapses to a line per
 * window because it fires on a flood by definition. This one is already bounded by that limiter:
 * {@code checkClient} runs before the service on register, login, forgot and reset and caps all
 * four together at five attempts per client address per fifteen minutes. A per-request line behind
 * a five-per-window gate is not a flood, and collapsing it would throw away the per-attempt detail
 * that is the entire reason Requirements 4.4 asks for the line — an operator wants to see the
 * stream, not a count of it.
 *
 * <p>The exception is {@code POST /auth/refresh}, which takes no limiter at all, so there this is a
 * line per request. Named rather than papered over, and left as it is on the evidence: {@code
 * RefreshRotationService.endFamily} already writes an unbounded WARN per request on that same
 * endpoint, so this adds no new class of exposure, and the fix is to rate-limit an unlimited
 * endpoint that spends a digest and a database read per call — which is a problem before it is a
 * logging problem — rather than to blind the log. A budget on the logging side would reintroduce
 * exactly the blind spot this line exists to close: an attacker who stayed inside it would again
 * leave no trace.
 *
 * <p><b>What.</b> The request URI, the client address, and the bare fact of a refusal. Everything
 * else was considered and rejected:
 *
 * <ul>
 *   <li><b>Not the exception's message or its cause.</b> Every message a real call site uses is a
 *       shared constant today, so none of them distinguishes an unknown address from a wrong
 *       password — but this is the one place every refusal in the application passes, and what it
 *       prints has to stay safe for the call site nobody has written. A message is where a
 *       credential would land (constraint 17) and where a cause chain carries a submitted address
 *       (Requirements 4.4, which carries no level qualifier); {@code AuthService.insert} already
 *       drops a cause for precisely that. Printing them would put constraint 16's distinction in a
 *       log by accident wherever two call sites word the same refusal differently.
 *   <li><b>Not the account fingerprint</b> that {@code AuthRateLimiter.checkAccount} computes,
 *       which the register proposed as a correlator. Three reasons, and the first is decisive: the
 *       advice cannot get it. The submitted address lives in a request body Jackson has already
 *       consumed by the time an exception is handled, so reaching it would mean new plumbing — an
 *       MDC key or a request attribute — and {@code TraceIdFilter} removes only its own key rather
 *       than clearing the map, so a second key would need its own cleanup or leak onto the next
 *       request the pooled thread serves. Second, it would exist on two of the four endpoints that
 *       reach here: {@code /auth/refresh} and {@code /auth/password/reset} submit no address at
 *       all. Third, the fingerprint is documented as a correlator and not as anonymisation, and it
 *       is priced for the rate limiter's volume — a key that exhausted a budget. Emitting one per
 *       attempt instead would turn the log into a confirmable record of every address ever
 *       submitted, including every typo a real user makes, which is a different bargain from the
 *       one {@code AuthRateLimiter.FINGERPRINT_CHARS} argues for.
 * </ul>
 *
 * <p>What replaces it costs nothing and is already there: {@code TraceIdFilter} puts a trace id in
 * the MDC for the length of the request, {@code application-prod.yml} writes it into every JSON log
 * line, and {@code ProblemDetailsFactory} returns the same id to the client. So the line correlates
 * to the response the caller was given, and correlation across attacks is what the rate limiter's
 * own fingerprinted warning is for.
 *
 * <p>Its own class, and so its own logger name, for the reason {@code FixedWindowCounter} gives for
 * emitting the rate-limit warning under {@code AuthRateLimiter}: the name is what an operator
 * filters and alerts on, and it should not move because the advice around it was rearranged.
 */
final class AuthenticationRefusalLog {

  private static final Logger LOG = LoggerFactory.getLogger(AuthenticationRefusalLog.class);

  private AuthenticationRefusalLog() {}

  /**
   * @param request read for its URI and its client address and nothing else. {@code
   *     getRemoteAddr()} is the same source {@code AuthRateLimiter} keys its client counter on, so
   *     the two warnings about one attacker name one address — and both depend on {@code
   *     server.forward-headers-strategy}, which the production profile sets and without which both
   *     would name Caddy.
   */
  static void refused(HttpServletRequest request) {
    LOG.warn(
        "Authentication refused at {} for client {}",
        request.getRequestURI(),
        request.getRemoteAddr());
  }
}
