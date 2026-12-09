package com.reprise.notification;

import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.reprise.exception.FeatureDisabledException;
import com.reprise.security.CurrentUser;

import lombok.RequiredArgsConstructor;

/**
 * Web Push subscriptions and weekly reminders. Without VAPID keys, the Web Push routes ({@code
 * vapid-key}, {@code subscriptions}, and {@code test}) answer {@code 403 FEATURE_DISABLED}. {@code
 * TokenRouteScopes} rejects personal API tokens for all notification routes.
 */
@RestController
@RequestMapping("/api/v1/notifications")
@RequiredArgsConstructor
class NotificationController {

  private final VapidKeys keys;
  private final PushSubscriptionService subscriptions;
  private final ReminderService reminders;

  @GetMapping("/vapid-key")
  VapidKeyResponse vapidKey() {
    requireEnabled();
    return new VapidKeyResponse(keys.publicKeyBase64Url());
  }

  @GetMapping("/subscriptions")
  List<SubscriptionSummaryResponse> listSubscriptions(
      @AuthenticationPrincipal CurrentUser currentUser) {
    return subscriptions.list(enabledUser(currentUser));
  }

  @PostMapping("/subscriptions")
  @ResponseStatus(HttpStatus.CREATED)
  SubscriptionResponse subscribe(
      @AuthenticationPrincipal CurrentUser currentUser,
      @Valid @RequestBody CreateSubscriptionRequest request) {
    return new SubscriptionResponse(subscriptions.subscribe(enabledUser(currentUser), request));
  }

  @DeleteMapping("/subscriptions/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void unsubscribe(@AuthenticationPrincipal CurrentUser currentUser, @PathVariable UUID id) {
    subscriptions.unsubscribe(enabledUser(currentUser), id);
  }

  // The reminder schedule works without Web Push keys: the Android app fires it from its own
  // alarms.
  @GetMapping("/reminders")
  List<ReminderResponse> listReminders(@AuthenticationPrincipal CurrentUser currentUser) {
    return reminders.list(CurrentUser.require(currentUser).userId());
  }

  @PostMapping("/reminders")
  @ResponseStatus(HttpStatus.CREATED)
  ReminderResponse createReminder(
      @AuthenticationPrincipal CurrentUser currentUser,
      @Valid @RequestBody ReminderRequest request) {
    return reminders.create(CurrentUser.require(currentUser).userId(), request);
  }

  @PatchMapping("/reminders/{id}")
  ReminderResponse updateReminder(
      @AuthenticationPrincipal CurrentUser currentUser,
      @PathVariable UUID id,
      @Valid @RequestBody ReminderRequest request) {
    return reminders.update(CurrentUser.require(currentUser).userId(), id, request);
  }

  @DeleteMapping("/reminders/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void deleteReminder(@AuthenticationPrincipal CurrentUser currentUser, @PathVariable UUID id) {
    reminders.delete(CurrentUser.require(currentUser).userId(), id);
  }

  /** Sends the sample notification to the caller's own devices, so they see what arrives. */
  @PostMapping("/test")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void test(@AuthenticationPrincipal CurrentUser currentUser) {
    subscriptions.sendTest(enabledUser(currentUser));
  }

  private UUID enabledUser(CurrentUser currentUser) {
    requireEnabled();
    return CurrentUser.require(currentUser).userId();
  }

  private void requireEnabled() {
    if (!keys.enabled()) {
      throw new FeatureDisabledException("Reminders are not set up on this server");
    }
  }
}
