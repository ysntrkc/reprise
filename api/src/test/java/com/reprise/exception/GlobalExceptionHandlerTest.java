package com.reprise.exception;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.reprise.fixture.CapturedLog;
import com.reprise.security.crypto.FieldDecryptionException;

import ch.qos.logback.classic.Level;

/**
 * Drives the advice through the real MVC stack. A web slice does not load {@code SecurityConfig} —
 * it is a {@code @Configuration}, not one of the web types the slice includes — so what it would
 * otherwise get is Boot's default chain, which answers every request with a 401 before a handler
 * runs: a green test that proved nothing about this advice. {@code addFilters = false} removes it.
 */
@WebMvcTest(controllers = ThrowingTestController.class)
@AutoConfigureMockMvc(addFilters = false)
class GlobalExceptionHandlerTest {

  @Autowired private MockMvc mockMvc;

  @ParameterizedTest
  @ValueSource(strings = {"direct", "nested", "integrity"})
  void should_returnGeneric500_when_decryptionFailsAnywhereInTheCauseChain(String shape)
      throws Exception {
    // Given: the wrapper deliberately carries text the response and advice log must not disclose.
    try (CapturedLog log = CapturedLog.raisingToDebug("com.reprise.exception")) {
      // When / Then
      mockMvc
          .perform(get("/test-errors/decryption/" + shape))
          .andExpect(status().isInternalServerError())
          .andExpect(jsonPath("$.status").value(500))
          .andExpect(jsonPath("$.code").value("FIELD_DECRYPTION_FAILED"))
          .andExpect(jsonPath("$.type").value("https://reprise.io/errors/field-decryption-failed"))
          .andExpect(jsonPath("$.detail").value("An encrypted field could not be read"))
          .andExpect(jsonPath("$.traceId").exists())
          .andExpect(content().string(not(containsString("PRIVATE_NOTES"))))
          .andExpect(content().string(not(containsString("AEADBadTagException"))));

      assertThat(log.lines())
          .noneMatch(
              line -> line.contains("PRIVATE_NOTES") || line.contains("AEADBadTagException"));
      assertThat(log.events())
          .anyMatch(
              event ->
                  event.getLevel() == Level.ERROR
                      && event.getFormattedMessage().contains("/test-errors/decryption/" + shape)
                      && event.getThrowableProxy() == null);
    }
  }

  @Test
  void should_stopCauseSearch_when_aFailureRefersToItself() {
    // Given
    Throwable cycle =
        new RuntimeException() {
          @Override
          public synchronized Throwable getCause() {
            return this;
          }
        };

    // When / Then
    assertTimeoutPreemptively(
        Duration.ofMillis(100),
        () -> assertThat(FieldDecryptionException.inCauseChain(cycle)).isFalse());
  }

  @Test
  void should_return404Problem_when_resourceIsMissing() throws Exception {
    // given / when / then
    mockMvc
        .perform(get("/test-errors/not-found"))
        .andExpect(status().isNotFound())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(404))
        .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"))
        .andExpect(jsonPath("$.title").value("Resource not found"))
        .andExpect(jsonPath("$.type").value("https://reprise.io/errors/resource-not-found"))
        .andExpect(jsonPath("$.instance").value("/test-errors/not-found"))
        .andExpect(jsonPath("$.detail").value("Session 018f5b10 does not exist"))
        .andExpect(jsonPath("$.traceId").exists());
  }

  @Test
  void should_return422Problem_when_businessRuleIsViolated() throws Exception {
    // given / when / then
    mockMvc
        .perform(get("/test-errors/business-rule"))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.status").value(422))
        .andExpect(jsonPath("$.code").value("BUSINESS_RULE_VIOLATION"))
        .andExpect(
            jsonPath("$.detail").value("A completed session can only be reopened within 48 hours"));
  }

  @Test
  void should_return409WithServerVersion_when_versionIsStale() throws Exception {
    // given / when / then: the client re-fetches with this version to obtain the server copy
    mockMvc
        .perform(get("/test-errors/version-conflict"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"))
        .andExpect(jsonPath("$.serverVersion").value(4))
        .andExpect(jsonPath("$.traceId").exists());
  }

  @Test
  void should_return409WithNoServerVersion_when_aWriteLostAnOptimisticLockRace() throws Exception {
    // given: the same conflict the service's own stale-If-Match check answers, reached the one
    // way that check cannot see — both writers read the version before either committed.
    // ObjectOptimisticLockingFailureException extends OptimisticLockingFailureException and not
    // DataIntegrityViolationException, so until this was named the race reached the catch-all and
    // answered 500.
    try (CapturedLog log = CapturedLog.raisingToDebug("com.reprise")) {
      // when / then
      mockMvc
          .perform(get("/test-errors/optimistic-lock"))
          .andExpect(status().isConflict())
          .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"))
          .andExpect(jsonPath("$.traceId").exists())
          // and: no serverVersion. Nothing in this family of exceptions carries a version — on
          // the branch production takes, the dialect does not even set the entity name — so
          // there is none to report and none is invented. A client that needs one re-fetches,
          // which it must do anyway to see what the winning write left.
          .andExpect(jsonPath("$.serverVersion").doesNotExist());

      // and: the refusal is still visible to an operator. Answering 409 in place of the 500 that
      // logged a trace would otherwise have made this path silent, and not every arrival is a
      // versioned write losing a race — an unversioned row deleted twice arrives the same way.
      assertThat(log.lines())
          .anyMatch(
              line ->
                  line.contains("/test-errors/optimistic-lock") && line.contains("unexpected row"));
      // and: the message rather than the stack, matching the other refusal that answers 409
      assertThat(log.events()).allMatch(event -> event.getThrowableProxy() == null);
    }
  }

  @Test
  void should_return429WithRetryAfter_when_rateLimited() throws Exception {
    // given / when / then: RFC 9110 makes Retry-After the whole point of a 429 — a document
    // that only said "back off" would not say for how long, and the header must agree with
    // the problem property rather than being derived twice
    mockMvc
        .perform(get("/test-errors/rate-limited"))
        .andExpect(status().isTooManyRequests())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(header().string("Retry-After", "600"))
        .andExpect(jsonPath("$.status").value(429))
        .andExpect(jsonPath("$.code").value("RATE_LIMITED"))
        .andExpect(jsonPath("$.title").value("Rate limited"))
        .andExpect(jsonPath("$.type").value("https://reprise.io/errors/rate-limited"))
        .andExpect(jsonPath("$.retryAfterSeconds").value(600))
        .andExpect(jsonPath("$.traceId").exists());
  }

  @Test
  void should_return409Problem_when_resourceIsDuplicate() throws Exception {
    // given / when / then
    mockMvc
        .perform(get("/test-errors/duplicate"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("DUPLICATE_RESOURCE"))
        .andExpect(jsonPath("$.serverVersion").doesNotExist());
  }

  @Test
  void should_return403Problem_when_featureFlagIsOff() throws Exception {
    // given / when / then
    mockMvc
        .perform(get("/test-errors/feature-disabled"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("FEATURE_DISABLED"))
        .andExpect(jsonPath("$.type").value("https://reprise.io/errors/feature-disabled"));
  }

  @Test
  void should_return403Problem_when_operationIsForbidden() throws Exception {
    // given / when / then
    mockMvc
        .perform(get("/test-errors/forbidden"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("INSUFFICIENT_SCOPE"));
  }

  @Test
  void should_return400Problem_when_requestIsInvalid() throws Exception {
    // given / when / then
    mockMvc
        .perform(get("/test-errors/invalid-request"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
  }

  @Test
  void should_return401WithoutLeakingCredentials_when_authenticationFails() throws Exception {
    // given / when / then: the thrown message names the account and must not be echoed
    mockMvc
        .perform(get("/test-errors/unauthenticated"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
        .andExpect(jsonPath("$.detail").value("Authentication is required"));
  }

  /**
   * Requirements 4.4 lists failed login attempts at WARN, and this is where the line is written:
   * the advice is the only layer that has the client address, the request URI and every refusal at
   * once. It sees more than login — the same exception answers a bad invitation, a spent refresh
   * token, a spent reset token and a wrong current password — so the line says "authentication"
   * rather than "login" and the URI says which endpoint refused.
   */
  @Test
  void should_warnWithTheUriAndTheClientAddress_when_authenticationIsRefused() throws Exception {
    // given
    try (CapturedLog log = CapturedLog.raisingToDebug("com.reprise")) {
      // when
      mockMvc
          .perform(get("/test-errors/refused").with(fromClient("203.0.113.7")))
          .andExpect(status().isUnauthorized())
          .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

      // then: one line, at WARN, naming the two facts an operator can act on
      assertThat(log.events())
          .filteredOn(event -> event.getLevel() == Level.WARN)
          .singleElement()
          .satisfies(
              event ->
                  assertThat(event.getFormattedMessage())
                      .contains("/test-errors/refused")
                      .contains("203.0.113.7"));
    }
  }

  /**
   * The three things the line may not carry, asserted together because they are one decision: a
   * refusal is logged as a refusal and nothing about it is described.
   */
  @Test
  void should_nameNeitherTheCauseNorTheSubmittedAddress_when_authenticationIsRefused()
      throws Exception {
    // given: the refusal as the worst-behaved call site could raise it
    try (CapturedLog log = CapturedLog.raisingToDebug("com.reprise")) {
      // when
      mockMvc
          .perform(get("/test-errors/refused").with(fromClient("203.0.113.7")))
          .andExpect(status().isUnauthorized());

      // then: not the address (Requirements 4.4, unqualified by level), not the exception's own
      // message — which is where a call site would put both the credential (constraint 17) and
      // the distinction between an unknown account and a wrong password (constraint 16) — and no
      // throwable, whose cause chain is the other place a submitted value hides.
      assertThat(log.lines()).noneMatch(line -> line.contains("ada@example.com"));
      assertThat(log.lines()).noneMatch(line -> line.contains("the password was wrong"));
      assertThat(log.events()).allMatch(event -> event.getThrowableProxy() == null);
    }
  }

  /**
   * The advice is only "the one place that sees every refusal" if the route that arrives wrapped is
   * one of them. {@code @ModelAttribute} instantiates a parameter object reflectively, so a refusal
   * from its constructor reaches the advice inside a {@link
   * org.springframework.beans.BeanInstantiationException} and is unwrapped there.
   */
  @Test
  void should_warnTheRefusal_when_itArrivesWrappedInAConstructionFailure() throws Exception {
    // given
    try (CapturedLog log = CapturedLog.raisingToDebug("com.reprise")) {
      // when
      mockMvc
          .perform(
              get("/test-errors/refusing-model-attribute")
                  .param("value", "9")
                  .with(fromClient("203.0.113.7")))
          .andExpect(status().isUnauthorized())
          .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

      // then
      assertThat(log.events())
          .filteredOn(event -> event.getLevel() == Level.WARN)
          .singleElement()
          .satisfies(
              event ->
                  assertThat(event.getFormattedMessage())
                      .contains("/test-errors/refusing-model-attribute"));
      assertThat(log.lines()).noneMatch(line -> line.contains("ada@example.com"));
    }
  }

  /**
   * A refusal is not a bug, so nothing else in the advice may raise it to a level an operator pages
   * on. The catch-all logs at ERROR and attaches the throwable; this one does neither.
   */
  @Test
  void should_notLogTheRefusalAtError_when_authenticationIsRefused() throws Exception {
    // given / when / then
    try (CapturedLog log = CapturedLog.raisingToDebug("com.reprise")) {
      mockMvc
          .perform(get("/test-errors/refused").with(fromClient("203.0.113.7")))
          .andExpect(status().isUnauthorized());

      assertThat(log.events()).noneMatch(event -> event.getLevel() == Level.ERROR);
    }
  }

  /**
   * The address the line names is {@code getRemoteAddr()} — the same source {@code AuthRateLimiter}
   * keys its client counter on, so the two warnings about one attacker agree. In production that is
   * the real caller only because {@code server.forward-headers-strategy} is set; behind Caddy
   * without it both lines would name the proxy.
   */
  private static RequestPostProcessor fromClient(String address) {
    return request -> {
      request.setRemoteAddr(address);
      return request;
    };
  }

  @Test
  void should_return403Problem_when_accessIsDenied() throws Exception {
    // given / when / then
    mockMvc
        .perform(get("/test-errors/access-denied"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("INSUFFICIENT_SCOPE"))
        .andExpect(jsonPath("$.detail").value("Operation is not permitted"));
  }

  @Test
  void should_return500WithoutLeakingDetail_when_exceptionIsUnexpected() throws Exception {
    // given / when / then: the message names internals and must never reach the client
    mockMvc
        .perform(get("/test-errors/boom"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
        .andExpect(jsonPath("$.detail").value("An unexpected error occurred"))
        .andExpect(jsonPath("$.detail").value(not(containsString("connection pool"))))
        .andExpect(jsonPath("$.traceId").exists());
  }

  @Test
  void should_return409NamingOnlyTheConstraint_when_aWriteViolatesADatabaseConstraint()
      throws Exception {
    // given: the violation as it really arrives — the submitted value inlined in the message by
    // PostgreSQL's Detail line, and again in the cause chain
    try (CapturedLog log = CapturedLog.raisingToDebug("com.reprise")) {
      // when
      mockMvc
          .perform(get("/test-errors/data-integrity"))
          .andExpect(status().isConflict())
          .andExpect(jsonPath("$.code").value("DUPLICATE_RESOURCE"))
          .andExpect(jsonPath("$.detail").value(not(containsString("ada@example.com"))))
          .andExpect(jsonPath("$.traceId").exists());

      // then: one line, naming the constraint and the path — the two facts an operator needs —
      // and neither the message nor the cause chain, which is where the submitted value is.
      // The catch-all handler below logs `e` itself, which is how an address reached a
      // production ERROR log against Requirements 4.4.
      assertThat(log.lines()).anyMatch(line -> line.contains("idx_users_email"));
      assertThat(log.lines()).noneMatch(line -> line.contains("ada@example.com"));
      assertThat(log.events()).allMatch(event -> event.getThrowableProxy() == null);
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"raw-unique", "wrapped-unique"})
  void should_return409_when_theDriverReportsAUniqueViolationAnywhereInTheCauseChain(String shape)
      throws Exception {
    // given: SQLState 23505 with no Hibernate exception carrying it
    try (CapturedLog log = CapturedLog.raisingToDebug("com.reprise")) {
      // when / then
      mockMvc
          .perform(get("/test-errors/data-integrity/" + shape))
          .andExpect(status().isConflict())
          .andExpect(jsonPath("$.code").value("DUPLICATE_RESOURCE"));
      assertThat(log.lines()).noneMatch(line -> line.contains("ada@example.com"));
      assertThat(log.events()).allMatch(event -> event.getThrowableProxy() == null);
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"no-sql-cause", "null-state"})
  void should_return500_when_noUniqueViolationStateCanBeRead(String shape) throws Exception {
    // given: a refusal whose kind the driver never stated
    // when / then: a conflict is a claim about the data, so it is not made on a guess
    mockMvc
        .perform(get("/test-errors/data-integrity/" + shape))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"));
  }

  @Test
  void should_listFieldViolations_when_requestBodyFailsValidation() throws Exception {
    // given
    String invalidPayload = "{\"name\":\"\",\"reps\":-1}";

    // when / then
    mockMvc
        .perform(
            post("/test-errors/validated-body")
                .contentType(MediaType.APPLICATION_JSON)
                .content(invalidPayload))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.detail").value("Request contains invalid fields"))
        .andExpect(jsonPath("$.errors.length()").value(2))
        .andExpect(jsonPath("$.errors[*].field").value(hasItem("name")))
        .andExpect(jsonPath("$.errors[*].field").value(hasItem("reps")))
        .andExpect(jsonPath("$.errors[0].message").exists());
  }

  @Test
  void should_listFieldViolations_when_constraintViolationEscapesTheServiceLayer()
      throws Exception {
    // given / when / then
    mockMvc
        .perform(get("/test-errors/constraint-violation"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.detail").value("Request contains invalid fields"))
        .andExpect(jsonPath("$.errors.length()").value(2))
        .andExpect(jsonPath("$.errors[*].field").value(hasItem("name")));
  }

  /**
   * A rule the framework cannot express, answered in the framework's own shape. Without the handler
   * that {@link FieldViolationException} adds, this falls through to the {@link RepriseException}
   * advice: the same 400, with the array missing and every index the server already knew about
   * collapsed into one detail string.
   */
  @Test
  void should_listEveryFieldViolation_when_aServiceRaisedThemItself() throws Exception {
    // given / when / then
    mockMvc
        .perform(get("/test-errors/field-violations"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.detail").value("Request contains invalid fields"))
        .andExpect(jsonPath("$.errors.length()").value(2))
        .andExpect(jsonPath("$.errors[0].field").value("exercises[1]"))
        .andExpect(jsonPath("$.errors[0].message").value("must carry exerciseId or customName"))
        .andExpect(jsonPath("$.errors[1].field").value("exercises[3].exerciseId"));
  }

  @Test
  void should_return400Problem_when_cursorLimitExceedsMaximum() throws Exception {
    // given / when / then: the exception is thrown during argument resolution, not in the body
    mockMvc
        .perform(get("/test-errors/cursor").param("limit", "201"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(400))
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.title").value("Validation failed"))
        .andExpect(jsonPath("$.type").value("https://reprise.io/errors/validation-failed"))
        .andExpect(jsonPath("$.instance").value("/test-errors/cursor"))
        .andExpect(jsonPath("$.detail").value("limit must not exceed 200"))
        .andExpect(jsonPath("$.traceId").exists());
  }

  @Test
  void should_applyDefaultLimit_when_limitParameterIsAbsent() throws Exception {
    // given / when / then
    mockMvc
        .perform(get("/test-errors/cursor"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.limit").value(50))
        .andExpect(jsonPath("$.cursor").doesNotExist());
  }

  @Test
  void should_omitNullFields_when_serialisingAResponse() throws Exception {
    // given / when / then: the API contract omits absent fields (nextCursor null means no
    // next page and simply is not there) — jsonPath's doesNotExist() cannot pin this,
    // because it also matches a field that is present with a null value
    mockMvc
        .perform(get("/test-errors/cursor"))
        .andExpect(status().isOk())
        .andExpect(content().string(not(containsString("\"cursor\""))));
  }

  @Test
  void should_return404Problem_when_pathMatchesNoHandler() throws Exception {
    // given / when / then: a typo in a URL is a client error, not a server failure
    mockMvc
        .perform(get("/test-errors/no-such-endpoint"))
        .andExpect(status().isNotFound())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"))
        .andExpect(jsonPath("$.traceId").exists());
  }

  @Test
  void should_return400Problem_when_requestBodyIsNotReadable() throws Exception {
    // given
    String malformedJson = "{\"name\": ";

    // when / then
    mockMvc
        .perform(
            post("/test-errors/validated-body")
                .contentType(MediaType.APPLICATION_JSON)
                .content(malformedJson))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.detail").value("The request could not be read"));
  }

  @Test
  void should_return400Problem_when_parameterHasTheWrongType() throws Exception {
    // given / when / then
    mockMvc
        .perform(get("/test-errors/cursor").param("limit", "many"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors.length()").value(1))
        .andExpect(jsonPath("$.errors[0].field").value("limit"));
  }

  @Test
  void should_return405WithAllowHeader_when_methodIsNotSupported() throws Exception {
    // given / when / then: RFC 9110 makes Allow mandatory on a 405, so the transport headers
    // Spring computed have to survive the translation into a problem document
    mockMvc
        .perform(post("/test-errors/not-found"))
        .andExpect(status().isMethodNotAllowed())
        .andExpect(header().string("Allow", containsString("GET")))
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(405))
        .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"))
        .andExpect(jsonPath("$.title").value("Method not allowed"))
        .andExpect(jsonPath("$.type").value("https://reprise.io/errors/method-not-allowed"))
        .andExpect(jsonPath("$.instance").value("/test-errors/not-found"))
        .andExpect(jsonPath("$.detail").exists())
        .andExpect(jsonPath("$.traceId").exists());
  }

  @Test
  void should_return415Problem_when_contentTypeIsUnsupported() throws Exception {
    // given / when / then
    mockMvc
        .perform(
            post("/test-errors/validated-body").contentType(MediaType.TEXT_PLAIN).content("name=x"))
        .andExpect(status().isUnsupportedMediaType())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"))
        .andExpect(jsonPath("$.type").value("https://reprise.io/errors/unsupported-media-type"))
        .andExpect(jsonPath("$.traceId").exists());
  }

  @Test
  void should_return406_when_noRepresentationIsAcceptable() throws Exception {
    // given / when / then: the client asked for a type nothing can produce, yet it still gets a
    // readable problem document — Spring writes a ProblemDetail body as problem+json without
    // re-running content negotiation against the Accept header that caused the failure
    mockMvc
        .perform(get("/test-errors/cursor").accept(MediaType.IMAGE_PNG))
        .andExpect(status().isNotAcceptable())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("NOT_ACCEPTABLE"))
        .andExpect(jsonPath("$.title").value("Not acceptable"))
        .andExpect(jsonPath("$.type").value("https://reprise.io/errors/not-acceptable"))
        .andExpect(jsonPath("$.traceId").exists());
  }

  @Test
  void should_nameTheMissingParameter_when_requiredParameterIsAbsent() throws Exception {
    // given / when / then
    mockMvc
        .perform(get("/test-errors/required-param"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.detail").value("Required parameter 'category' is missing"))
        .andExpect(jsonPath("$.errors.length()").value(1))
        .andExpect(jsonPath("$.errors[0].field").value("category"))
        .andExpect(jsonPath("$.errors[0].message").value("is required"));
  }

  @Test
  void should_return400_when_aRequiredHeaderIsAbsent() throws Exception {
    // given: BR-07 makes If-Match mandatory on every conditional write, so a client that forgets
    // one is an ordinary mistake rather than an exotic case. Until MissingRequestHeaderException
    // was named here it reached the catch-all below and answered 500 — a client fault reported as
    // a server one, and the one status a client can do nothing with.

    // when / then: the document is derived from the status, as it is for the other transport-level
    // refusals this handler answers, so the code is BAD_REQUEST rather than a domain ErrorCode
    mockMvc
        .perform(get("/test-errors/required-header"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("BAD_REQUEST"))
        .andExpect(jsonPath("$.type").value("https://reprise.io/errors/bad-request"))
        .andExpect(jsonPath("$.detail").value(containsString("If-Match")))
        .andExpect(jsonPath("$.traceId").exists());
  }

  @Test
  void should_logTheStackTrace_when_aPathVariableIsMissing() throws Exception {
    // given: MissingPathVariableException is the one member of the missing-value family whose
    // getStatusCode() is 500 rather than 400 — it means the controller and its URI template
    // disagree, which is a bug here and not a bad request. Naming the family's supertype on the
    // transport handler swept it up: that handler logs nothing, so the defect became a silent 500,
    // and answered a second code/type pair for a status this advice already had one for.
    try (CapturedLog log = CapturedLog.raisingToDebug("com.reprise")) {
      // when
      mockMvc
          .perform(get("/test-errors/missing-path-variable"))
          .andExpect(status().isInternalServerError())
          .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"));

      // then: on the catch-all's logging path, stack trace attached — the whole value of a 500
      // is the diagnosis it leaves behind, and there is no client-side signal to replace it
      assertThat(log.events())
          .anyMatch(
              event ->
                  event.getLevel() == Level.ERROR
                      && event.getThrowableProxy() != null
                      && event
                          .getThrowableProxy()
                          .getClassName()
                          .contains("MissingPathVariableException"));
    }
  }

  @Test
  void should_nameTheInvalidParameter_when_methodValidationFails() throws Exception {
    // given / when / then
    mockMvc
        .perform(get("/test-errors/validated-param").param("reps", "-1"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.detail").value("Request contains invalid fields"))
        .andExpect(jsonPath("$.errors.length()").value(1))
        .andExpect(jsonPath("$.errors[0].field").value("reps"))
        .andExpect(jsonPath("$.errors[0].message").value(containsString("greater than 0")));
  }

  @Test
  void should_return400Problem_when_cursorRequestIsBoundWithModelAttribute() throws Exception {
    // given / when / then: @ModelAttribute instantiates the record reflectively, so the
    // compact constructor's InvalidRequestException arrives wrapped in a
    // BeanInstantiationException — the advice unwraps it, because @ModelAttribute is the
    // idiomatic way to group query parameters and a 500 here would be a trap
    mockMvc
        .perform(get("/test-errors/cursor-model-attribute").param("limit", "201"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.detail").value("limit must not exceed 200"));
  }

  @Test
  void should_returnGeneric500_when_modelAttributeConstructionDecryptsAField() throws Exception {
    // Given: @ModelAttribute wraps the constructor failure in BeanInstantiationException.
    try (CapturedLog log = CapturedLog.raisingToDebug("com.reprise.exception")) {
      // When / Then
      mockMvc
          .perform(get("/test-errors/decrypting-model-attribute").param("value", "9"))
          .andExpect(status().isInternalServerError())
          .andExpect(jsonPath("$.code").value("FIELD_DECRYPTION_FAILED"));

      assertThat(log.events()).noneMatch(event -> event.getThrowableProxy() != null);
    }
  }

  @Test
  void should_return500_when_modelAttributeConstructorFailsWithoutADomainCause() throws Exception {
    // given / when / then: only a deliberate domain exception is unwrapped; a genuine
    // construction bug stays a 500 and keeps its stack trace in the log
    mockMvc
        .perform(get("/test-errors/exploding-model-attribute").param("value", "9"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"));
  }
}
