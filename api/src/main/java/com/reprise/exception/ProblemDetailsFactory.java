package com.reprise.exception;

import java.net.URI;
import java.util.Locale;
import java.util.UUID;

import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

/**
 * Builds RFC 9457 responses. The body is not one fixed shape: validation failures add an {@code
 * errors} array and version conflicts add {@code serverVersion}, so extension members are attached
 * by the caller.
 */
final class ProblemDetailsFactory {

  private static final String TRACE_ID_KEY = "traceId";

  /**
   * The namespace {@link ErrorCode#type()} uses. Transport failures have no {@code ErrorCode} — the
   * enum is the domain's vocabulary and folding 405/415 into it would make it unbounded — but they
   * live in the same namespace so a client can resolve every {@code type} the same way.
   */
  private static final String TYPE_PREFIX = "https://reprise.io/errors/";

  private ProblemDetailsFactory() {}

  static ProblemDetail of(ErrorCode code, String detail, String instance) {
    return build(code.status(), code.name(), code.title(), code.type(), detail, instance);
  }

  /**
   * For failures Spring itself raises before any domain code runs. Title, {@code type} and {@code
   * code} are derived from the status name, which yields exactly the shape {@link ErrorCode}
   * produces for its own constants.
   *
   * <p>{@link #of} deliberately does not route through here: several codes share a status ({@code
   * INSUFFICIENT_SCOPE} and {@code FEATURE_DISABLED} are both 403, {@code VERSION_CONFLICT} and
   * {@code DUPLICATE_RESOURCE} both 409), so a status is not enough to recover the code.
   */
  static ProblemDetail ofStatus(HttpStatus status, String detail, String instance) {
    String name = status.name();
    return build(
        status.value(), name, titleOf(name), TYPE_PREFIX + kebabOf(name), detail, instance);
  }

  private static ProblemDetail build(
      int status, String code, String title, String type, String detail, String instance) {
    ProblemDetail problem = ProblemDetail.forStatus(status);
    problem.setType(URI.create(type));
    problem.setTitle(title);
    problem.setDetail(detail);
    problem.setInstance(URI.create(instance));
    problem.setProperty("code", code);
    problem.setProperty(TRACE_ID_KEY, traceId());
    return problem;
  }

  /** {@code METHOD_NOT_ALLOWED} to {@code Method not allowed}. */
  private static String titleOf(String name) {
    String words = name.toLowerCase(Locale.ROOT).replace('_', ' ');
    return Character.toUpperCase(words.charAt(0)) + words.substring(1);
  }

  private static String kebabOf(String name) {
    return name.toLowerCase(Locale.ROOT).replace('_', '-');
  }

  /**
   * Reuses the trace id {@code TraceIdFilter} put in the MDC, so the id in the body matches the
   * {@code X-Request-Id} header and every log line this request wrote. The fallback exists only for
   * calls outside a request thread, where correlation has nothing to correlate with.
   */
  private static String traceId() {
    String existing = MDC.get(TRACE_ID_KEY);
    return existing != null ? existing : UUID.randomUUID().toString().substring(0, 12);
  }
}
