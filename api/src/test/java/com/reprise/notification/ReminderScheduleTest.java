package com.reprise.notification;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.reprise.notification.ReminderSchedule.Plan;

class ReminderScheduleTest {

  private static final ZoneId ISTANBUL = ZoneId.of("Europe/Istanbul");
  private static final ZoneId LONDON = ZoneId.of("Europe/London");
  private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");
  // updatedAt well before every occurrence in these tests
  private static final Instant LONG_AGO = Instant.parse("2026-01-01T00:00:00Z");

  private static Plan plan(
      List<Integer> days, String time, ZoneId zone, Instant lastSentAt, Instant updatedAt) {
    return new Plan(days, LocalTime.parse(time), zone, lastSentAt, updatedAt);
  }

  // 2026-10-19 is a Monday
  @Test
  void should_fireAtTheLocalTimeInUtc_when_aMondayEveningReminderIsInIstanbul() {
    // given: Monday 18:00 at UTC+3 is 15:00Z
    Plan reminder = plan(List.of(1), "18:00", ISTANBUL, null, LONG_AGO);

    // when / then
    assertThat(ReminderSchedule.due(reminder, Instant.parse("2026-10-19T14:59:59Z"))).isEmpty();
    assertThat(ReminderSchedule.due(reminder, Instant.parse("2026-10-19T15:00:00Z")))
        .contains(Instant.parse("2026-10-19T15:00:00Z"));
    assertThat(ReminderSchedule.due(reminder, Instant.parse("2026-10-19T15:05:00Z")))
        .contains(Instant.parse("2026-10-19T15:00:00Z"));
  }

  @Test
  void should_notFire_when_theDayIsNotSelected() {
    // given: a Tuesday-only reminder, asked on the Monday
    Plan reminder = plan(List.of(2), "18:00", ISTANBUL, null, LONG_AGO);

    // when / then
    assertThat(ReminderSchedule.due(reminder, Instant.parse("2026-10-19T15:00:00Z"))).isEmpty();
  }

  @Test
  void should_notFireAgain_when_theOccurrenceWasAlreadySent() {
    // given
    Instant occurrence = Instant.parse("2026-10-19T15:00:00Z");
    Plan reminder = plan(List.of(1), "18:00", ISTANBUL, occurrence, LONG_AGO);

    // when / then
    assertThat(ReminderSchedule.due(reminder, occurrence.plusSeconds(60))).isEmpty();
  }

  @Test
  void should_notFire_when_theOccurrenceIsElevenMinutesLate() {
    // given: the scheduler was down; ten minutes of grace, so no burst after downtime
    Plan reminder = plan(List.of(1), "18:00", ISTANBUL, null, LONG_AGO);

    // when / then
    assertThat(ReminderSchedule.due(reminder, Instant.parse("2026-10-19T15:10:00Z"))).isPresent();
    assertThat(ReminderSchedule.due(reminder, Instant.parse("2026-10-19T15:11:00Z"))).isEmpty();
  }

  @Test
  void should_notFire_when_theReminderWasEditedAfterTheOccurrence() {
    // given: saved at 15:03, three minutes after 18:00 local; the occurrence was missed on purpose
    Instant occurrence = Instant.parse("2026-10-19T15:00:00Z");
    Plan edited = plan(List.of(1), "18:00", ISTANBUL, null, occurrence.plus(Duration.ofMinutes(3)));
    Plan editedBefore =
        plan(List.of(1), "18:00", ISTANBUL, null, occurrence.minus(Duration.ofMinutes(3)));

    // when / then
    assertThat(ReminderSchedule.due(edited, occurrence.plus(Duration.ofMinutes(5)))).isEmpty();
    assertThat(ReminderSchedule.due(editedBefore, occurrence.plus(Duration.ofMinutes(5))))
        .contains(occurrence);
  }

  @Test
  void should_notFire_when_noDayIsSelected() {
    // given
    Plan reminder = plan(List.of(), "18:00", ISTANBUL, null, LONG_AGO);

    // when / then
    assertThat(ReminderSchedule.due(reminder, Instant.parse("2026-10-19T15:00:00Z"))).isEmpty();
  }

  @Test
  void should_findTheOccurrenceOfThePreviousLocalDay_when_utcHasAlreadyRolledOver() {
    // given: Sunday 2026-01-11 23:55 in New York (EST, UTC-5) is Monday 04:55Z, so the local
    // date and the UTC date differ
    Plan reminder = plan(List.of(7), "23:55", NEW_YORK, null, LONG_AGO);

    // when / then
    assertThat(ReminderSchedule.due(reminder, Instant.parse("2026-01-12T05:00:00Z")))
        .contains(Instant.parse("2026-01-12T04:55:00Z"));
  }

  @Test
  void should_moveForward_when_theLocalTimeDoesNotExistInLondon() {
    // given: 2026-03-29 (a Sunday) clocks go 01:00 GMT -> 02:00 BST, so 01:30 does not exist and
    // becomes 02:30 BST = 01:30Z
    Plan reminder = plan(List.of(7), "01:30", LONDON, null, LONG_AGO);

    // when / then
    assertThat(ReminderSchedule.due(reminder, Instant.parse("2026-03-29T00:30:00Z"))).isEmpty();
    assertThat(ReminderSchedule.due(reminder, Instant.parse("2026-03-29T01:29:59Z"))).isEmpty();
    assertThat(ReminderSchedule.due(reminder, Instant.parse("2026-03-29T01:30:00Z")))
        .contains(Instant.parse("2026-03-29T01:30:00Z"));
  }

  @Test
  void should_fireOnce_when_theLocalTimeHappensTwiceInLondon() {
    // given: 2026-10-25 (a Sunday) clocks go 02:00 BST -> 01:00 GMT, so 01:30 happens at 00:30Z
    // and again at 01:30Z; only the first counts
    Plan beforeSend = plan(List.of(7), "01:30", LONDON, null, LONG_AGO);
    Instant first = Instant.parse("2026-10-25T00:30:00Z");

    // when / then: due at the first, and not at the second even if nothing was recorded
    assertThat(ReminderSchedule.due(beforeSend, first.plusSeconds(30))).contains(first);
    assertThat(ReminderSchedule.due(beforeSend, Instant.parse("2026-10-25T01:30:00Z"))).isEmpty();
    // and once sent, the repeat inside the grace window stays quiet
    Plan afterSend = plan(List.of(7), "01:30", LONDON, first, LONG_AGO);
    assertThat(ReminderSchedule.due(afterSend, first.plus(Duration.ofMinutes(5)))).isEmpty();
  }

  @Test
  void should_moveForward_when_theLocalTimeDoesNotExistInNewYork() {
    // given: 2026-03-08 (a Sunday) clocks go 02:00 EST -> 03:00 EDT; 02:30 becomes 03:30 EDT =
    // 07:30Z
    Plan reminder = plan(List.of(7), "02:30", NEW_YORK, null, LONG_AGO);

    // when / then
    assertThat(ReminderSchedule.due(reminder, Instant.parse("2026-03-08T07:29:00Z"))).isEmpty();
    assertThat(ReminderSchedule.due(reminder, Instant.parse("2026-03-08T07:30:00Z")))
        .contains(Instant.parse("2026-03-08T07:30:00Z"));
  }

  @Test
  void should_fireOnce_when_theLocalTimeHappensTwiceInNewYork() {
    // given: 2026-11-01 (a Sunday) clocks go 02:00 EDT -> 01:00 EST; 01:30 happens at 05:30Z and
    // again at 06:30Z
    Plan reminder = plan(List.of(7), "01:30", NEW_YORK, null, LONG_AGO);
    Instant first = Instant.parse("2026-11-01T05:30:00Z");

    // when / then
    assertThat(ReminderSchedule.due(reminder, first)).contains(first);
    assertThat(ReminderSchedule.due(reminder, Instant.parse("2026-11-01T06:30:00Z"))).isEmpty();
  }
}
