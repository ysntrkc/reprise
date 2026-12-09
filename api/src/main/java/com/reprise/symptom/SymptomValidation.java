package com.reprise.symptom;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

import com.reprise.exception.FieldViolationException;
import com.reprise.exception.FieldViolationException.FieldViolation;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
class SymptomValidation {

  /** Allows any date that has begun in UTC+14 at the injected clock's instant. */
  private static final ZoneOffset LATEST_ZONE = ZoneOffset.ofHours(14);

  private final Clock clock;

  void entry(SymptomEntryPayload payload) {
    List<FieldViolation> errors = new ArrayList<>();
    LocalDate latestToday = LocalDate.ofInstant(clock.instant(), LATEST_ZONE);
    if (payload.occurredOn() == null || payload.occurredOn().isAfter(latestToday)) {
      errors.add(new FieldViolation("occurredOn", "must be today or earlier"));
    }
    region(errors, "bodyRegion", payload.bodyRegion(), true);
    Short severity = payload.severity();
    if (severity == null || severity < 0 || severity > 10) {
      errors.add(new FieldViolation("severity", "must be between 0 and 10"));
    }
    max(errors, "description", payload.description(), 2000);
    max(errors, "customExerciseName", payload.customExerciseName(), 120);
    if (payload.relatedExerciseId() != null && payload.customExerciseName() != null) {
      errors.add(new FieldViolation("customExerciseName", "cannot accompany relatedExerciseId"));
    }
    fail(errors);
  }

  void issue(SymptomIssuePayload payload) {
    List<FieldViolation> errors = new ArrayList<>();
    String title = payload.title();
    if (title == null || title.isBlank() || title.length() > 80) {
      errors.add(new FieldViolation("title", "must contain 1 to 80 characters"));
    }
    region(errors, "bodyRegion", payload.bodyRegion(), false);
    if (payload.openedOn() == null) {
      errors.add(new FieldViolation("openedOn", "is required"));
    }
    if (payload.openedOn() != null
        && payload.resolvedOn() != null
        && payload.resolvedOn().isBefore(payload.openedOn())) {
      errors.add(new FieldViolation("resolvedOn", "must not precede openedOn"));
    }
    fail(errors);
  }

  private static void region(
      List<FieldViolation> errors, String field, String value, boolean required) {
    if ((required || value != null) && !BodyRegion.isKnown(value)) {
      errors.add(new FieldViolation(field, "must be an approved body region"));
    }
  }

  private static void max(List<FieldViolation> errors, String field, String value, int limit) {
    if (value != null && value.length() > limit) {
      errors.add(new FieldViolation(field, "must be at most " + limit + " characters"));
    }
  }

  private static void fail(List<FieldViolation> errors) {
    if (!errors.isEmpty()) {
      throw new FieldViolationException(errors);
    }
  }
}
