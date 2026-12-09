package com.reprise.user;

import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.reprise.security.AuthRateLimiter;
import com.reprise.security.CurrentUser;
import com.reprise.user.dto.request.ChangePasswordRequest;
import com.reprise.user.dto.request.UpdateProfileRequest;
import com.reprise.user.dto.response.UserResponse;

import lombok.RequiredArgsConstructor;

/**
 * Every route here is {@code /me}: the account acted on is the authenticated principal's, and there
 * is no path variable or parameter with which to name another. That is the authorisation rule, and
 * it is enforced by the shape of the API rather than by a check somebody could forget.
 *
 * <p>Every route also takes its principal through {@link CurrentUser#require}: the argument
 * resolver answers null for a principal of another type rather than failing, so a dereference here
 * was a 500 for a caller the chain had admitted.
 */
@RestController
@RequestMapping("/api/v1/users")
@RequiredArgsConstructor
class UserController {

  private final UserService userService;
  private final AuthRateLimiter rateLimiter;

  @GetMapping("/me")
  UserResponse me(@AuthenticationPrincipal CurrentUser currentUser) {
    return userService.profile(CurrentUser.require(currentUser).userId());
  }

  /** PATCH and not PUT: a field the body omits is left alone, never blanked. */
  @PatchMapping("/me")
  UserResponse updateMe(
      @AuthenticationPrincipal CurrentUser currentUser,
      @Valid @RequestBody UpdateProfileRequest request) {
    return userService.updateProfile(CurrentUser.require(currentUser).userId(), request);
  }

  /**
   * PUT and not PATCH: a password is replaced whole, and the request carries the current one as
   * well, so it is not a partial update of anything.
   *
   * <p>Limited, and limited on the caller's own id. The request is authenticated, so {@code
   * getRemoteAddr()} is the wrong bucket in both directions — one office NAT would share a budget
   * between people who never spent it, and one caller with several addresses would have none. What
   * the limit buys is not really protection from guessing (the caller already holds a token for
   * this account, and {@code currentPassword} is bcrypt at strength 12 against a twelve-character
   * floor) but protection from the hash itself: calling a deliberately expensive function in
   * parallel is a cheap way to saturate a single-VPS deployment.
   *
   * <p>Checked before the service, so a refused request costs a map lookup rather than the hash.
   */
  @PutMapping("/me/password")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void changePassword(
      @AuthenticationPrincipal CurrentUser currentUser,
      @Valid @RequestBody ChangePasswordRequest request) {
    UUID userId = CurrentUser.require(currentUser).userId();
    rateLimiter.checkUser(userId);
    userService.changePassword(userId, request);
  }
}
