package com.reprise.routine.dto.request;

import static org.assertj.core.api.Assertions.assertThat;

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

import com.reprise.common.util.UuidV7;
import com.reprise.routine.RoutineExerciseKind;

/**
 * The bounds this record declares, read by the same Bean Validation engine {@code
 * RoutineController.replace} uses through {@code @Valid @RequestBody} — the review's own coverage
 * gap: unlike {@link CreateRoutineRequest} and {@link PatchRoutineRequest}, this type had no direct
 * test class, so its {@code @NotBlank}, {@code @Size(max = 120)} and {@code @Size(max =
 * RoutineExerciseFields#MAX_PER_ROUTINE)} were unfalsifiable at every level — a deleted bound here
 * would have been caught, if at all, only by a test built to prove something else.
 *
 * <p>This class validates the record directly rather than through the controller, so it says
 * nothing about whether {@code RoutineController.replace} still binds with {@code @Valid} — {@code
 * RoutineControllerTest#should_return400AndReplaceNothing_when_theNameIsBlank} is what proves that.
 */
class ReplaceRoutineRequestTest {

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
  void should_refuseTheName_when_itIsEmpty() {
    // given: unlike PatchRoutineRequest, absent here means "clear the field" rather than "leave it
    // alone" — so @NotBlank is the correct floor, not the @Pattern workaround the patch needs
    ReplaceRoutineRequest request = request("");

    // when
    Set<ConstraintViolation<ReplaceRoutineRequest>> violations = validator.validate(request);

    // then
    assertThat(violations)
        .singleElement()
        .satisfies(violation -> assertThat(violation.getPropertyPath()).hasToString("name"));
  }

  @Test
  void should_refuseTheName_when_itIsNull() {
    // given: @NotBlank rejects null too, and a replacement has no "leave it alone" reading — every
    // field named on this type is replaced, including this one
    ReplaceRoutineRequest request = request(null);

    // when / then
    assertThat(validator.validate(request))
        .singleElement()
        .satisfies(violation -> assertThat(violation.getPropertyPath()).hasToString("name"));
  }

  @Test
  void should_refuseTheName_when_itIsOnlyWhitespace() {
    // given
    ReplaceRoutineRequest request = request("   ");

    // when / then
    assertThat(validator.validate(request))
        .singleElement()
        .satisfies(violation -> assertThat(violation.getPropertyPath()).hasToString("name"));
  }

  @Test
  void should_refuseTheName_when_itIsLongerThanTheColumn() {
    // given: routines.name is varchar(120)
    ReplaceRoutineRequest request = request("x".repeat(121));

    // when / then
    assertThat(validator.validate(request))
        .singleElement()
        .satisfies(violation -> assertThat(violation.getPropertyPath()).hasToString("name"));
  }

  @Test
  void should_acceptTheName_when_itIsExactlyAsLongAsTheColumn() {
    // given: the boundary from the other side
    ReplaceRoutineRequest request = request("x".repeat(120));

    // when / then
    assertThat(validator.validate(request)).isEmpty();
  }

  @Test
  void should_refuseTheExerciseList_when_itIsLongerThanARoutineMayBe() {
    // given: the same bound CreateRoutineRequestTest pins, restated here because replace carries
    // its own @Size on the same field
    ReplaceRoutineRequest request =
        withExercises(entries(RoutineExerciseFields.MAX_PER_ROUTINE + 1));

    // when
    Set<ConstraintViolation<ReplaceRoutineRequest>> violations = validator.validate(request);

    // then
    assertThat(violations)
        .singleElement()
        .satisfies(violation -> assertThat(violation.getPropertyPath()).hasToString("exercises"));
  }

  @Test
  void should_acceptTheExerciseList_when_itIsExactlyAsLongAsARoutineMayBe() {
    // given: the boundary from the other side
    ReplaceRoutineRequest request = withExercises(entries(RoutineExerciseFields.MAX_PER_ROUTINE));

    // when / then
    assertThat(validator.validate(request)).isEmpty();
  }

  @Test
  void should_readAsAnEmptyList_when_theRequestNamesNoExercises() {
    // given / when: unlike create, an absent list here empties one that had some — but the record
    // still must not hold a null the service would have to re-check
    ReplaceRoutineRequest request = withExercises(null);

    // then
    assertThat(request.exercises()).isEmpty();
    assertThat(validator.validate(request)).isEmpty();
  }

  @Test
  void should_refuseNegativeTargetRestSeconds_when_anEntryCarriesOne() {
    // Given
    ReplaceRoutineRequest request = withExercises(List.of(bounded(null, (short) -1, null)));

    // When
    Set<ConstraintViolation<ReplaceRoutineRequest>> violations = validator.validate(request);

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
    assertThat(validator.validate(withExercises(List.of(bounded(null, (short) 0, null)))))
        .isEmpty();
    assertThat(validator.validate(withExercises(List.of(bounded(null, null, null))))).isEmpty();
  }

  @Test
  void should_refuseNegativeTargetSetsAndAcceptZeroOrNull_when_anEntryCarriesThem() {
    // Given
    ReplaceRoutineRequest negative = withExercises(List.of(bounded((short) -1, null, null)));

    // When
    Set<ConstraintViolation<ReplaceRoutineRequest>> violations = validator.validate(negative);

    // Then
    assertThat(violations)
        .singleElement()
        .satisfies(
            violation ->
                assertThat(violation.getPropertyPath()).hasToString("exercises[0].targetSets"));
    assertThat(validator.validate(withExercises(List.of(bounded((short) 0, null, null)))))
        .isEmpty();
    assertThat(validator.validate(withExercises(List.of(bounded(null, null, null))))).isEmpty();
  }

  @Test
  void should_refuseZeroTargetDurationAndAcceptOneOrNull_when_anEntryCarriesThem() {
    // Given
    ReplaceRoutineRequest zero = withExercises(List.of(bounded(null, null, 0)));

    // When
    Set<ConstraintViolation<ReplaceRoutineRequest>> violations = validator.validate(zero);

    // Then
    assertThat(violations)
        .singleElement()
        .satisfies(
            violation ->
                assertThat(violation.getPropertyPath())
                    .hasToString("exercises[0].targetDurationSeconds"));
    assertThat(validator.validate(withExercises(List.of(bounded(null, null, 1))))).isEmpty();
    assertThat(validator.validate(withExercises(List.of(bounded(null, null, null))))).isEmpty();
  }

  private static ReplaceRoutineRequest request(String name) {
    return new ReplaceRoutineRequest(
        name, "Chest and triceps", UuidV7.generate(), false, null, null, null);
  }

  private static ReplaceRoutineRequest withExercises(List<RoutineExerciseFields> exercises) {
    return new ReplaceRoutineRequest(
        "Push Day", null, UuidV7.generate(), false, null, exercises, null);
  }

  private static List<RoutineExerciseFields> entries(int count) {
    return IntStream.range(0, count).mapToObj(ReplaceRoutineRequestTest::entry).toList();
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
