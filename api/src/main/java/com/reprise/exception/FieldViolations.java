package com.reprise.exception;

import java.util.List;
import java.util.Map;
import java.util.Objects;

import jakarta.validation.ConstraintViolationException;

import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * The {@code errors} array a 400 carries, read out of each of the five unrelated types the
 * framework uses to say that a field was rejected.
 *
 * <p><b>Extracted from {@link GlobalExceptionHandler} because that file had run out of room.</b> It
 * sat at exactly the 300 lines Checkstyle permits, so the handler that answers a lost optimistic
 * lock could not be added until something left. This is the part that leaves cleanly: the advice
 * chooses a status and builds a document, and none of the methods below does either — each turns
 * one framework type into one list of field/message pairs.
 *
 * <p>The alternative was to move {@code problem} and {@code fieldViolations} into {@link
 * ProblemDetailsFactory}. That yields fewer lines and costs more: the factory names no servlet type
 * today, so it would either take {@link jakarta.servlet.http.HttpServletRequest} or force a
 * signature change at eighteen call sites, and both {@code problem(} and {@code fieldViolations(}
 * calls grow past the 100-column wrap when they gain a qualifier.
 */
final class FieldViolations {

  private FieldViolations() {}

  static List<Map<String, String>> of(MethodArgumentNotValidException e) {
    return e.getBindingResult().getFieldErrors().stream()
        .map(error -> violation(error.getField(), error.getDefaultMessage()))
        .toList();
  }

  static List<Map<String, String>> of(ConstraintViolationException e) {
    return e.getConstraintViolations().stream()
        .map(violated -> violation(violated.getPropertyPath().toString(), violated.getMessage()))
        .toList();
  }

  static List<Map<String, String>> of(HandlerMethodValidationException e) {
    return e.getParameterValidationResults().stream()
        .flatMap(
            result ->
                result.getResolvableErrors().stream()
                    .map(error -> violation(fieldOf(result), error.getDefaultMessage())))
        .toList();
  }

  static List<Map<String, String>> of(MissingServletRequestParameterException e) {
    return List.of(violation(e.getParameterName(), "is required"));
  }

  static List<Map<String, String>> of(MethodArgumentTypeMismatchException e) {
    return List.of(violation(e.getName(), "is not a valid value"));
  }

  /**
   * {@code Map.of} refuses a null value, and a rejected field's default message is nullable.
   *
   * <p>Package-private rather than private so {@link FieldViolationException} builds the same
   * shape: that class carries violations a service found, and a second literal {@code
   * Map.of("field", …)} is how the two halves of one array come to disagree about their own keys.
   */
  static Map<String, String> violation(String field, String message) {
    return Map.of("field", field, "message", String.valueOf(message));
  }

  /**
   * The violated parameter's own name — compiled in by {@code -parameters}. The fallback exists
   * only because {@code getParameterName()} is nullable; no MVC path reaches it, so no branch is
   * written here that a test cannot drive.
   */
  private static String fieldOf(ParameterValidationResult result) {
    return Objects.requireNonNullElse(result.getMethodParameter().getParameterName(), "parameter");
  }
}
