package com.reprise.exception;

import java.util.List;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeanInstantiationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import com.reprise.place.PlaceLinkException;

/** Translates every exception the dispatcher sees. Controllers contain no try/catch. */
@RestControllerAdvice
class GlobalExceptionHandler {

  private static final Logger LOG = LoggerFactory.getLogger(GlobalExceptionHandler.class);

  /**
   * This 409 carries {@code serverVersion} and not the server's copy of the entity: {@link
   * VersionConflictException} does not have it, and a generic advice cannot serialise an arbitrary
   * aggregate without leaking entities into the response. The client resolves the conflict by
   * re-fetching that resource, which it must do anyway to obtain the fields it did not send. The
   * sync endpoint returns both copies inline, because there the server copy is already loaded.
   */
  @ExceptionHandler(VersionConflictException.class)
  ProblemDetail handleVersionConflict(VersionConflictException e, HttpServletRequest request) {
    ProblemDetail problem = problem(e.errorCode(), e.getMessage(), request);
    problem.setProperty("serverVersion", e.serverVersion());
    return problem;
  }

  /**
   * The same conflict, caught one layer lower. A service comparing {@code If-Match} against the
   * version it read cannot see a write that has not committed yet — under READ COMMITTED two
   * callers holding the same <em>valid</em> version both pass that check — so the loser meets
   * {@code @Version} at flush time and arrives here instead, as an {@code
   * OptimisticLockingFailureException} and not a {@link DataIntegrityViolationException}.
   *
   * <p>No {@code serverVersion}: nothing in this family of exceptions carries a version, and an
   * invented one would come straight back as the client's next {@code If-Match}.
   *
   * <p>WARN rather than silence, because this used to reach {@link #handleUnexpected} and be logged
   * with its trace, and not every arrival is a versioned write losing a race — a row with no
   * {@code @Version} deleted twice concurrently comes down the same path, and that one nobody is
   * expecting. The message and not the stack, and printing it is safe here in a way it is not on
   * {@link #handleDataIntegrityViolation}: this is Hibernate's own row-count report, whose
   * statement carries placeholders rather than bound values.
   */
  @ExceptionHandler(OptimisticLockingFailureException.class)
  ProblemDetail handleOptimisticLocking(
      OptimisticLockingFailureException e, HttpServletRequest request) {
    LOG.warn("Concurrent modification refused on {}: {}", request.getRequestURI(), e.getMessage());
    return problem(
        ErrorCode.VERSION_CONFLICT, "The resource changed while this write was in flight", request);
  }

  /**
   * RFC 9110 expects {@code Retry-After} on a 429, and a problem document that dropped it would
   * tell the client to back off without saying for how long. More specific than the {@link
   * RepriseException} handler below, which would answer the right status and nothing else.
   */
  @ExceptionHandler(RateLimitedException.class)
  ResponseEntity<ProblemDetail> handleRateLimited(
      RateLimitedException e, HttpServletRequest request) {
    ProblemDetail problem = problem(e.errorCode(), e.getMessage(), request);
    problem.setProperty("retryAfterSeconds", e.retryAfterSeconds());
    return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
        .header(HttpHeaders.RETRY_AFTER, String.valueOf(e.retryAfterSeconds()))
        .body(problem);
  }

  /**
   * The WARN Requirements 4.4 lists for a failed login. More specific than the {@link
   * RepriseException} handler below, and only so that the refusal is logged — the document it
   * answers with is the same one, built by the same call. This is the only layer that has the
   * client address, the request URI and every refusal at once, which is also what makes the scope
   * wider than login. What the line may and may not say, and why it is one line per refusal, is
   * argued on {@link AuthenticationRefusalLog}.
   */
  @ExceptionHandler(UnauthenticatedException.class)
  ProblemDetail handleUnauthenticated(UnauthenticatedException e, HttpServletRequest request) {
    AuthenticationRefusalLog.refused(request);
    return handleReprise(e, request);
  }

  /**
   * A refusal a service found for itself, in the shape Bean Validation uses. More specific than the
   * handler below, which answers the same 400 and drops the array.
   */
  @ExceptionHandler(FieldViolationException.class)
  ProblemDetail handleFieldViolation(FieldViolationException e, HttpServletRequest request) {
    return fieldViolations(e.detail(), e.errors(), request);
  }

  /**
   * An unresolved place link, reusing the existing {@code VALIDATION_FAILED} shape. Not a subclass
   * of {@link InvalidRequestException}: both sync handlers classify that family {@code MALFORMED},
   * and this refusal must instead reach {@code SyncService}'s {@code APPLY_FAILED} catch-all, since
   * a queued place create may not have synced yet.
   */
  @ExceptionHandler(PlaceLinkException.class)
  ProblemDetail handlePlaceLink(PlaceLinkException e, HttpServletRequest request) {
    return handleFieldViolation(
        new FieldViolationException(
            List.of(
                new FieldViolationException.FieldViolation(
                    "placeId", "names no place you can use"))),
        request);
  }

  @ExceptionHandler(RepriseException.class)
  ProblemDetail handleReprise(RepriseException e, HttpServletRequest request) {
    return problem(e.errorCode(), e.getMessage(), request);
  }

  /**
   * {@code @ModelAttribute} instantiates a parameter object reflectively, so a domain exception
   * thrown by its compact constructor arrives wrapped in {@link BeanInstantiationException} and
   * would otherwise fall through to the 500 catch-all. Unwrapping keeps the idiomatic binding style
   * safe; a wrapped cause that is not a deliberate domain rejection stays a 500.
   *
   * <p>A wrapped refusal is routed to {@link #handleUnauthenticated} rather than to the general
   * handler. Dispatch by exception type does not reach through a wrapper, so without that branch
   * this method would be the one route into the advice that answers a refusal without logging it,
   * and the claim above it — that every refusal is seen here — would be false down one path.
   */
  @ExceptionHandler(BeanInstantiationException.class)
  ProblemDetail handleBeanInstantiation(BeanInstantiationException e, HttpServletRequest request) {
    if (FieldDecryptionFailures.matches(e)) return FieldDecryptionFailures.problem(request);
    if (e.getCause() instanceof UnauthenticatedException refusal) {
      return handleUnauthenticated(refusal, request);
    }
    if (e.getCause() instanceof RepriseException domain) {
      return handleReprise(domain, request);
    }
    return handleUnexpected(e, request);
  }

  @ExceptionHandler(MethodArgumentNotValidException.class)
  ProblemDetail handleValidation(MethodArgumentNotValidException e, HttpServletRequest request) {
    return fieldViolations("Request contains invalid fields", FieldViolations.of(e), request);
  }

  @ExceptionHandler(ConstraintViolationException.class)
  ProblemDetail handleConstraintViolation(
      ConstraintViolationException e, HttpServletRequest request) {
    return fieldViolations("Request contains invalid fields", FieldViolations.of(e), request);
  }

  @ExceptionHandler(HandlerMethodValidationException.class)
  ProblemDetail handleMethodValidation(
      HandlerMethodValidationException e, HttpServletRequest request) {
    return fieldViolations("Request contains invalid fields", FieldViolations.of(e), request);
  }

  @ExceptionHandler(MissingServletRequestParameterException.class)
  ProblemDetail handleMissingParameter(
      MissingServletRequestParameterException e, HttpServletRequest request) {
    return fieldViolations(
        "Required parameter '" + e.getParameterName() + "' is missing",
        FieldViolations.of(e),
        request);
  }

  /**
   * Spring's own request failures. Without this a typo in a URL or a truncated body answers 500 —
   * observed, not assumed.
   */
  @ExceptionHandler(HttpMessageNotReadableException.class)
  ProblemDetail handleUnreadableBody(
      HttpMessageNotReadableException e, HttpServletRequest request) {
    // Jackson's message names classes and JSON pointers, so it is logged rather than returned.
    LOG.debug("Unreadable body sent to {}: {}", request.getRequestURI(), e.toString());
    return problem(ErrorCode.VALIDATION_FAILED, "The request could not be read", request);
  }

  /**
   * Transport-level rejections: 405, 415, 406, and a required header the binder could not find.
   * These have no {@link ErrorCode} — the enum is the domain's vocabulary and folding transport
   * failures into it would make it unbounded — so the document is derived from the status instead.
   * That is also why the header type is named and not its supertype: {@code
   * MissingPathVariableException} extends that too and reports <b>500</b>, a controller disagreeing
   * with its own URI template rather than anything a client sent, and this handler logs nothing —
   * so it stays on {@link #handleUnexpected}, which logs the trace. Missing cookies and matrix
   * variables stay there with it. The parameter is typed {@link ErrorResponse}: the interface
   * cannot appear in the annotation, but argument resolution binds it. Spring's own headers are
   * copied through because RFC 9110 makes {@code Allow} mandatory on a 405, and a problem document
   * that dropped it would be a protocol violation dressed up as an improvement.
   */
  @ExceptionHandler({
    HttpRequestMethodNotSupportedException.class,
    HttpMediaTypeNotSupportedException.class,
    HttpMediaTypeNotAcceptableException.class,
    MissingRequestHeaderException.class
  })
  ResponseEntity<ProblemDetail> handleUnsupportedTransport(
      ErrorResponse e, HttpServletRequest request) {
    HttpStatus status = HttpStatus.valueOf(e.getStatusCode().value());
    ProblemDetail problem =
        ProblemDetailsFactory.ofStatus(status, e.getBody().getDetail(), request.getRequestURI());
    return ResponseEntity.status(status).headers(e.getHeaders()).body(problem);
  }

  @ExceptionHandler(MethodArgumentTypeMismatchException.class)
  ProblemDetail handleTypeMismatch(
      MethodArgumentTypeMismatchException e, HttpServletRequest request) {
    return fieldViolations("Request contains invalid fields", FieldViolations.of(e), request);
  }

  @ExceptionHandler(NoResourceFoundException.class)
  ProblemDetail handleNoResource(NoResourceFoundException e, HttpServletRequest request) {
    return problem(ErrorCode.RESOURCE_NOT_FOUND, "No endpoint matches this path", request);
  }

  @ExceptionHandler(AuthenticationException.class)
  ProblemDetail handleAuthentication(AuthenticationException e, HttpServletRequest request) {
    return problem(ErrorCode.UNAUTHENTICATED, "Authentication is required", request);
  }

  @ExceptionHandler(AccessDeniedException.class)
  ProblemDetail handleAccessDenied(AccessDeniedException e, HttpServletRequest request) {
    return problem(ErrorCode.INSUFFICIENT_SCOPE, "Operation is not permitted", request);
  }

  /**
   * A write the database refused. Without this it fell to the catch-all below, which logs {@code e}
   * — the one exception here that routinely carries user-submitted data: PostgreSQL puts the
   * conflicting value in a unique violation's {@code Detail:} line and pgjdbc inlines every bound
   * parameter of a failed batch, so a duplicate registration once printed the address and the
   * bcrypt hash at ERROR (Requirements 4.4, constraint 17). Hence the constraint and the path only
   * — no message, no cause chain, no stack trace. That is a real loss for diagnosing a genuine bug,
   * and the constraint name is chosen because it is the single fact that replaces most of what is
   * given up: it says which rule was broken, which is usually enough to name the row. The value
   * that broke it is never worth printing.
   *
   * <p>409 only for a unique violation, the contract's meaning of conflict. A foreign key or a
   * CHECK that fires is a bug here, not something the caller can resend differently, so it keeps
   * its 500. {@code AuthService.register} turns its own duplicate into the ordinary 401 first.
   */
  @ExceptionHandler(DataIntegrityViolationException.class)
  ProblemDetail handleDataIntegrityViolation(
      DataIntegrityViolationException e, HttpServletRequest request) {
    if (FieldDecryptionFailures.matches(e)) return FieldDecryptionFailures.problem(request);
    LOG.warn(
        "Constraint {} refused a write to {}",
        IntegrityViolations.constraintName(e),
        request.getRequestURI());
    if (IntegrityViolations.isUnique(e)) {
      return problem(
          ErrorCode.DUPLICATE_RESOURCE, "The request conflicts with existing data", request);
    }
    return problem(ErrorCode.INTERNAL_ERROR, "An unexpected error occurred", request);
  }

  @ExceptionHandler(Exception.class)
  ProblemDetail handleUnexpected(Exception e, HttpServletRequest request) {
    if (FieldDecryptionFailures.matches(e)) return FieldDecryptionFailures.problem(request);
    // The message may name internals; it is logged, never returned.
    LOG.error("Unexpected failure handling {}", request.getRequestURI(), e);
    return problem(ErrorCode.INTERNAL_ERROR, "An unexpected error occurred", request);
  }

  // No interpolated count: it read "1 invalid fields", and `errors` already carries the number.
  private ProblemDetail fieldViolations(
      String detail, List<Map<String, String>> errors, HttpServletRequest request) {
    ProblemDetail problem = problem(ErrorCode.VALIDATION_FAILED, detail, request);
    problem.setProperty("errors", errors);
    return problem;
  }

  private ProblemDetail problem(ErrorCode code, String detail, HttpServletRequest request) {
    return ProblemDetailsFactory.of(code, detail, request.getRequestURI());
  }
}
