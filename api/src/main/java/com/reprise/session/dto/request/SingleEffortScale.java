package com.reprise.session.dto.request;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

/**
 * A set carries at most one of {@code rir}/{@code rpe} — the same judgement read from opposite ends
 * (RPE 8 is RIR 2), not two independent ratings. {@code chk_sets_effort_scale}
 * (V15__add_training_model_columns.sql:39) says the same thing at the table, but a reached CHECK
 * constraint surfaces as a 500 {@code INTERNAL_ERROR} for something the client could have been told
 * about with a 400 naming the set — the same wrong-status-for-the-wrong-reason {@link
 * ExerciseSetFields}'s own javadoc documents for its length bounds, and {@code
 * SessionPayloadRules#requireIdentified} documents for {@code chk_session_exercises_identity}.
 *
 * <p>A class-level constraint rather than a pair of per-field ones: which of {@code rir}/{@code
 * rpe} is present is not a property of either field alone, so no {@code @DecimalMin} or
 * {@code @Null} on one of them, considered by itself, could express it. {@code rpe}'s own 6–10
 * floor ({@code chk_sets_rpe}) is exactly the opposite case and is wired as
 * {@code @DecimalMin}/{@code @DecimalMax} directly on {@link ExerciseSetFields#rpe} instead.
 *
 * <p>Declared on {@link ExerciseSetFields} itself, so both {@code CreateSessionRequest.exercises}
 * and {@code ReplaceSessionRequest.exercises} reach it through the same {@code @Valid} cascade that
 * already reaches the per-field bounds — {@code WorkoutSessionController}'s
 * {@code @Valid @RequestBody}, and {@code SessionSyncHandler.bind}'s own {@code validator.validate}
 * for {@code POST /sync/push}, which runs the identical validator over the same object graph.
 * Nothing extra needed on either route for that reason.
 */
@Documented
@Constraint(validatedBy = SingleEffortScale.NotBothRirAndRpe.class)
@Target({ElementType.TYPE, ElementType.ANNOTATION_TYPE})
@Retention(RetentionPolicy.RUNTIME)
@interface SingleEffortScale {

  String message() default "must carry at most one of rir or rpe";

  Class<?>[] groups() default {};

  Class<? extends Payload>[] payload() default {};

  /** {@code null} is out of scope here: an absent set never reaches this validator at all. */
  class NotBothRirAndRpe implements ConstraintValidator<SingleEffortScale, ExerciseSetFields> {

    @Override
    public boolean isValid(ExerciseSetFields value, ConstraintValidatorContext context) {
      if (value == null) {
        return true;
      }
      return value.rir() == null || value.rpe() == null;
    }
  }
}
