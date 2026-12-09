package com.reprise.session;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.reprise.exception.FieldViolationException;
import com.reprise.exception.FieldViolationException.FieldViolation;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.routine.RoutineTemplate;

import lombok.RequiredArgsConstructor;

/**
 * Resolves the optional {@code routineId} a client-composed session carries into a link the write
 * pipeline can store.
 *
 * <p>This exists because the PWA composes a session from a routine <em>itself</em> — {@code POST
 * /workout-sessions/from-routine/{routineId}} cannot be reached with no network, and neither can
 * the last-values prefill it depends on. That route is otherwise the only writer of {@code
 * workout_sessions.routine_id}, so without this resolver every session created offline would carry
 * a null link forever: the link exists only on the device that composed the session.
 *
 * <p>A routine the caller cannot see is refused as a <b>400 naming the field</b>, not as the 404
 * {@link RoutineTemplate#forOwner} raises. The rule is {@code exerciseId}'s on this same route: the
 * client is being told its payload is malformed, and a 404 would instead assert that the session
 * was not found, which is untrue and unactionable. Absent, tombstoned and another user's routine
 * stay indistinguishable, which is the property the 404 was protecting and this preserves.
 */
@Component
@RequiredArgsConstructor
class SessionRoutineLinkResolver {

  private final RoutineTemplate routineTemplate;

  /**
   * Null in, null out, and no query: a session logged freehand names no routine, and that is the
   * common case rather than an exceptional one.
   */
  UUID resolve(UUID userId, UUID routineId) {
    if (routineId == null) {
      return null;
    }
    try {
      routineTemplate.forOwner(userId, routineId);
    } catch (ResourceNotFoundException e) {
      throw new FieldViolationException(
          List.of(new FieldViolation("routineId", "names no routine you can use")));
    }
    return routineId;
  }
}
