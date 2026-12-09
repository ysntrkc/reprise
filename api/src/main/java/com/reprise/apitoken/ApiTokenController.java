package com.reprise.apitoken;

import java.net.URI;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.annotation.CurrentSecurityContext;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.reprise.exception.ForbiddenOperationException;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.security.ApiTokenAuthentication;
import com.reprise.security.CurrentUser;
import com.reprise.security.FeatureProperties;
import com.reprise.security.JwtCredentialStamp;

import lombok.RequiredArgsConstructor;

/**
 * The API token management routes: list, create and revoke, plus {@code /current} for a token to
 * read its own metadata.
 *
 * <p>Every route but {@code /current} requires JWT authentication via {@link CurrentUser#require}.
 * An API token cannot manage API tokens. The plain token credential appears only in the {@code
 * POST} response; {@code GET} listings expose only display prefixes.
 */
@RestController
@RequestMapping("/api/v1/api-tokens")
@RequiredArgsConstructor
class ApiTokenController {

  private final ApiTokenService service;
  private final FeatureProperties features;

  @GetMapping
  List<ApiTokenResponse> list(@AuthenticationPrincipal CurrentUser currentUser) {
    UUID userId = CurrentUser.require(currentUser).userId();
    return service.list(userId).stream().map(ApiTokenResponse::from).toList();
  }

  /**
   * Describes the calling token, identified from the authentication and never from the request. A
   * JWT has no current token, so it gets 404.
   */
  @GetMapping("/current")
  CurrentApiTokenResponse current(
      @CurrentSecurityContext(expression = "authentication") Authentication authentication) {
    if (!(authentication instanceof ApiTokenAuthentication token)) {
      throw new ResourceNotFoundException("No current API token");
    }
    OAuthTokenInfo info = token.oauth();
    if (info != null) {
      return new CurrentApiTokenResponse(
          token.tokenId(),
          info.clientName(),
          info.tokenPrefix(),
          token.scopes().stream().toList(),
          info.expiresAt(),
          features.mcpWriteTools());
    }
    return service.current(token.tokenId(), features.mcpWriteTools());
  }

  @PostMapping
  // @ResponseStatus is for the published contract; springdoc documents 201 only with the
  // annotation.
  @ResponseStatus(HttpStatus.CREATED)
  ResponseEntity<CreatedApiTokenResponse> create(
      @AuthenticationPrincipal CurrentUser currentUser,
      @CurrentSecurityContext(expression = "authentication") Authentication authentication,
      @Valid @RequestBody CreateApiTokenRequest request) {
    UUID userId = CurrentUser.require(currentUser).userId();
    if (authentication == null
        || !(authentication.getDetails() instanceof JwtCredentialStamp stamp)) {
      throw new ForbiddenOperationException("Operation is not permitted");
    }
    CreatedToken created =
        service.create(
            userId, stamp.epochMicros(), request.name(), request.scopes(), request.expiresInDays());
    CreatedApiTokenResponse response = CreatedApiTokenResponse.from(created);
    return ResponseEntity.created(URI.create("/api/v1/api-tokens/" + response.id())).body(response);
  }

  @DeleteMapping("/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void revoke(@AuthenticationPrincipal CurrentUser currentUser, @PathVariable UUID id) {
    UUID userId = CurrentUser.require(currentUser).userId();
    service.revoke(userId, id);
  }
}
