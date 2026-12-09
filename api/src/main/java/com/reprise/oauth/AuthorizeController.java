package com.reprise.oauth;

import java.net.URI;
import java.util.Optional;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.reprise.security.AuthRateLimiter;

import io.swagger.v3.oas.annotations.Hidden;
import lombok.RequiredArgsConstructor;

/**
 * The OAuth authorization endpoint. It never shows a page: a request from an untrusted client gets
 * a plain 400 and no redirect; anything else is redirected to the PWA's consent route, or back to
 * the assistant with an error.
 *
 * <p>Hidden from the OpenAPI document: an RFC 6749/8414 protocol endpoint for third-party clients,
 * documented in docs/reprise-api-endpoints.md and not part of the app's REST contract.
 */
@Hidden
@RestController
@RequiredArgsConstructor
class AuthorizeController {

  private final ClientRegistry registry;
  private final ConsentService consent;
  private final OAuthProperties properties;
  private final AuthRateLimiter rateLimiter;

  @GetMapping("/api/v1/oauth/authorize")
  ResponseEntity<String> authorize(
      @RequestParam MultiValueMap<String, String> params, HttpServletRequest http) {
    rateLimiter.checkOAuthAuthorize(http.getRemoteAddr());
    VerifiedClient client;
    try {
      client = registry.verify(params.getFirst("client_id"), params.getFirst("redirect_uri"));
    } catch (UntrustedClientException e) {
      return ResponseEntity.badRequest()
          .contentType(MediaType.TEXT_PLAIN)
          .cacheControl(CacheControl.noStore())
          .body(e.getMessage());
    }
    Optional<String> problem = consent.problem(params);
    if (problem.isPresent()) {
      String target =
          Redirects.error(
              client.redirectUri(),
              problem.get(),
              describe(problem.get()),
              params.getFirst("state"),
              properties.issuerString());
      return found(target);
    }
    return found("/oauth/consent?request=" + consent.open(client, params));
  }

  private static ResponseEntity<String> found(String location) {
    return ResponseEntity.status(HttpStatus.FOUND)
        .location(URI.create(location))
        .cacheControl(CacheControl.noStore())
        .header("Referrer-Policy", "no-referrer")
        .build();
  }

  private static String describe(String error) {
    return switch (error) {
      case "unsupported_response_type" -> "Only response_type=code is supported";
      case "invalid_target" -> "The resource is not this server's MCP endpoint";
      default -> "A valid S256 code_challenge is required";
    };
  }
}
