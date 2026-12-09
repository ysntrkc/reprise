package com.reprise.security;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

import org.springframework.web.util.UriComponentsBuilder;

/**
 * The value can have a query parameter appended to it by {@link UriComponentsBuilder} without
 * throwing.
 *
 * <p>It exists because a shape check is not a parse check and the two had drifted apart. {@code
 * app.auth.reset-url} is guarded as {@code ^https?://\S+$}, which admits a great deal that {@code
 * UriComponentsBuilder.fromUriString} refuses — an internationalised host, a stray {@code |} or
 * {@code ^}, a malformed percent-escape, an unclosed IPv6 literal, a port that is not a number.
 * While the link was pasted together with string concatenation that cost nothing. Once it is
 * <em>built</em>, the parse happens on every recovery request, and it happens on the branch that
 * runs only when the submitted address <b>has an account</b> — so a deployment configured with such
 * a value answers 500 to a member and 204 to a stranger. That is the membership oracle {@code
 * PasswordResetService.requestReset} is written to deny, and recovery is dead at the same time,
 * from a context that started perfectly clean.
 *
 * <p>So the parse moves to bind time, where the failure analyzer names the property, the value and
 * the file it came from. Presence and shape validation could not have caught it: the value is
 * present, non-blank, and matches the pattern.
 *
 * <p>Compose it with a pattern rather than instead of one. This constraint says nothing about the
 * scheme — {@code fromUriString} accepts a bare path, and it accepts the literal text {@code
 * ${APP_RESET_URL}} an unset variable leaves behind, which is exactly what the {@code @Pattern} is
 * there to reject.
 */
@Documented
@Constraint(validatedBy = ParseableUrl.ByUriComponentsBuilder.class)
@Target({ElementType.FIELD, ElementType.METHOD, ElementType.PARAMETER, ElementType.ANNOTATION_TYPE})
@Retention(RetentionPolicy.RUNTIME)
@interface ParseableUrl {

  String message() default "must be a URL a link can be built from";

  Class<?>[] groups() default {};

  Class<? extends Payload>[] payload() default {};

  /**
   * Runs the whole pipeline the caller will run, rather than only {@code fromUriString}, because
   * the promise being made is precisely "that call will not throw" — a probe value stands in for
   * the token. Keeping the two in step matters: a later change to how the link is assembled must be
   * reflected here, or this constraint quietly guarantees something else.
   */
  class ByUriComponentsBuilder implements ConstraintValidator<ParseableUrl, String> {

    /**
     * A stand-in for the token, and nothing rests on which characters it has: every rejection this
     * validator makes has been observed to come out of {@code fromUriString}, before the parameter
     * is looked at. It is drawn from the base64url alphabet {@code TokenHasher.newRawToken} emits —
     * a subset of it, and shorter than the 43 characters a real token runs to — so that a future
     * builder which <em>did</em> inspect the value would be handed something a real token could be,
     * rather than something that only happens to work.
     */
    private static final String PROBE = "0123456789abcdefABCDEF-_";

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
      // Null is @NotNull's business and blank is @NotBlank's; a constraint that also refused
      // them would report two failures for one mistake.
      if (value == null || value.isBlank()) {
        return true;
      }
      try {
        UriComponentsBuilder.fromUriString(value).queryParam("token", PROBE).build().toUriString();
        return true;
      } catch (IllegalArgumentException e) {
        // InvalidUrlException extends IllegalArgumentException, and that is the whole family
        // fromUriString raises. The cause is deliberately not chained into the message: the
        // failure analyzer already prints the rejected value, and repeating "Bad authority"
        // tells a reader less than the constraint's own message does.
        return false;
      }
    }
  }
}
