package com.reprise.notification;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Collection;
import java.util.Optional;

/**
 * When a weekly reminder is due. Pure: the caller supplies the clock reading, so a test can stand
 * on either side of a daylight-saving change.
 */
final class ReminderSchedule {

  /**
   * How late an occurrence may still fire. A scheduler that was down comes back to nothing rather
   * than to a burst of reminders for hours that are gone.
   */
  static final Duration GRACE = Duration.ofMinutes(10);

  // A weekly reminder's latest occurrence is never more than a week back.
  private static final int LOOKBACK_DAYS = 7;

  private ReminderSchedule() {}

  /**
   * One reminder's timing.
   *
   * @param daysOfWeek the days it repeats on, 1 = Monday to 7 = Sunday
   * @param timeOfDay local wall-clock time
   * @param zone the zone {@code timeOfDay} is read in
   * @param lastSentAt the occurrence last sent, or {@code null} if none yet
   * @param updatedAt when the reminder was last saved; an occurrence before it is not sent, so
   *     saving a reminder at 18:03 never fires the 18:00 it just passed
   */
  record Plan(
      Collection<Integer> daysOfWeek,
      LocalTime timeOfDay,
      ZoneId zone,
      Instant lastSentAt,
      Instant updatedAt) {}

  /**
   * The occurrence to send now, if there is one: the latest one at or before {@code now}, provided
   * it is newer than both {@code lastSentAt} and {@code updatedAt} and no more than {@link #GRACE}
   * ago. A time that does not exist on a clock-change day moves forward by the gap; a time that
   * happens twice counts the first.
   */
  static Optional<Instant> due(Plan plan, Instant now) {
    return latestOccurrence(plan, now)
        .filter(occurrence -> occurrence.isAfter(newest(plan.lastSentAt(), plan.updatedAt())))
        .filter(occurrence -> Duration.between(occurrence, now).compareTo(GRACE) <= 0);
  }

  private static Optional<Instant> latestOccurrence(Plan plan, Instant now) {
    LocalDate today = now.atZone(plan.zone()).toLocalDate();
    for (int back = 0; back <= LOOKBACK_DAYS; back++) {
      LocalDate day = today.minusDays(back);
      if (!plan.daysOfWeek().contains(day.getDayOfWeek().getValue())) {
        continue;
      }
      // ZonedDateTime.of resolves a gap forward and an overlap to the earlier offset
      Instant occurrence = ZonedDateTime.of(day, plan.timeOfDay(), plan.zone()).toInstant();
      if (!occurrence.isAfter(now)) {
        return Optional.of(occurrence);
      }
    }
    return Optional.empty();
  }

  private static Instant newest(Instant a, Instant b) {
    if (a == null) {
      return b == null ? Instant.MIN : b;
    }
    return b == null || a.isAfter(b) ? a : b;
  }
}
