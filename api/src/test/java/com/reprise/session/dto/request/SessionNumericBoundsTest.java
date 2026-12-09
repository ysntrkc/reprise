package com.reprise.session.dto.request;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.stream.Stream;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import com.reprise.routine.dto.request.RoutineExerciseFields;

/**
 * The non-negative floors the session and routine request records declare, read field by field
 * through the same Bean Validation engine the controllers and {@code SessionSyncHandler} use. Zero
 * and null stay legal; weights stay signed (an assisted movement is a negative load).
 */
class SessionNumericBoundsTest {

  private static ValidatorFactory factory;
  private static Validator validator;

  @BeforeAll
  static void startValidator() {
    factory = Validation.buildDefaultValidatorFactory();
    validator = factory.getValidator();
  }

  @AfterAll
  static void stopValidator() {
    factory.close();
  }

  static Stream<Arguments> floors() {
    Stream.Builder<Arguments> cases = Stream.builder();
    for (Class<?> type :
        List.of(
            CreateSessionRequest.class, ReplaceSessionRequest.class, PatchSessionRequest.class)) {
      cases.add(Arguments.of(type, "durationSeconds", -1, 0));
    }
    for (String field : List.of("reps", "rpm", "restSeconds")) {
      cases.add(Arguments.of(ExerciseSetFields.class, field, (short) -1, (short) 0));
    }
    cases.add(Arguments.of(ExerciseSetFields.class, "durationSeconds", -1, 0));
    cases.add(
        Arguments.of(
            ExerciseSetFields.class, "distanceKm", new BigDecimal("-0.001"), BigDecimal.ZERO));
    for (String field : List.of("targetSets", "targetReps", "targetRestSeconds")) {
      cases.add(Arguments.of(SessionExerciseFields.class, field, (short) -1, (short) 0));
    }
    cases.add(Arguments.of(SessionExerciseFields.class, "targetDurationSeconds", -1, 0));
    cases.add(
        Arguments.of(RoutineExerciseFields.class, "targetRestSeconds", (short) -1, (short) 0));
    cases.add(Arguments.of(RoutineExerciseFields.class, "targetSets", (short) -1, (short) 0));
    return cases.build();
  }

  @ParameterizedTest
  @MethodSource("floors")
  void should_refuseNegativeAndAcceptZeroOrNull_when_validatingNumericField(
      Class<?> type, String field, Object negative, Object zero) {
    // Given: a value of the record component's actual type
    // When
    var violations = validator.validateValue(type, field, negative);

    // Then
    assertThat(violations)
        .singleElement()
        .satisfies(v -> assertThat(v.getPropertyPath()).hasToString(field));
    assertThat(validator.validateValue(type, field, zero)).isEmpty();
    assertThat(validator.validateValue(type, field, null)).isEmpty();
  }

  @Test
  void should_acceptSignedLoads_when_validatingAssistedExerciseFields() {
    // Given
    BigDecimal assisted = new BigDecimal("-20");

    // When / Then
    assertThat(validator.validateValue(ExerciseSetFields.class, "weightKg", assisted)).isEmpty();
    assertThat(validator.validateValue(SessionExerciseFields.class, "targetWeightKg", assisted))
        .isEmpty();
  }

  static Stream<Arguments> decimalFields() {
    return Stream.of(
        Arguments.of(ExerciseSetFields.class, "weightKg", "9999.99", "-9999.99", "0.001", "10000"),
        Arguments.of(
            SessionExerciseFields.class,
            "targetWeightKg",
            "9999.99",
            "-9999.99",
            "-0.001",
            "-10000"),
        Arguments.of(ExerciseSetFields.class, "distanceKm", "999.999", "0.001", "0.0001", "1000"));
  }

  @ParameterizedTest
  @MethodSource("decimalFields")
  void should_matchColumnCapacity_when_validatingDecimalFields(
      Class<?> type, String field, String high, String other, String fine, String large) {
    // Given / When / Then
    for (String good : List.of(high, other, "0")) {
      assertThat(validator.validateValue(type, field, new BigDecimal(good))).isEmpty();
    }
    assertThat(validator.validateValue(type, field, null)).isEmpty();
    for (String bad : List.of(fine, large)) {
      assertThat(validator.validateValue(type, field, new BigDecimal(bad)))
          .singleElement()
          .satisfies(v -> assertThat(v.getPropertyPath()).hasToString(field));
    }
  }

  @Test
  void should_keepSignedBoundsSymmetric_when_validatingAssistedLoads() {
    // Given / When / Then
    for (String field : List.of("weightKg", "targetWeightKg")) {
      Class<?> type =
          field.equals("weightKg") ? ExerciseSetFields.class : SessionExerciseFields.class;
      for (String good : List.of("-9999.99", "-20.25", "9999.99")) {
        assertThat(validator.validateValue(type, field, new BigDecimal(good))).isEmpty();
      }
      for (String bad : List.of("-9999.999", "9999.999", "-10000", "10000")) {
        assertThat(validator.validateValue(type, field, new BigDecimal(bad))).isNotEmpty();
      }
    }
  }
}
