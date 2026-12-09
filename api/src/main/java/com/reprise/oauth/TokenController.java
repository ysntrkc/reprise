package com.reprise.oauth;

import java.util.HashMap;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.reprise.oauth.dto.TokenResponse;
import com.reprise.security.AuthRateLimiter;

import io.swagger.v3.oas.annotations.Hidden;
import lombok.RequiredArgsConstructor;

/**
 * The OAuth token endpoint (RFC 6749 section 3.2), form-encoded only.
 *
 * <p>Hidden from the OpenAPI document: an RFC 6749/8414 protocol endpoint for third-party clients,
 * documented in docs/reprise-api-endpoints.md and not part of the app's REST contract.
 */
@Hidden
@RestController
@RequiredArgsConstructor
class TokenController {

  private final TokenService tokens;
  private final AuthRateLimiter rateLimiter;

  @PostMapping(path = "/api/v1/oauth/token", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
  ResponseEntity<TokenResponse> token(
      @RequestParam MultiValueMap<String, String> form, HttpServletRequest http) {
    rateLimiter.checkOAuthToken(http.getRemoteAddr());
    Map<String, String> params = singleValued(form, http.getQueryString());
    String grantType = params.get("grant_type");
    TokenResponse body =
        switch (grantType == null ? "" : grantType) {
          case "authorization_code" -> tokens.redeem(params);
          case "refresh_token" -> tokens.refresh(params);
          default ->
              throw new OAuthTokenException(
                  "unsupported_grant_type", "Use authorization_code or refresh_token", 400);
        };
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .header("Pragma", "no-cache")
        .body(body);
  }

  /**
   * Secrets must not travel in URLs, and a repeated parameter is ambiguous (RFC 6749 section 3.2).
   * A parameter sent empty is treated as omitted.
   */
  private static Map<String, String> singleValued(
      MultiValueMap<String, String> form, String queryString) {
    if (queryString != null && !queryString.isEmpty()) {
      throw new OAuthTokenException("invalid_request", "Parameters belong in the form body", 400);
    }
    Map<String, String> params = new HashMap<>();
    form.forEach(
        (name, values) -> {
          if (values.size() > 1) {
            throw new OAuthTokenException("invalid_request", "Repeated parameter: " + name, 400);
          }
          String value = values.isEmpty() ? null : values.get(0);
          if (value != null && !value.isEmpty()) {
            params.put(name, value);
          }
        });
    return params;
  }

  /** Local, so it outranks the global advice and keeps the RFC 6749 body shape. */
  @ExceptionHandler(OAuthTokenException.class)
  ResponseEntity<Map<String, String>> oauthError(OAuthTokenException e) {
    return ResponseEntity.status(e.status())
        .cacheControl(CacheControl.noStore())
        .header("Pragma", "no-cache")
        .body(Map.of("error", e.error(), "error_description", e.description()));
  }
}
