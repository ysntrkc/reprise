package com.reprise.measurement.dto.request;

import static java.lang.annotation.ElementType.ANNOTATION_TYPE;
import static java.lang.annotation.ElementType.TYPE;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

/**
 * The two {@link SaveBodyMeasurementRequest} rules that read more than one field at a time: a
 * measurement may not be dated after today in UTC+14 (the clients judge "today" in their own zone),
 * and a row must carry at least one measured value.
 *
 * <p>A note is not a measurement. Without this constraint a request with nothing but {@code note}
 * set would pass every per-field annotation — they are all optional — and store a row the series
 * endpoint would then have to skip.
 *
 * <p><b>"Today" comes from the injected {@link Clock}, never from {@code LocalDate.now()}.</b>
 * Spring's {@code LocalValidatorFactoryBean} builds constraint validators through the application
 * bean factory, so this validator's single constructor receives the {@code Clock} bean {@code
 * JpaConfig} declares, and a test can freeze it by supplying its own {@code
 * ConstraintValidatorFactory}.
 */
@Target({TYPE, ANNOTATION_TYPE})
@Retention(RUNTIME)
@Documented
@Constraint(validatedBy = ValidBodyMeasurement.Validator.class)
public @interface ValidBodyMeasurement {

  String message() default "body measurement is invalid";

  Class<?>[] groups() default {};

  Class<? extends Payload>[] payload() default {};

  /** Checks both cross-field rules, reporting each against the field a client can act on. */
  final class Validator
      implements ConstraintValidator<ValidBodyMeasurement, SaveBodyMeasurementRequest> {

    private static final ZoneOffset LATEST_ZONE = ZoneOffset.ofHours(14);

    private final Clock clock;

    public Validator(Clock clock) {
      this.clock = clock;
    }

    @Override
    public boolean isValid(SaveBodyMeasurementRequest request, ConstraintValidatorContext context) {
      if (request == null) {
        return true;
      }
      context.disableDefaultConstraintViolation();
      boolean dateValid = validateDate(request, context);
      boolean valueValid = validateMeasuredValues(request, context);
      return dateValid && valueValid;
    }

    private boolean validateDate(
        SaveBodyMeasurementRequest request, ConstraintValidatorContext context) {
      // Any date that has begun somewhere: the phone judges "today" in its own zone, up to UTC+14.
      LocalDate latestToday = LocalDate.ofInstant(clock.instant(), LATEST_ZONE);
      if (request.measuredOn() == null || !request.measuredOn().isAfter(latestToday)) {
        return true;
      }
      violation(context, "measuredOn", "must not be in the future");
      return false;
    }

    private static boolean validateMeasuredValues(
        SaveBodyMeasurementRequest request, ConstraintValidatorContext context) {
      if (request.hasMeasuredValue()) {
        return true;
      }
      violation(context, "measuredValues", "at least one measured value is required");
      return false;
    }

    private static void violation(
        ConstraintValidatorContext context, String field, String message) {
      context
          .buildConstraintViolationWithTemplate(message)
          .addPropertyNode(field)
          .addConstraintViolation();
    }
  }
}
