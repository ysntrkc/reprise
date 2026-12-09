package com.reprise.exception;

import java.sql.SQLException;
import java.util.Set;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Valid;
import jakarta.validation.Validator;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;

import org.hibernate.StaleStateException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.reprise.common.dto.CursorRequest;
import com.reprise.security.crypto.FieldDecryptionException;

/** Test-only. Exists so the advice can be exercised through the real MVC stack. */
@RestController
@RequestMapping("/test-errors")
class ThrowingTestController {

  private final Validator validator;

  ThrowingTestController(Validator validator) {
    this.validator = validator;
  }

  @GetMapping("/not-found")
  void notFound() {
    throw new ResourceNotFoundException("Session 018f5b10 does not exist");
  }

  @GetMapping("/business-rule")
  void businessRule() {
    throw new BusinessRuleException("A completed session can only be reopened within 48 hours");
  }

  @GetMapping("/version-conflict")
  void versionConflict() {
    throw new VersionConflictException("Resource was modified by another client", 4);
  }

  @GetMapping("/duplicate")
  void duplicate() {
    throw new DuplicateResourceException("A measurement already exists for that date");
  }

  @GetMapping("/feature-disabled")
  void featureDisabled() {
    // No production exception carries FEATURE_DISABLED (SecurityProblemResponses renders it in the
    // chain); this proves the handler would render one the same way.
    throw new RepriseException(ErrorCode.FEATURE_DISABLED, "Routine sharing is disabled") {};
  }

  @GetMapping("/forbidden")
  void forbidden() {
    throw new ForbiddenOperationException("Token lacks the symptoms scope");
  }

  @GetMapping("/invalid-request")
  void invalidRequest() {
    throw new InvalidRequestException("Unrecognised filter parameter: colour");
  }

  @GetMapping("/rate-limited")
  void rateLimited() {
    throw new RateLimitedException(600);
  }

  @GetMapping("/unauthenticated")
  void unauthenticated() {
    throw new BadCredentialsException("bad password for user@example.com");
  }

  /**
   * The domain refusal, carrying the worst message a call site could give it. Every real one is a
   * shared constant, so none of them says this — but the advice is the single place every {@link
   * UnauthenticatedException} in the application passes through, and what it does with the message
   * has to be safe for the call site that has not been written yet. Constraint 17 is not qualified
   * by which level somebody later decides to log at, and {@code AuthService.insert} already drops a
   * cause for exactly this reason.
   */
  @GetMapping("/refused")
  void refused() {
    throw new UnauthenticatedException(
        "No account for ada@example.com, and the password was wrong");
  }

  @GetMapping("/access-denied")
  void accessDenied() {
    throw new AccessDeniedException("Access is denied");
  }

  @GetMapping("/decryption/{shape}")
  void decryption(@PathVariable String shape) {
    FieldDecryptionException failure = new FieldDecryptionException();
    switch (shape) {
      case "direct" -> throw failure;
      case "nested" ->
          throw new IllegalStateException(
              "PRIVATE_NOTES", new IllegalStateException("AEADBadTagException", failure));
      case "integrity" -> throw new DataIntegrityViolationException("PRIVATE_NOTES", failure);
      default -> throw new IllegalArgumentException(shape);
    }
  }

  @GetMapping("/boom")
  void boom() {
    throw new IllegalStateException("database on fire, connection pool exhausted");
  }

  /**
   * A unique-index violation shaped exactly as one arrives from the persistence layer, submitted
   * value and all. That value is the whole point of the fixture: PostgreSQL puts the conflicting
   * key in the {@code Detail:} line, pgjdbc carries it into the message, and an advice that logged
   * the cause chain published it — an email address here, and whatever the sync feed's unique
   * constraints are over next.
   */
  @GetMapping("/data-integrity")
  void dataIntegrity() {
    throw new DataIntegrityViolationException(
        "could not execute statement [ERROR: duplicate key value violates unique constraint"
            + " \"idx_users_email\"  Detail: Key (email)=(ada@example.com) already exists.]",
        // Fully qualified: jakarta's same-named exception is imported above for the fixture two
        // methods down, and these two are not interchangeable.
        new org.hibernate.exception.ConstraintViolationException(
            "could not execute statement",
            new SQLException("Detail: Key (email)=(ada@example.com) already exists.", "23505"),
            "idx_users_email"));
  }

  /**
   * The same refusal without Hibernate between the driver and Spring: what a {@code JdbcTemplate}
   * write, or a translation Hibernate did not perform, would raise. Nothing in production takes
   * this path today; the four shapes pin that the handler reads the driver's SQLState wherever it
   * sits in the chain, and that a violation with no readable state is not guessed to be a conflict.
   */
  @GetMapping("/data-integrity/{shape}")
  void dataIntegrityShape(@PathVariable String shape) {
    SQLException unique =
        new SQLException("Detail: Key (email)=(ada@example.com) exists.", "23505");
    Throwable cause =
        switch (shape) {
          case "raw-unique" -> unique;
          case "wrapped-unique" -> new IllegalStateException("batch failed", unique);
          case "no-sql-cause" -> null;
          case "null-state" -> new SQLException("Detail: Key (email)=(ada@example.com) exists.");
          default -> throw new IllegalArgumentException(shape);
        };
    throw new DataIntegrityViolationException("could not execute statement", cause);
  }

  /**
   * The write that lost an optimistic-lock race, shaped as the one {@code CustomExerciseIT} really
   * produced. Two clients held the same <em>valid</em> {@code If-Match}, both passed the service's
   * own version check against a READ COMMITTED read taken before the winner committed, and the
   * loser's flush met {@code @Version}. spring-orm's {@code HibernateJpaDialect} translates the
   * Hibernate failure into this type, which extends {@code OptimisticLockingFailureException} and
   * <b>not</b> {@link DataIntegrityViolationException}.
   *
   * <p><b>The cause is a bare {@code StaleStateException} and the constructor is {@code (String,
   * Throwable)}</b>, which is the pair the dialect reaches for everything except {@code
   * StaleObjectStateException} — verified in {@code spring-orm-6.2.7} bytecode, and it is the
   * branch a batched flush takes, so it is what the staged race met. That constructor leaves {@code
   * persistentClass} and {@code identifier} null, and the local below is typed so the overload
   * cannot be mistaken for {@code (String, Object)}, which would populate them and describe a path
   * production does not take.
   */
  @GetMapping("/optimistic-lock")
  void optimisticLock() {
    Throwable stale =
        new StaleStateException("Batch update returned unexpected row count from update [0]");
    throw new ObjectOptimisticLockingFailureException(
        "Batch update returned unexpected row count from update [0]; actual row count: 0;"
            + " expected: 1; statement executed: update exercises set name=?,version=? where"
            + " id=? and version=?",
        stale);
  }

  /**
   * Several field violations a service found for itself, which no framework type can express: the
   * routine write path checks BR-01 and exercise visibility over one list and has to report every
   * bad index at once.
   */
  @GetMapping("/field-violations")
  void fieldViolations() {
    throw new FieldViolationException(
        java.util.List.of(
            new FieldViolationException.FieldViolation(
                "exercises[1]", "must carry exerciseId or customName"),
            new FieldViolationException.FieldViolation(
                "exercises[3].exerciseId", "does not name an exercise you can use")));
  }

  /** Raises the exception Bean Validation produces outside an MVC argument, e.g. in a service. */
  @GetMapping("/constraint-violation")
  void constraintViolation() {
    Set<ConstraintViolation<Payload>> violations = validator.validate(new Payload("", -1));
    throw new ConstraintViolationException(violations);
  }

  @PostMapping("/validated-body")
  void validatedBody(@Valid @RequestBody Payload payload) {
    // Never reached with an invalid payload: the argument resolver throws first.
  }

  /**
   * The binding style every list endpoint must use. Explicit construction keeps the compact
   * constructor's {@link InvalidRequestException} unwrapped, and {@code defaultValue = "0"} keeps
   * the {@code limit == 0 -> DEFAULT_LIMIT} branch reachable.
   */
  @GetMapping("/cursor")
  CursorRequest cursor(
      @RequestParam(required = false) String cursor,
      @RequestParam(required = false, defaultValue = "0") int limit) {
    return new CursorRequest(cursor, limit);
  }

  @GetMapping("/required-param")
  void requiredParam(@RequestParam String category) {
    // Never reached without ?category=: the argument resolver rejects the request first.
  }

  /** The shape BR-07 gives every conditional write: a mandatory {@code If-Match}. */
  @GetMapping("/required-header")
  void requiredHeader(@RequestHeader(HttpHeaders.IF_MATCH) int ifMatch) {
    // Never reached without the header: the argument resolver rejects the request first.
  }

  /**
   * A {@code @PathVariable} the URI template does not declare — a coding error here, not a bad
   * request, which is why Spring reports it 500. Deliberately broken: it is the fixture for the one
   * member of the missing-value family that must stay on the logging path.
   */
  @GetMapping("/missing-path-variable")
  void missingPathVariable(@PathVariable("id") String id) {
    // Never reached: the template declares no {id}, so the resolver fails first.
  }

  @GetMapping("/validated-param")
  void validatedParam(@RequestParam @Positive int reps) {
    // Never reached with reps <= 0: method validation rejects the request first.
  }

  /**
   * The other legal binding style: the record is instantiated reflectively, so its domain exception
   * arrives wrapped and the advice must unwrap it.
   */
  @GetMapping("/cursor-model-attribute")
  CursorRequest cursorModelAttribute(@ModelAttribute CursorRequest request) {
    return request;
  }

  /** A constructor failure that is a genuine bug, not a domain rejection. */
  @GetMapping("/exploding-model-attribute")
  Exploding explodingModelAttribute(@ModelAttribute Exploding request) {
    return request;
  }

  /**
   * A refusal down the one route into the advice that does not arrive as itself. Nothing binds a
   * parameter object that authenticates today; this exists because the advice's claim to be the
   * single place every refusal is seen is only true if the unwrapping path is one of them.
   */
  @GetMapping("/refusing-model-attribute")
  Refusing refusingModelAttribute(@ModelAttribute Refusing request) {
    return request;
  }

  @GetMapping("/decrypting-model-attribute")
  Decrypting decryptingModelAttribute(@ModelAttribute Decrypting request) {
    return request;
  }

  record Payload(@NotBlank String name, @Positive int reps) {}

  record Exploding(int value) {
    Exploding {
      throw new IllegalStateException("constructor bug, not a domain rejection");
    }
  }

  record Refusing(int value) {
    Refusing {
      throw new UnauthenticatedException("No account for ada@example.com");
    }
  }

  record Decrypting(int value) {
    Decrypting {
      throw new DecryptionWrappedRepriseException();
    }
  }

  private static final class DecryptionWrappedRepriseException extends RepriseException {

    private DecryptionWrappedRepriseException() {
      super(ErrorCode.VALIDATION_FAILED, "PRIVATE_NOTES");
      initCause(new FieldDecryptionException());
    }
  }
}
