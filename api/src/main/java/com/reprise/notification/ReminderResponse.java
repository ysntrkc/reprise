package com.reprise.notification;

import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;

record ReminderResponse(
    UUID id,
    List<Integer> daysOfWeek,
    @Schema(example = "18:00") String timeOfDay,
    String timeZone,
    boolean enabled) {

  private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

  static ReminderResponse from(Reminder reminder) {
    return new ReminderResponse(
        reminder.getId(),
        reminder.getDaysOfWeek().stream().map(Short::intValue).toList(),
        HH_MM.format(reminder.getTimeOfDay()),
        reminder.getTimezone(),
        reminder.isEnabled());
  }
}
