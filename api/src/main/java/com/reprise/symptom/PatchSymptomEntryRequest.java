package com.reprise.symptom;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import jakarta.validation.constraints.NotNull;

import com.fasterxml.jackson.annotation.JsonValue;
import com.reprise.exception.FieldViolationException;
import com.reprise.exception.FieldViolationException.FieldViolation;

import io.swagger.v3.oas.annotations.media.Schema;

/** Merges onto the live entry; the resulting payload follows the same validation as sync. */
public record PatchSymptomEntryRequest(
    LocalDate occurredOn,
    String bodyRegion,
    Short severity,
    String description,
    UUID issueId,
    UUID relatedSessionId,
    UUID relatedExerciseId,
    String customExerciseName,
    @Schema(
            description =
                "Nullable fields to clear. Omitted or null values otherwise leave fields unchanged.")
        Set<@NotNull ClearableField> clearFields) {

  /** True when no field is set or cleared, so a write would only bump the version. */
  boolean changesNothing() {
    return Stream.of(
                occurredOn,
                bodyRegion,
                severity,
                description,
                issueId,
                relatedSessionId,
                relatedExerciseId,
                customExerciseName)
            .allMatch(Objects::isNull)
        && (clearFields == null || clearFields.isEmpty());
  }

  SymptomEntryPayload merge(SymptomEntry row) {
    return new SymptomEntryPayload(
        row.getId(),
        orCurrent(occurredOn, row.getOccurredOn()),
        orCurrent(bodyRegion, row.getBodyRegion()),
        orCurrent(severity, row.getSeverity()),
        mergeOptional(ClearableField.DESCRIPTION, description, row.getDescription()),
        mergeOptional(
            ClearableField.RELATED_SESSION_ID, relatedSessionId, row.getRelatedSessionId()),
        mergeOptional(
            ClearableField.RELATED_EXERCISE_ID, relatedExerciseId, row.getRelatedExerciseId()),
        mergeOptional(
            ClearableField.CUSTOM_EXERCISE_NAME, customExerciseName, row.getCustomExerciseName()),
        mergeOptional(ClearableField.ISSUE_ID, issueId, row.getIssueId()),
        null,
        null,
        null,
        null);
  }

  private <T> T mergeOptional(ClearableField field, T proposed, T current) {
    if (clearFields == null || !clearFields.contains(field)) {
      return orCurrent(proposed, current);
    }
    if (proposed != null) {
      throw new FieldViolationException(
          List.of(
              new FieldViolation(
                  field.jsonName(), "cannot be set and cleared in the same request")));
    }
    return null;
  }

  private static <T> T orCurrent(T proposed, T current) {
    return proposed == null ? current : proposed;
  }

  public enum ClearableField {
    DESCRIPTION("description"),
    ISSUE_ID("issueId"),
    RELATED_SESSION_ID("relatedSessionId"),
    RELATED_EXERCISE_ID("relatedExerciseId"),
    CUSTOM_EXERCISE_NAME("customExerciseName");

    private final String jsonName;

    ClearableField(String jsonName) {
      this.jsonName = jsonName;
    }

    @JsonValue
    public String jsonName() {
      return jsonName;
    }
  }
}
