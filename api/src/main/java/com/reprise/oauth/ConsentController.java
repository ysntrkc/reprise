package com.reprise.oauth;

import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.annotation.CurrentSecurityContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.reprise.exception.ForbiddenOperationException;
import com.reprise.oauth.dto.ApproveRequest;
import com.reprise.oauth.dto.AuthorizationRequestResponse;
import com.reprise.oauth.dto.ConsentRedirectResponse;
import com.reprise.security.CurrentUser;
import com.reprise.security.JwtCredentialStamp;

import lombok.RequiredArgsConstructor;

/**
 * The consent API the PWA calls. Signed-in users only: an API token is refused by the route table.
 */
@RestController
@RequestMapping("/api/v1/oauth/requests")
@RequiredArgsConstructor
class ConsentController {

  private final ConsentService service;

  @GetMapping("/{id}")
  ResponseEntity<AuthorizationRequestResponse> describe(
      @PathVariable String id, @AuthenticationPrincipal CurrentUser currentUser) {
    return noStore(service.describe(id, CurrentUser.require(currentUser).userId()));
  }

  @PostMapping("/{id}/approve")
  ResponseEntity<ConsentRedirectResponse> approve(
      @PathVariable String id,
      @Valid @RequestBody ApproveRequest body,
      @AuthenticationPrincipal CurrentUser currentUser,
      @CurrentSecurityContext(expression = "authentication") Authentication authentication) {
    UUID userId = CurrentUser.require(currentUser).userId();
    if (authentication == null
        || !(authentication.getDetails() instanceof JwtCredentialStamp stamp)) {
      throw new ForbiddenOperationException("Operation is not permitted");
    }
    return noStore(service.approve(id, userId, stamp.epochMicros(), body.scopes()));
  }

  @PostMapping("/{id}/deny")
  ResponseEntity<ConsentRedirectResponse> deny(
      @PathVariable String id, @AuthenticationPrincipal CurrentUser currentUser) {
    return noStore(service.deny(id, CurrentUser.require(currentUser).userId()));
  }

  private static <T> ResponseEntity<T> noStore(T body) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
  }
}
