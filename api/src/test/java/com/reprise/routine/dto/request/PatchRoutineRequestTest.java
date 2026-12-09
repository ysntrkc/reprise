package com.reprise.routine.dto.request;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import java.util.UUID;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The floor and the ceiling on a patched name, read by the same Bean Validation engine the
 * controller will use.
 *
 * <p>A patch DTO is where this rule is easiest to lose. {@code @NotBlank} cannot be used — it
 * rejects the null that means "leave this alone", which is the request nearly every client makes —
 * and dropping it leaves nothing at all: {@code routines.name} is {@code varchar(120) NOT NULL}
 * with no non-empty CHECK, so {@code {"name": ""}} would reach the column and be stored. {@code
 * POST} and {@code PUT} refuse that same value through {@code @NotBlank}, and a patch that admits a
 * state the other two routes forbid is the defect this class exists to prevent — the same one
 * {@code UpdateProfileRequest} closed for the user profile.
 *
 * <p>As there, the rule is one {@code @Pattern} and not a paired {@code @Size(min = 1)}: the
 * pattern subsumes the empty string, and the pair reported two field errors for one mistake. The
 * violation <em>count</em> is asserted below for that reason, not only the message.
 */
class PatchRoutineRequestTest {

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
  void should_refuseTheName_when_itIsPresentButEmpty() {
    // given: the client named the field, so this is not "leave it alone" — it is an instruction to
    // store a nameless routine, which every list and detail response would then carry
    PatchRoutineRequest request = patch("");

    // when
    Set<ConstraintViolation<PatchRoutineRequest>> violations = validator.validate(request);

    // then: one violation, not two. A @Size(min = 1) beside the pattern would add "size must be
    // between 1 and 120" to the same mistake, which is what UpdateProfileRequest removed.
    assertThat(violations)
        .singleElement()
        .satisfies(
            violation -> {
              assertThat(violation.getPropertyPath()).hasToString("name");
              assertThat(violation.getMessage()).isEqualTo("must not be blank");
            });
  }

  @Test
  void should_refuseTheName_when_itIsPresentButOnlyWhitespace() {
    // given: a bound of `min = 1` alone would admit this, and @NotBlank on POST and PUT does not.
    // A routine named "   " is as nameless in the list as one named "".
    PatchRoutineRequest request = patch("   ");

    // when / then
    assertThat(validator.validate(request))
        .singleElement()
        .satisfies(violation -> assertThat(violation.getMessage()).isEqualTo("must not be blank"));
  }

  @Test
  void should_acceptTheRequest_when_itNamesNoNameAtAll() {
    // given: the whole point of PATCH. A floor implemented with @NotBlank would refuse this, and
    // this test is what would notice.
    PatchRoutineRequest request = patch(null);

    // when / then
    assertThat(validator.validate(request)).isEmpty();
  }

  @Test
  void should_acceptTheName_when_itCarriesANewline() {
    // given: the flag, not an accident. `.` does not match a line terminator without DOTALL, and
    // Bean Validation matches the whole value — so without it a name with a newline in it fails a
    // rule about being blank, which it is not.
    PatchRoutineRequest request = patch("Push\nDay");

    // when / then
    assertThat(validator.validate(request)).isEmpty();
  }

  @Test
  void should_refuseTheName_when_itIsLongerThanTheColumn() {
    // given: varchar(120). Without the bound an over-long name reaches the insert, and a bad
    // request becomes a 500.
    PatchRoutineRequest request = patch("x".repeat(121));

    // when / then
    assertThat(validator.validate(request))
        .singleElement()
        .satisfies(violation -> assertThat(violation.getPropertyPath()).hasToString("name"));
  }

  @Test
  void should_acceptTheName_when_itIsExactlyAsLongAsTheColumn() {
    // given: the boundary from the other side — a bound one character too tight refuses a legal
    // name, and the test above cannot tell the two apart
    PatchRoutineRequest request = patch("x".repeat(120));

    // when / then
    assertThat(validator.validate(request)).isEmpty();
  }

  private static PatchRoutineRequest patch(String name) {
    return new PatchRoutineRequest(name, "Back and biceps", UUID.randomUUID(), false, null);
  }
}
