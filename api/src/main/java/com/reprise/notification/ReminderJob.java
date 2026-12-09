package com.reprise.notification;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

/**
 * Sends the weekly reminders that have come due. Each minute it looks at every switched-on reminder
 * of an account that is not waiting to be deleted, asks {@link ReminderSchedule} whether one is
 * due, and takes the occurrence with a conditional update before sending: of two runs in the same
 * minute, only the one whose update changes a row sends.
 *
 * <p>Not transactional, so no database transaction stays open while a push service answers. One
 * broken reminder is logged by id and skipped; the rest still go out.
 *
 * @implNote {@code public} for the same reason as the other jobs: a non-public method invites a
 *     later annotation that is silently ignored.
 */
@Component
@RequiredArgsConstructor
class ReminderJob {

  private static final Logger LOG = LoggerFactory.getLogger(ReminderJob.class);

  private final VapidKeys keys;
  private final ReminderRepository reminders;
  private final PushSender sender;
  private final Clock clock;

  /** Without keys the feature is off and there is nothing to do. */
  @Scheduled(cron = "${app.notifications.reminder-cron}", zone = "UTC")
  public void sweep() {
    if (!keys.enabled()) {
      return;
    }
    Instant now = clock.instant();
    for (Reminder reminder : reminders.findSendable()) {
      try {
        remind(reminder, now);
      } catch (RuntimeException failure) {
        LOG.error("Reminder {} failed ({})", reminder.getId(), failure.getClass().getSimpleName());
      }
    }
  }

  private void remind(Reminder reminder, Instant now) {
    ReminderSchedule.due(plan(reminder), now)
        .filter(
            occurrence ->
                reminders.claim(reminder.getId(), occurrence, reminder.getUpdatedAt()) == 1)
        .ifPresent(
            occurrence ->
                sender.sendToUser(
                    reminder.getUserId(), PushMessage.reminder(reminder.getMessage())));
  }

  private static ReminderSchedule.Plan plan(Reminder reminder) {
    return new ReminderSchedule.Plan(
        reminder.getDaysOfWeek().stream().map(Short::intValue).toList(),
        reminder.getTimeOfDay(),
        ZoneId.of(reminder.getTimezone()),
        reminder.getLastSentAt(),
        reminder.getUpdatedAt());
  }
}
