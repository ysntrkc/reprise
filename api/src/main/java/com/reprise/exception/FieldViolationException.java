package com.reprise.exception;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.validation.ConstraintViolation;

/**
 * Several rejected fields in one refusal, raised by a service rather than by Bean Validation.
 *
 * <p>The framework already produces an {@code errors} array for the five ways it can reject a
 * field, and {@link GlobalExceptionHandler} attaches it. A rule the framework cannot express —
 * BR-01 on a routine's exercise list, or an {@code exerciseId} naming an exercise the caller cannot
 * see — had no way to say the same thing: {@link InvalidRequestException} carries one message, so a
 * client sending twenty entries with three bad ones learned about them one round trip at a time.
 *
 * <p>A subclass of {@link InvalidRequestException} rather than a sibling, so every {@code catch}
 * and every test that already names the supertype keeps working, and the status stays the 400 that
 * {@link ErrorCode#VALIDATION_FAILED} carries. The advice dispatches on the subtype and adds the
 * array; nothing else changes.
 *
 * <p>The message is the violations joined, so a single-violation refusal reads exactly as it did
 * when it was one {@code InvalidRequestException} — it is what the logs and {@code getMessage()}
 * show. The response {@code detail} the advice builds is a fixed default unless the raiser supplies
 * its own through {@link #of(Set, String)}, and never derived from the array's size: an
 * interpolated count once read "1 invalid fields" for a single violation, so {@link
 * GlobalExceptionHandler} drops the count and lets {@code errors} carry it instead. Constructed
 * with an empty list the message is empty and the array says nothing; callers throw only when they
 * have found something.
 */
public class FieldViolationException extends InvalidRequestException {

  static final String DEFAULT_DETAIL = "Request contains invalid fields";

  private final transient List<Map<String, String>> errors;
  private final String detail;

  public FieldViolationException(List<FieldViolation> violations) {
    this(violations, DEFAULT_DETAIL);
  }

  private FieldViolationException(List<FieldViolation> violations, String detail) {
    super(summary(violations));
    this.errors = violations.stream().map(FieldViolationException::wire).toList();
    this.detail = detail;
  }

  /**
   * The same refusal, built from Bean Validation's own violations — for a caller that runs the
   * validator itself rather than being handed a validated body by the framework.
   *
   * <p>{@code POST /sync/push} is the one such caller, and the reason it needs one is structural:
   * {@code @Valid @RequestBody} reaches {@code PushRequest} and, through the {@code @Valid} on its
   * list, each {@code MutationRequest} — and stops, because {@code MutationRequest.payload} is a
   * {@code JsonNode} and a {@code JsonNode} declares no constraints. So every bound on {@code
   * CreateSessionRequest}, {@code ReplaceRoutineRequest} and the records beneath them is enforced
   * on the aggregate's own {@code POST}/{@code PUT} and nowhere on the one route that accepts data
   * written offline, unless the handler enforces it where it binds. Until it did, a payload the
   * REST path answers 400 to was written to the table by a push: a blank routine name reached
   * {@code routines.name} — {@code varchar(120) NOT NULL}, no non-empty {@code CHECK} — and {@code
   * CursorCodec.NamePosition} then refused the cursor {@code RoutinePageReader} built from it, so
   * the user's own list route answered 500 from then on. The sync design's §2 claim that a handler
   * "validates it with the rules that already exist rather than a parallel set that could drift" is
   * this method: the same records, the same annotations, no second copy.
   *
   * <p><b>A handler validates after substituting the envelope, never before.</b> The envelope's
   * {@code entityId} and {@code clientUpdatedAt} outrank anything the payload repeats, and {@code
   * CreateRoutineRequest.id} is {@code @NotNull} — so a legitimate create, whose id travels in the
   * envelope rather than in the body, would be refused by its own constraints if the check ran on
   * the freshly converted object.
   *
   * <p>The field path and message are read exactly as {@link FieldViolations#of(jakarta.validation.
   * ConstraintViolationException)} reads them — measured byte-identical, so the two cannot drift.
   *
   * <p><b>On the push route those paths reach the operator, not the client.</b> Everywhere else
   * {@link GlobalExceptionHandler} attaches {@link #errors()} to the problem document; a handler
   * catches this exception instead and answers {@code MutationOutcome.conflict(MALFORMED, null,
   * null)}, and {@code ConflictResponse} has no {@code errors} component to put the array in — so a
   * refused push arrives as a bare {@code (entityType, entityId, reason)}. That is what {@code
   * reprise-api-endpoints.md} documents {@code MALFORMED} as carrying, so the contract and the code
   * agree; giving the response an {@code errors} component would be a contract change, not made
   * here. What the handlers do make true is that the paths are not simply lost: each {@code catch}
   * writes {@link #getMessage()} at WARN before returning, so a mutation a client's outbox will
   * retry forever can be diagnosed from the server's own log.
   *
   * <p>That line carries field paths and constraint messages and nothing else — never the payload,
   * which is a user's training data today and health data once symptoms sync, and never a stack,
   * which no caller-caused refusal in this codebase attaches.
   *
   * <p>Sorted, because a {@code Set} of violations has no order and the message this exception
   * builds from it is what that line shows: an unordered join would make one refusal read
   * differently on two runs.
   */
  public static FieldViolationException of(Set<? extends ConstraintViolation<?>> violations) {
    return of(violations, DEFAULT_DETAIL);
  }

  /**
   * The same refusal with its own response {@code detail}, for a caller whose violations do not
   * come from the request body — the from-routine route validates a session it composed from stored
   * rows, and telling the client so is the only way it can tell its request was fine.
   */
  public static FieldViolationException of(
      Set<? extends ConstraintViolation<?>> violations, String detail) {
    return new FieldViolationException(
        violations.stream()
            .map(
                violation ->
                    new FieldViolation(
                        violation.getPropertyPath().toString(), violation.getMessage()))
            .sorted(
                Comparator.comparing(FieldViolation::field).thenComparing(FieldViolation::message))
            .toList(),
        detail);
  }

  /** The response {@code detail}: the fixed default unless the raiser supplied its own. */
  public String detail() {
    return detail;
  }

  /** The {@code errors} array of the problem document, already in its wire shape. */
  public List<Map<String, String>> errors() {
    return errors;
  }

  private static Map<String, String> wire(FieldViolation violation) {
    return FieldViolations.violation(violation.field(), violation.message());
  }

  private static String summary(List<FieldViolation> violations) {
    return violations.stream()
        .map(violation -> violation.field() + " " + violation.message())
        .collect(Collectors.joining("; "));
  }

  /**
   * One rejected field: the path a client can find it by, and what is wrong with it. The path is
   * written the way Bean Validation writes one — {@code exercises[3].exerciseId} — because a client
   * that already knows how to read the framework's array should not need a second convention for
   * this one.
   */
  public record FieldViolation(String field, String message) {}
}
