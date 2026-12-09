package com.reprise.measurement.dto.request;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import jakarta.validation.Configuration;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorFactory;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.groups.Default;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class SaveBodyMeasurementRequestTest {

  private static final UUID ID = UUID.fromString("0199a1b2-c3d4-7000-8000-000000000001");

  /**
   * Deliberately a date in the past, not the day this test was written. With a frozen "today" equal
   * to the real one, {@code TODAY.plusDays(1)} is in the future under the ambient clock as well,
   * and the future-date test passes whether or not the validator uses the injected {@link Clock} —
   * verified by mutating {@code LocalDate.now(clock)} to {@code LocalDate.now()} and watching all
   * 46 cases stay green. A fixed past date makes only the injected clock reject that value.
   */
  private static final LocalDate TODAY = LocalDate.of(2026, 3, 14);

  private static final Clock CLOCK =
      Clock.fixed(Instant.parse("2026-03-14T12:00:00Z"), ZoneOffset.UTC);

  private final Validator validator = validator();

  @ParameterizedTest
  @MethodSource("rangeCases")
  void should_acceptOrRejectBoundary_when_valueIsAtOrBeyondItsRange(
      String field, String value, boolean valid) {
    // Given
    SaveBodyMeasurementRequest request = requestFor(field, value);

    // When
    Set<ConstraintViolation<SaveBodyMeasurementRequest>> violations = validator.validate(request);

    // Then
    if (valid) {
      assertThat(violations).isEmpty();
    } else {
      assertThat(violations)
          .anyMatch(violation -> violation.getPropertyPath().toString().equals(field));
    }
  }

  @ParameterizedTest
  @MethodSource("scaleCases")
  void should_rejectExcessScale_when_valueCannotFitItsColumn(String field, String value) {
    // Given
    SaveBodyMeasurementRequest request = requestFor(field, value);

    // When
    Set<ConstraintViolation<SaveBodyMeasurementRequest>> violations = validator.validate(request);

    // Then
    assertThat(violations)
        .anyMatch(violation -> violation.getPropertyPath().toString().equals(field));
  }

  @Test
  void should_requireId_when_requestIsCreatingAMeasurement() {
    // Given
    SaveBodyMeasurementRequest request =
        new SaveBodyMeasurementRequest(
            null, TODAY, decimal("70.00"), null, null, null, null, null, null, null, null);

    // When
    Set<ConstraintViolation<SaveBodyMeasurementRequest>> violations =
        validator.validate(request, SaveBodyMeasurementRequest.Create.class);

    // Then
    assertThat(violations)
        .anyMatch(violation -> violation.getPropertyPath().toString().equals("id"));
  }

  /**
   * Pins {@code Create extends Default}, which the record's Javadoc calls load-bearing and which
   * nothing else here exercises: every other case either validates the default group implicitly or
   * violates only the one constraint {@code Create} qualifies. Drop {@code extends Default} and a
   * real {@code POST} would check nothing but a non-null id — every range, scale, date and
   * cross-field rule silently switched off — so this case asserts a field constraint and the
   * class-level one both still fire when {@code Create} is the only group named.
   */
  @Test
  void should_stillApplyTheDefaultConstraints_when_validatingTheCreateGroup() {
    // Given
    SaveBodyMeasurementRequest request =
        new SaveBodyMeasurementRequest(
            ID, null, null, null, null, null, null, null, null, null, "note only");

    // When
    Set<ConstraintViolation<SaveBodyMeasurementRequest>> violations =
        validator.validate(request, SaveBodyMeasurementRequest.Create.class);

    // Then
    assertThat(violations)
        .extracting(violation -> violation.getPropertyPath().toString())
        .contains("measuredOn", "measuredValues");
  }

  @Test
  void should_acceptRequest_when_noteIsExactlyOneThousandCharacters() {
    // Given
    SaveBodyMeasurementRequest request =
        new SaveBodyMeasurementRequest(
            ID,
            TODAY,
            decimal("70.00"),
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            "x".repeat(1000));

    // When
    Set<ConstraintViolation<SaveBodyMeasurementRequest>> violations = validator.validate(request);

    // Then
    assertThat(violations).isEmpty();
  }

  @Test
  void should_allowIdToBeAbsent_when_requestIsAFullReplacement() {
    // Given
    SaveBodyMeasurementRequest request =
        new SaveBodyMeasurementRequest(
            null, TODAY, decimal("70.00"), null, null, null, null, null, null, null, null);

    // When
    Set<ConstraintViolation<SaveBodyMeasurementRequest>> violations =
        validator.validate(request, Default.class);

    // Then
    assertThat(violations).isEmpty();
  }

  @Test
  void should_rejectRequest_when_measuredOnIsMissing() {
    // Given
    SaveBodyMeasurementRequest request =
        new SaveBodyMeasurementRequest(
            ID, null, decimal("70.00"), null, null, null, null, null, null, null, null);

    // When
    Set<ConstraintViolation<SaveBodyMeasurementRequest>> violations = validator.validate(request);

    // Then
    assertThat(violations)
        .anyMatch(violation -> violation.getPropertyPath().toString().equals("measuredOn"));
  }

  /**
   * At 12:00 UTC the next day has already begun in UTC+14, so a phone east of UTC may log it: the
   * same allowance the symptom diary makes. A phone in Istanbul logs "today" from 21:00 UTC.
   */
  @Test
  void should_acceptRequest_when_measuredOnHasBegunInTheEasternmostZone() {
    // Given
    SaveBodyMeasurementRequest request =
        new SaveBodyMeasurementRequest(
            ID,
            TODAY.plusDays(1),
            decimal("70.00"),
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);

    // When
    Set<ConstraintViolation<SaveBodyMeasurementRequest>> violations = validator.validate(request);

    // Then
    assertThat(violations).isEmpty();
  }

  @Test
  void should_rejectRequest_when_measuredOnIsAfterTheInjectedClockDate() {
    // Given: two days on, not yet begun anywhere at the frozen instant
    SaveBodyMeasurementRequest request =
        new SaveBodyMeasurementRequest(
            ID,
            TODAY.plusDays(2),
            decimal("70.00"),
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);

    // When
    Set<ConstraintViolation<SaveBodyMeasurementRequest>> violations = validator.validate(request);

    // Then
    assertThat(violations)
        .anyMatch(
            violation ->
                violation.getPropertyPath().toString().equals("measuredOn")
                    && violation.getMessage().equals("must not be in the future"));
  }

  @Test
  void should_rejectRequest_when_noteIsPresentButEveryMeasuredValueIsAbsent() {
    // Given
    SaveBodyMeasurementRequest request =
        new SaveBodyMeasurementRequest(
            ID, TODAY, null, null, null, null, null, null, null, null, "note only");

    // When
    Set<ConstraintViolation<SaveBodyMeasurementRequest>> violations = validator.validate(request);

    // Then
    assertThat(violations)
        .anyMatch(
            violation ->
                violation.getPropertyPath().toString().equals("measuredValues")
                    && violation.getMessage().equals("at least one measured value is required"));
  }

  @Test
  void should_rejectRequest_when_noteExceedsOneThousandCharacters() {
    // Given
    SaveBodyMeasurementRequest request =
        new SaveBodyMeasurementRequest(
            ID,
            TODAY,
            decimal("70.00"),
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            "x".repeat(1001));

    // When
    Set<ConstraintViolation<SaveBodyMeasurementRequest>> violations = validator.validate(request);

    // Then
    assertThat(violations)
        .anyMatch(violation -> violation.getPropertyPath().toString().equals("note"));
  }

  private static Stream<Arguments> rangeCases() {
    return Stream.of(
        arguments("weightKg", "19.99", false),
        arguments("weightKg", "20.00", true),
        arguments("weightKg", "500.00", true),
        arguments("weightKg", "500.01", false),
        arguments("bodyFatPercent", "0.9", false),
        arguments("bodyFatPercent", "1.0", true),
        arguments("bodyFatPercent", "75.0", true),
        arguments("bodyFatPercent", "75.1", false),
        arguments("waistCm", "9.9", false),
        arguments("waistCm", "10.0", true),
        arguments("waistCm", "300.0", true),
        arguments("waistCm", "300.1", false),
        arguments("chestCm", "9.9", false),
        arguments("chestCm", "10.0", true),
        arguments("chestCm", "300.0", true),
        arguments("chestCm", "300.1", false),
        arguments("hipCm", "9.9", false),
        arguments("hipCm", "10.0", true),
        arguments("hipCm", "300.0", true),
        arguments("hipCm", "300.1", false),
        arguments("armCm", "9.9", false),
        arguments("armCm", "10.0", true),
        arguments("armCm", "300.0", true),
        arguments("armCm", "300.1", false),
        arguments("thighCm", "9.9", false),
        arguments("thighCm", "10.0", true),
        arguments("thighCm", "300.0", true),
        arguments("thighCm", "300.1", false),
        arguments("neckCm", "9.9", false),
        arguments("neckCm", "10.0", true),
        arguments("neckCm", "300.0", true),
        arguments("neckCm", "300.1", false));
  }

  private static Stream<Arguments> scaleCases() {
    return Stream.of(
        arguments("weightKg", "70.123"),
        arguments("bodyFatPercent", "20.12"),
        arguments("waistCm", "80.12"),
        arguments("chestCm", "90.12"),
        arguments("hipCm", "95.12"),
        arguments("armCm", "35.12"),
        arguments("thighCm", "55.12"),
        arguments("neckCm", "40.12"));
  }

  private static SaveBodyMeasurementRequest requestFor(String field, String raw) {
    BigDecimal value = decimal(raw);
    return switch (field) {
      case "weightKg" -> request(value, null, null, null, null, null, null, null);
      case "bodyFatPercent" -> request(null, value, null, null, null, null, null, null);
      case "waistCm" -> request(null, null, value, null, null, null, null, null);
      case "chestCm" -> request(null, null, null, value, null, null, null, null);
      case "hipCm" -> request(null, null, null, null, value, null, null, null);
      case "armCm" -> request(null, null, null, null, null, value, null, null);
      case "thighCm" -> request(null, null, null, null, null, null, value, null);
      case "neckCm" -> request(null, null, null, null, null, null, null, value);
      default -> throw new IllegalArgumentException("Unknown test field: " + field);
    };
  }

  private static SaveBodyMeasurementRequest request(
      BigDecimal weightKg,
      BigDecimal bodyFatPercent,
      BigDecimal waistCm,
      BigDecimal chestCm,
      BigDecimal hipCm,
      BigDecimal armCm,
      BigDecimal thighCm,
      BigDecimal neckCm) {
    return new SaveBodyMeasurementRequest(
        ID, TODAY, weightKg, bodyFatPercent, waistCm, chestCm, hipCm, armCm, thighCm, neckCm, null);
  }

  private static BigDecimal decimal(String value) {
    return new BigDecimal(value);
  }

  private static Validator validator() {
    Configuration<?> configuration = Validation.byDefaultProvider().configure();
    ConstraintValidatorFactory delegate = configuration.getDefaultConstraintValidatorFactory();
    return configuration
        .constraintValidatorFactory(
            new ConstraintValidatorFactory() {
              @Override
              public <T extends ConstraintValidator<?, ?>> T getInstance(Class<T> key) {
                if (key.equals(ValidBodyMeasurement.Validator.class)) {
                  return key.cast(new ValidBodyMeasurement.Validator(CLOCK));
                }
                return delegate.getInstance(key);
              }

              @Override
              public void releaseInstance(ConstraintValidator<?, ?> instance) {
                delegate.releaseInstance(instance);
              }
            })
        .buildValidatorFactory()
        .getValidator();
  }
}
