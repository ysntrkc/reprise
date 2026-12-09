package com.reprise.routine.dto.request;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.reprise.common.util.UuidV7;
import com.reprise.routine.RoutineExerciseKind;

/**
 * The bounds the request declares, read by the same Bean Validation engine {@code
 * RoutineController} uses through {@code @Valid @RequestBody}.
 *
 * <p>This class validates the record directly rather than through the controller, so it would keep
 * passing even if {@code RoutineController.create} lost its {@code @Valid} — that failure mode is
 * {@code RoutineControllerTest}'s to catch. The service is deliberately not involved here: it
 * receives a request object that has already been validated, and re-checking a declared bound in
 * Java is how the two copies come to disagree.
 */
class CreateRoutineRequestTest {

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

  @Test
  void should_refuseTheExerciseList_when_itIsLongerThanARoutineMayBe() {
    // given: order_index is smallint and the dense renumbering counts in a short, so a list long
    // enough to wrap it throws inside inDenseOrder — a 500, not the silently negative order_index
    // it looks like it should be (see RoutineExerciseFields.MAX_PER_ROUTINE). Nothing else bounds
    // the payload at all.
    CreateRoutineRequest request = request(entries(RoutineExerciseFields.MAX_PER_ROUTINE + 1));

    // when
    Set<ConstraintViolation<CreateRoutineRequest>> violations = validator.validate(request);

    // then
    assertThat(violations)
        .singleElement()
        .satisfies(violation -> assertThat(violation.getPropertyPath()).hasToString("exercises"));
  }

  @Test
  void should_acceptTheExerciseList_when_itIsExactlyAsLongAsARoutineMayBe() {
    // given: the boundary from the other side — a bound one too tight refuses a legal payload, and
    // the test above cannot tell the two apart
    CreateRoutineRequest request = request(entries(RoutineExerciseFields.MAX_PER_ROUTINE));

    // when / then
    assertThat(validator.validate(request)).isEmpty();
  }

  @Test
  void should_readAsAnEmptyList_when_theRequestNamesNoExercises() {
    // given / when: a routine with no exercises yet is legal, and the service must not have to
    // re-check for a null the record can normalise once
    CreateRoutineRequest request = request(null);

    // then
    assertThat(request.exercises()).isEmpty();
    assertThat(validator.validate(request)).isEmpty();
  }

  @Test
  void should_refuseNegativeTargetRestSeconds_when_anEntryCarriesOne() {
    // Given
    CreateRoutineRequest request = request(List.of(bounded(null, (short) -1, null)));

    // When
    Set<ConstraintViolation<CreateRoutineRequest>> violations = validator.validate(request);

    // Then
    assertThat(violations)
        .singleElement()
        .satisfies(
            violation ->
                assertThat(violation.getPropertyPath())
                    .hasToString("exercises[0].targetRestSeconds"));
  }

  @Test
  void should_acceptZeroOrNullTargetRestSeconds_when_anEntryCarriesThem() {
    // Given / When / Then
    assertThat(validator.validate(request(List.of(bounded(null, (short) 0, null))))).isEmpty();
    assertThat(validator.validate(request(List.of(bounded(null, null, null))))).isEmpty();
  }

  @Test
  void should_refuseNegativeTargetSetsAndAcceptZeroOrNull_when_anEntryCarriesThem() {
    // Given
    CreateRoutineRequest negative = request(List.of(bounded((short) -1, null, null)));

    // When
    Set<ConstraintViolation<CreateRoutineRequest>> violations = validator.validate(negative);

    // Then
    assertThat(violations)
        .singleElement()
        .satisfies(
            violation ->
                assertThat(violation.getPropertyPath()).hasToString("exercises[0].targetSets"));
    assertThat(validator.validate(request(List.of(bounded((short) 0, null, null))))).isEmpty();
    assertThat(validator.validate(request(List.of(bounded(null, null, null))))).isEmpty();
  }

  @Test
  void should_refuseZeroTargetDurationAndAcceptOneOrNull_when_anEntryCarriesThem() {
    // Given
    CreateRoutineRequest zero = request(List.of(bounded(null, null, 0)));

    // When
    Set<ConstraintViolation<CreateRoutineRequest>> violations = validator.validate(zero);

    // Then
    assertThat(violations)
        .singleElement()
        .satisfies(
            violation ->
                assertThat(violation.getPropertyPath())
                    .hasToString("exercises[0].targetDurationSeconds"));
    assertThat(validator.validate(request(List.of(bounded(null, null, 1))))).isEmpty();
    assertThat(validator.validate(request(List.of(bounded(null, null, null))))).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"-0.01", "10000.00", "1.234"})
  void should_refuseStartingWeight_when_outOfBoundsOrTooPrecise(String kg) {
    // Given an entry whose starting weight breaks one bound
    RoutineExerciseFields entry = entryWithWeight(new BigDecimal(kg));
    // When / Then
    assertThat(validator.validate(requestWith(entry)))
        .extracting(v -> v.getPropertyPath().toString())
        .contains("exercises[0].targetWeightKg");
  }

  @Test
  void should_acceptStartingWeight_when_zeroOrTwoDecimals() {
    assertThat(validator.validate(requestWith(entryWithWeight(new BigDecimal("0"))))).isEmpty();
    assertThat(validator.validate(requestWith(entryWithWeight(new BigDecimal("9999.99")))))
        .isEmpty();
  }

  private static CreateRoutineRequest requestWith(RoutineExerciseFields entry) {
    return request(List.of(entry));
  }

  private static RoutineExerciseFields entryWithWeight(BigDecimal targetWeightKg) {
    return new RoutineExerciseFields(
        UuidV7.generate(),
        UUID.fromString("018f2c00-0000-7000-8000-0000000000b1"),
        null,
        (short) 0,
        RoutineExerciseKind.STRENGTH,
        null,
        null,
        null,
        null,
        null,
        null,
        targetWeightKg,
        null,
        null,
        null);
  }

  private static CreateRoutineRequest request(List<RoutineExerciseFields> exercises) {
    return new CreateRoutineRequest(
        UuidV7.generate(),
        "Push Day",
        null,
        UuidV7.generate(),
        Instant.parse("2026-08-14T06:30:00Z"),
        exercises);
  }

  private static List<RoutineExerciseFields> entries(int count) {
    return IntStream.range(0, count).mapToObj(CreateRoutineRequestTest::entry).toList();
  }

  private static RoutineExerciseFields entry(int index) {
    return new RoutineExerciseFields(
        UuidV7.generate(),
        UUID.fromString("018f2c00-0000-7000-8000-0000000000b1"),
        null,
        (short) index,
        RoutineExerciseKind.STRENGTH,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null);
  }

  private static RoutineExerciseFields bounded(Short sets, Short restSeconds, Integer duration) {
    return new RoutineExerciseFields(
        UuidV7.generate(),
        UUID.fromString("018f2c00-0000-7000-8000-0000000000b1"),
        null,
        (short) 0,
        RoutineExerciseKind.STRENGTH,
        null,
        null,
        sets,
        null,
        restSeconds,
        duration,
        null,
        null,
        null,
        null);
  }
}
