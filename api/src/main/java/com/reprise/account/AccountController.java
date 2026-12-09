package com.reprise.account;

import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.reprise.security.AuthRateLimiter;
import com.reprise.security.CurrentUser;

import lombok.RequiredArgsConstructor;

/**
 * Handles account deletion scheduling and cancellation for the authenticated caller.
 *
 * <p>Deletion scheduling requires verifying the caller's current password. Like password changes,
 * the password verification is rate-limited on the caller's own user id before invoking the service
 * to prevent CPU saturation from deliberate parallel bcrypt hashing.
 *
 * <p>Cancellation requires no password and does not consume the caller's password verification
 * budget.
 */
@RestController
@RequestMapping("/api/v1/account")
@RequiredArgsConstructor
class AccountController {

  private final AccountDeletionService service;
  private final AuthRateLimiter rateLimiter;

  @PostMapping("/deletion")
  DeletionScheduleResponse request(
      @AuthenticationPrincipal CurrentUser currentUser, @Valid @RequestBody DeletionRequest body) {
    UUID userId = CurrentUser.require(currentUser).userId();
    rateLimiter.checkUser(userId);
    return service.request(userId, body.currentPassword());
  }

  @DeleteMapping("/deletion")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void cancel(@AuthenticationPrincipal CurrentUser currentUser) {
    service.cancel(CurrentUser.require(currentUser).userId());
  }
}
