package com.reprise.notification;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.reprise.account.AccountPurger;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Component
@RequiredArgsConstructor
@Slf4j
class NotificationAccountPurger implements AccountPurger {

  private final NotificationPurgeRepository notifications;

  @Override
  public int order() {
    return 7;
  }

  @Override
  public int purgeUser(UUID userId) {
    int reminderCount = notifications.deleteReminders(userId);
    log.info("userId={} table=reminders rowCount={}", userId, reminderCount);
    int subscriptionCount = notifications.deleteSubscriptions(userId);
    log.info("userId={} table=push_subscriptions rowCount={}", userId, subscriptionCount);
    return reminderCount + subscriptionCount;
  }
}
