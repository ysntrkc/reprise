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
 * A patch may give a field a value or clear it, never both: "last one wins" would make the
 * request's meaning depend on an ordering the JSON object does not have. Each conflicting field is
 * reported under its own name, so the 400 says which one.
 *
 * <p>A class-level constraint rather than a per-field one: whether a field is also named in {@code
 * clearFields} is not a property of the field alone. Declared on {@link PatchSessionRequest}, whose
 * {@code @Valid @RequestBody} on {@code PATCH /workout-sessions/{id}} reaches it.
 */
@Documented
@Constraint(validatedBy = ClearsOnlyUnsetFields.Validator.class)
@Target({ElementType.TYPE, ElementType.ANNOTATION_TYPE})
@Retention(RetentionPolicy.RUNTIME)
@interface ClearsOnlyUnsetFields {

  String message() default "cannot be set and cleared in the same request";

  Class<?>[] groups() default {};

  Class<? extends Payload>[] payload() default {};

  /**
   * {@code null} is out of scope here: an absent request or an absent list has nothing to clash.
   */
  class Validator implements ConstraintValidator<ClearsOnlyUnsetFields, PatchSessionRequest> {

    @Override
    public boolean isValid(PatchSessionRequest value, ConstraintValidatorContext context) {
      if (value == null || value.clearFields() == null) {
        return true;
      }
      boolean valid = true;
      for (PatchSessionRequest.ClearableField field : value.clearFields()) {
        if (field != null && field.valueIn(value) != null) {
          if (valid) {
            context.disableDefaultConstraintViolation();
          }
          context
              .buildConstraintViolationWithTemplate(context.getDefaultConstraintMessageTemplate())
              .addPropertyNode(field.jsonName())
              .addConstraintViolation();
          valid = false;
        }
      }
      return valid;
    }
  }
}
