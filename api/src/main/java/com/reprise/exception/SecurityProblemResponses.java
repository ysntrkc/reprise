package com.reprise.exception;

import java.io.IOException;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;

import tools.jackson.databind.ObjectMapper;

/**
 * Renders the security chain's own rejections as RFC 9457 documents. The chain answers before the
 * dispatcher runs, so {@code GlobalExceptionHandler} never sees these requests — without this class
 * the API's first response to an unauthenticated client was an empty 403 with no content type,
 * unlike every other error in the system. Lives in this package so the problem factory can stay
 * package-private; {@code SecurityConfig} wires it in by its two interfaces.
 */
@Component
class SecurityProblemResponses implements AuthenticationEntryPoint, AccessDeniedHandler {

  private final ObjectMapper objectMapper;

  SecurityProblemResponses(ObjectMapper objectMapper) {
    this.objectMapper = objectMapper;
  }

  /** Anonymous and rejected: the missing ingredient is authentication, so the answer is 401. */
  @Override
  public void commence(
      HttpServletRequest request, HttpServletResponse response, AuthenticationException exception)
      throws IOException {
    write(response, ErrorCode.UNAUTHENTICATED, "Authentication is required", request);
  }

  /**
   * Authenticated but still rejected: renders {@link ErrorCode#FEATURE_DISABLED} when a token holds
   * the write scope but the {@code mcp-write-tools} switch is off (indicated by request attribute
   * {@code reprise.featureDisabled}); otherwise renders {@link ErrorCode#INSUFFICIENT_SCOPE}
   * because the principal lacks the authority. The answer is 403.
   */
  @Override
  public void handle(
      HttpServletRequest request, HttpServletResponse response, AccessDeniedException exception)
      throws IOException {
    ErrorCode code =
        Boolean.TRUE.equals(request.getAttribute("reprise.featureDisabled"))
            ? ErrorCode.FEATURE_DISABLED
            : ErrorCode.INSUFFICIENT_SCOPE;
    write(response, code, "Operation is not permitted", request);
  }

  private void write(
      HttpServletResponse response, ErrorCode code, String detail, HttpServletRequest request)
      throws IOException {
    ProblemDetail problem = ProblemDetailsFactory.of(code, detail, request.getRequestURI());
    response.setStatus(code.status());
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    objectMapper.writeValue(response.getWriter(), problem);
  }
}
