package com.reprise.notification;

import java.time.DateTimeException;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.common.util.UuidV7;
import com.reprise.exception.DuplicateResourceException;
import com.reprise.exception.FieldViolationException;
import com.reprise.exception.FieldViolationException.FieldViolation;
import com.reprise.exception.ResourceNotFoundException;

import lombok.RequiredArgsConstructor;

/**
 * The caller's reminders. Every read and write is keyed by the owner, so another user's id is the
 * same 404 as one that never existed.
 */
@Service
@RequiredArgsConstructor
class ReminderService {

  private final ReminderRepository reminders;

  @Transactional(readOnly = true)
  List<ReminderResponse> list(UUID userId) {
    return reminders.findByUserIdOrderByCreatedAt(userId).stream()
        .map(ReminderResponse::from)
        .toList();
  }

  @Transactional
  ReminderResponse create(UUID userId, ReminderRequest request) {
    List<FieldViolation> missing = new ArrayList<>();
    require(request.daysOfWeek() != null, "daysOfWeek", missing);
    require(request.timeOfDay() != null, "timeOfDay", missing);
    require(request.timeZone() != null, "timeZone", missing);
    if (!missing.isEmpty()) {
      throw new FieldViolationException(missing);
    }
    if (reminders.existsByUserId(userId)) {
      throw new DuplicateResourceException("You already have a reminder; edit it instead");
    }
    Reminder reminder = new Reminder();
    reminder.setId(UuidV7.generate());
    reminder.setUserId(userId);
    reminder.setEnabled(request.enabled() == null || request.enabled());
    apply(reminder, request);
    try {
      // flushed here so a lost race surfaces below, not at commit where nothing can translate it
      reminders.saveAndFlush(reminder);
    } catch (DataIntegrityViolationException e) {
      // the one constraint a validated reminder can still break is one-per-account
      throw new DuplicateResourceException("You already have a reminder; edit it instead");
    }
    return ReminderResponse.from(reminder);
  }

  /** Changes only the fields the request carries. */
  @Transactional
  ReminderResponse update(UUID userId, UUID id, ReminderRequest request) {
    Reminder reminder = owned(userId, id);
    if (request.enabled() != null) {
      reminder.setEnabled(request.enabled());
    }
    apply(reminder, request);
    return ReminderResponse.from(reminder);
  }

  @Transactional
  void delete(UUID userId, UUID id) {
    reminders.delete(owned(userId, id));
  }

  private Reminder owned(UUID userId, UUID id) {
    return reminders
        .findByIdAndUserId(id, userId)
        .orElseThrow(() -> new ResourceNotFoundException("No such reminder"));
  }

  private static void apply(Reminder reminder, ReminderRequest request) {
    if (request.timeZone() != null) {
      reminder.setTimezone(zone(request.timeZone()));
    }
    if (request.daysOfWeek() != null) {
      reminder.setDaysOfWeek(
          request.daysOfWeek().stream().distinct().sorted().map(Integer::shortValue).toList());
    }
    if (request.timeOfDay() != null) {
      reminder.setTimeOfDay(LocalTime.parse(request.timeOfDay()));
    }
  }

  private static String zone(String id) {
    try {
      return ZoneId.of(id).getId();
    } catch (DateTimeException e) {
      throw new FieldViolationException(
          List.of(
              new FieldViolation("timeZone", "must be an IANA time zone such as Europe/Istanbul")));
    }
  }

  private static void require(boolean present, String field, List<FieldViolation> missing) {
    if (!present) {
      missing.add(new FieldViolation(field, "is required"));
    }
  }
}
