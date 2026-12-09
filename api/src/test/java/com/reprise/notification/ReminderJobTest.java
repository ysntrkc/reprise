package com.reprise.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.reprise.common.util.UuidV7;

@ExtendWith(MockitoExtension.class)
class ReminderJobTest {

  // A Monday; the reminder below is due at 18:00 UTC that day
  private static final Instant OCCURRENCE = Instant.parse("2026-10-05T18:00:00Z");
  private static final Instant TWO_MINUTES_LATER = OCCURRENCE.plusSeconds(120);

  @Mock private ReminderRepository reminders;
  @Mock private PushSender sender;

  private final UUID user = UuidV7.generate();
  private Reminder reminder;

  @BeforeEach
  void setUp() {
    reminder = new Reminder();
    reminder.setId(UuidV7.generate());
    reminder.setUserId(user);
    reminder.setDaysOfWeek(List.of((short) 1));
    reminder.setTimeOfDay(LocalTime.of(18, 0));
    reminder.setTimezone("UTC");
    reminder.setEnabled(true);
    // saved well before the occurrence, as a reminder set up days ago would be
    reminder.setUpdatedAt(Instant.parse("2026-10-01T09:00:00Z"));
  }

  private ReminderJob job(Instant now, VapidProperties properties) {
    return new ReminderJob(
        new VapidKeys(properties), reminders, sender, Clock.fixed(now, ZoneOffset.UTC));
  }

  private ReminderJob enabledJob(Instant now) throws Exception {
    return job(now, VapidTestKeys.properties(VapidTestKeys.generate()));
  }

  @Test
  void should_doNothing_when_noKeysAreConfigured() {
    // given
    ReminderJob job = job(TWO_MINUTES_LATER, new VapidProperties("", "", ""));

    // when
    job.sweep();

    // then
    verifyNoInteractions(reminders, sender);
  }

  @Test
  void should_claimTheOccurrenceAndSend_when_aReminderIsDue() throws Exception {
    // given
    given(reminders.findSendable()).willReturn(List.of(reminder));
    given(reminders.claim(reminder.getId(), OCCURRENCE, reminder.getUpdatedAt())).willReturn(1);

    // when
    enabledJob(TWO_MINUTES_LATER).sweep();

    // then
    verify(sender).sendToUser(user, PushMessage.reminder(null));
  }

  @Test
  void should_notSend_when_anotherRunAlreadyClaimedTheOccurrence() throws Exception {
    // given: the conditional update touches no row
    given(reminders.findSendable()).willReturn(List.of(reminder));
    given(reminders.claim(reminder.getId(), OCCURRENCE, reminder.getUpdatedAt())).willReturn(0);

    // when
    enabledJob(TWO_MINUTES_LATER).sweep();

    // then
    verify(sender, never()).sendToUser(any(), any());
  }

  @Test
  void should_notSendAndCarryTheSelectedRevision_when_theClaimIsRefused() throws Exception {
    // Given: a disabled or edited row must refuse the selected revision in the database.
    given(reminders.findSendable()).willReturn(List.of(reminder));

    // When
    enabledJob(TWO_MINUTES_LATER).sweep();

    // Then
    var claim =
        mockingDetails(reminders).getInvocations().stream()
            .filter(call -> call.getMethod().getName().equals("claim"))
            .findFirst()
            .orElseThrow();
    assertThat(claim.getArguments())
        .containsExactly(reminder.getId(), OCCURRENCE, reminder.getUpdatedAt());
    verifyNoInteractions(sender);
  }

  @Test
  void should_notEvenClaim_when_nothingIsDue() throws Exception {
    // given: eleven minutes late is past the grace window, so downtime causes no burst
    given(reminders.findSendable()).willReturn(List.of(reminder));

    // when
    enabledJob(OCCURRENCE.plusSeconds(11 * 60)).sweep();

    // then
    verify(reminders, never()).claim(any(), any(), any());
    verify(sender, never()).sendToUser(any(), any());
  }

  @Test
  void should_carryTheRemindersOwnMessage_when_itHasOne() throws Exception {
    // given
    reminder.setMessage("Leg day");
    given(reminders.findSendable()).willReturn(List.of(reminder));
    given(reminders.claim(reminder.getId(), OCCURRENCE, reminder.getUpdatedAt())).willReturn(1);

    // when
    enabledJob(TWO_MINUTES_LATER).sweep();

    // then
    verify(sender).sendToUser(user, PushMessage.reminder("Leg day"));
  }

  @Test
  void should_remindTheNextUser_when_oneReminderIsBroken() throws Exception {
    // given: a zone the database holds but the JDK no longer knows
    Reminder broken = new Reminder();
    broken.setId(UuidV7.generate());
    broken.setUserId(UuidV7.generate());
    broken.setDaysOfWeek(List.of((short) 1));
    broken.setTimeOfDay(LocalTime.of(18, 0));
    broken.setTimezone("Not/AZone");
    broken.setEnabled(true);
    given(reminders.findSendable()).willReturn(List.of(broken, reminder));
    given(reminders.claim(reminder.getId(), OCCURRENCE, reminder.getUpdatedAt())).willReturn(1);

    // when
    enabledJob(TWO_MINUTES_LATER).sweep();

    // then
    verify(sender).sendToUser(user, PushMessage.reminder(null));
  }
}
