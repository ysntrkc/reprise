package com.reprise.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import com.reprise.common.util.UuidV7;
import com.reprise.exception.DuplicateResourceException;
import com.reprise.exception.FieldViolationException;
import com.reprise.exception.ResourceNotFoundException;

@ExtendWith(MockitoExtension.class)
class ReminderServiceTest {

  @Mock private ReminderRepository reminders;

  private ReminderService service;
  private final UUID user = UuidV7.generate();

  @BeforeEach
  void setUp() {
    service = new ReminderService(reminders);
  }

  private Reminder stored(UUID owner) {
    Reminder reminder = new Reminder();
    reminder.setId(UuidV7.generate());
    reminder.setUserId(owner);
    reminder.setDaysOfWeek(List.of((short) 1, (short) 3));
    reminder.setTimeOfDay(LocalTime.of(18, 0));
    reminder.setTimezone("Europe/Istanbul");
    reminder.setEnabled(true);
    return reminder;
  }

  private static List<String> fields(Throwable thrown) {
    return ((FieldViolationException) thrown)
        .errors().stream().map(violation -> violation.get("field")).toList();
  }

  @Test
  void should_saveTheScheduleSortedAndDeduplicated_when_creating() {
    // given
    ReminderRequest request =
        new ReminderRequest(List.of(5, 1, 5, 3), "07:30", "Europe/Istanbul", null);

    // when
    ReminderResponse response = service.create(user, request);

    // then: days sort and collapse, and a reminder is on unless it says otherwise
    ArgumentCaptor<Reminder> saved = ArgumentCaptor.forClass(Reminder.class);
    verify(reminders).saveAndFlush(saved.capture());
    assertThat(saved.getValue().getUserId()).isEqualTo(user);
    assertThat(saved.getValue().getDaysOfWeek()).containsExactly((short) 1, (short) 3, (short) 5);
    assertThat(saved.getValue().getTimeOfDay()).isEqualTo(LocalTime.of(7, 30));
    assertThat(saved.getValue().getTimezone()).isEqualTo("Europe/Istanbul");
    assertThat(saved.getValue().isEnabled()).isTrue();
    assertThat(response.id()).isEqualTo(saved.getValue().getId());
    assertThat(response.daysOfWeek()).containsExactly(1, 3, 5);
    assertThat(response.timeOfDay()).isEqualTo("07:30");
    assertThat(response.timeZone()).isEqualTo("Europe/Istanbul");
    assertThat(response.enabled()).isTrue();
  }

  @Test
  void should_refuseToCreate_when_aScheduleFieldIsMissing() {
    // given
    ReminderRequest request = new ReminderRequest(null, null, null, true);

    // when / then
    assertThatThrownBy(() -> service.create(user, request))
        .isInstanceOf(FieldViolationException.class)
        .satisfies(
            thrown ->
                assertThat(fields(thrown))
                    .containsExactlyInAnyOrder("daysOfWeek", "timeOfDay", "timeZone"));
    verify(reminders, never()).saveAndFlush(any());
  }

  @Test
  void should_refuseTheZone_when_itIsNotAnIanaRegion() {
    // given
    ReminderRequest request = new ReminderRequest(List.of(1), "07:30", "Mars/Phobos", true);

    // when / then
    assertThatThrownBy(() -> service.create(user, request))
        .isInstanceOf(FieldViolationException.class)
        .satisfies(thrown -> assertThat(fields(thrown)).containsExactly("timeZone"));
    verify(reminders, never()).saveAndFlush(any());
  }

  @Test
  void should_refuseWithConflict_when_theCallerAlreadyHasAReminder() {
    // given: the account has exactly one reminder
    given(reminders.existsByUserId(user)).willReturn(true);
    ReminderRequest request = new ReminderRequest(List.of(1), "07:30", "UTC", true);

    // when / then
    assertThatThrownBy(() -> service.create(user, request))
        .isInstanceOf(DuplicateResourceException.class);
    verify(reminders, never()).saveAndFlush(any());
  }

  @Test
  void should_refuseWithConflict_when_aConcurrentCreateWonTheUniqueIndex() {
    // given: both requests passed the existence check, and the index refuses the second insert
    given(reminders.saveAndFlush(any(Reminder.class)))
        .willThrow(new DataIntegrityViolationException("duplicate key"));
    ReminderRequest request = new ReminderRequest(List.of(1), "07:30", "UTC", true);

    // when / then
    assertThatThrownBy(() -> service.create(user, request))
        .isInstanceOf(DuplicateResourceException.class);
  }

  @Test
  void should_changeOnlyTheFieldsSent_when_patching() {
    // given
    Reminder reminder = stored(user);
    given(reminders.findByIdAndUserId(reminder.getId(), user)).willReturn(Optional.of(reminder));

    // when: the on/off switch alone
    ReminderResponse response =
        service.update(user, reminder.getId(), new ReminderRequest(null, null, null, false));

    // then
    assertThat(reminder.isEnabled()).isFalse();
    assertThat(reminder.getDaysOfWeek()).containsExactly((short) 1, (short) 3);
    assertThat(reminder.getTimeOfDay()).isEqualTo(LocalTime.of(18, 0));
    assertThat(reminder.getTimezone()).isEqualTo("Europe/Istanbul");
    assertThat(response.enabled()).isFalse();
    assertThat(response.daysOfWeek()).containsExactly(1, 3);
  }

  @Test
  void should_replaceTheScheduleFields_when_patchingThemAll() {
    // given
    Reminder reminder = stored(user);
    given(reminders.findByIdAndUserId(reminder.getId(), user)).willReturn(Optional.of(reminder));

    // when
    service.update(
        user, reminder.getId(), new ReminderRequest(List.of(7, 6), "06:05", "UTC", true));

    // then
    assertThat(reminder.getDaysOfWeek()).containsExactly((short) 6, (short) 7);
    assertThat(reminder.getTimeOfDay()).isEqualTo(LocalTime.of(6, 5));
    assertThat(reminder.getTimezone()).isEqualTo("UTC");
  }

  @Test
  void should_answerNotFound_when_patchingAnotherUsersReminder() {
    // given: the repository is asked for (id, caller) and finds nothing
    UUID someoneElses = UuidV7.generate();
    given(reminders.findByIdAndUserId(someoneElses, user)).willReturn(Optional.empty());

    // when / then
    assertThatThrownBy(
            () -> service.update(user, someoneElses, new ReminderRequest(null, null, null, false)))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void should_listOnlyTheCallersReminders_when_listing() {
    // given
    Reminder mine = stored(user);
    given(reminders.findByUserIdOrderByCreatedAt(user)).willReturn(List.of(mine));

    // when
    List<ReminderResponse> listed = service.list(user);

    // then
    assertThat(listed).extracting(ReminderResponse::id).containsExactly(mine.getId());
  }

  @Test
  void should_deleteTheCallersReminder_when_deleting() {
    // given
    Reminder mine = stored(user);
    given(reminders.findByIdAndUserId(mine.getId(), user)).willReturn(Optional.of(mine));

    // when
    service.delete(user, mine.getId());

    // then
    verify(reminders).delete(mine);
  }

  @Test
  void should_answerNotFoundAndKeepTheRow_when_deletingAnotherUsersReminder() {
    // given
    UUID someoneElses = UuidV7.generate();
    given(reminders.findByIdAndUserId(someoneElses, user)).willReturn(Optional.empty());

    // when / then
    assertThatThrownBy(() -> service.delete(user, someoneElses))
        .isInstanceOf(ResourceNotFoundException.class);
    verify(reminders, never()).delete(any());
  }
}
