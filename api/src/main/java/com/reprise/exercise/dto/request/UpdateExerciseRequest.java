package com.reprise.exercise.dto.request;

import java.util.List;
import java.util.Set;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.fasterxml.jackson.annotation.JsonValue;
import com.reprise.exercise.ExerciseKind;

/**
 * Patches a user-owned exercise. A null field is left alone, which is why {@code name} carries no
 * {@code @NotBlank} — the null that means "do not change this" is exactly what it would reject.
 *
 * <p>A name that <em>is</em> sent meets the same rules a created one does, in the same place: the
 * service refuses one that folds to nothing or hides a character nobody can see, so a patch cannot
 * put a name into the table that a create could not.
 *
 * <p>Lists are emptied with {@code []}; nullable text fields are emptied by naming them in {@code
 * clearFields}. A field cannot be set and cleared in the same request.
 */
@ClearsOnlyUnsetExerciseFields
public record UpdateExerciseRequest(
    @Size(max = 160) String name,
    @Size(max = 20) String force,
    @Size(max = 20) String level,
    @Size(max = 20) String mechanic,
    @Size(max = 40) String equipment,
    @Size(max = 30) String category,
    List<@NotNull String> primaryMuscles,
    List<@NotNull String> secondaryMuscles,
    List<@NotNull String> instructions,
    ExerciseKind defaultKind,
    Set<@NotNull ClearableField> clearFields)
    implements ExerciseFields {

  /** Nullable text fields a patch may empty, by their JSON names. */
  public enum ClearableField {
    FORCE("force"),
    LEVEL("level"),
    MECHANIC("mechanic"),
    EQUIPMENT("equipment"),
    CATEGORY("category");

    private final String jsonName;

    ClearableField(String jsonName) {
      this.jsonName = jsonName;
    }

    @JsonValue
    public String jsonName() {
      return jsonName;
    }

    /** The value the same request gives this field, or {@code null} when it gives none. */
    Object valueIn(UpdateExerciseRequest request) {
      return switch (this) {
        case FORCE -> request.force();
        case LEVEL -> request.level();
        case MECHANIC -> request.mechanic();
        case EQUIPMENT -> request.equipment();
        case CATEGORY -> request.category();
      };
    }
  }
}
