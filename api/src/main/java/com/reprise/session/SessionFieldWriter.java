package com.reprise.session;

import java.time.Instant;
import java.util.UUID;
import java.util.function.Consumer;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;

import com.reprise.common.util.UuidV7;
import com.reprise.exception.BusinessRuleException;
import com.reprise.exception.DuplicateResourceException;
import com.reprise.exception.VersionConflictException;
import com.reprise.place.PlaceLinkResolver;
import com.reprise.session.dto.request.CreateSessionRequest;
import com.reprise.session.dto.request.PatchSessionRequest;
import com.reprise.session.dto.request.ReplaceSessionRequest;

/**
 * The boundary between a request's <em>session-level</em> fields and the {@code workout_sessions}
 * row they become — the direct analogue of {@code RoutineFieldWriter}, one level up from {@link
 * SessionExerciseReconciler}.
 *
 * <p><b>The methods are {@code static}</b>, for the reason {@code RoutineFieldWriter}'s are: a rule
 * reached through an injected collaborator is a rule a test that mocks every collaborator it is
 * given cannot exercise, because a mocked call enforces nothing. A static call is not reached
 * through any collaborator such a test mocks, so {@code create}, {@code replace} and {@code patch}
 * each run the real checks unless a test deliberately stubs the class.
 */
final class SessionFieldWriter {

  /**
   * The name PostgreSQL gives the primary key of {@code workout_sessions} — {@code <table>_pkey},
   * the same convention {@code RoutineFieldWriter.ROUTINES_PRIMARY_KEY} names and verifies. {@code
   * SessionCreateIT} pins it end to end, because a unit test can only assert against the name this
   * constant already holds.
   */
  private static final String WORKOUT_SESSIONS_PRIMARY_KEY = "workout_sessions_pkey";

  private SessionFieldWriter() {}

  /**
   * BR-02: a session recorded as {@code COMPLETED} must carry the instant it completed at. {@code
   * chk_sessions_completed} says the same thing at the table, but a constraint reached from this
   * write path is a 500 {@code INTERNAL_ERROR} for a fault the client could have been told about
   * with a 422 — {@code BusinessRuleException} carries {@link
   * com.reprise.exception.ErrorCode#BUSINESS_RULE_VIOLATION}, which is exactly that status, so no
   * new handler is needed in {@code GlobalExceptionHandler}.
   *
   * <p>A 422, not the 400 {@link SessionPayloadRules} throws: the request is well formed — every
   * field is the right shape — and the fault is a domain rule crossing two of them, which is what
   * distinguishes a business-rule violation from a malformed request in this project's API
   * conventions.
   *
   * <p>Run first, before {@link SessionPayloadRules} or {@link SessionExerciseResolver} touch the
   * exercise list at all: it is a pure check over two fields on the request itself, cheaper than
   * resolving anything, and a payload that fails it should not spend a visibility query first.
   *
   * <p>The absent-status case is folded in here rather than left for the caller to normalise first:
   * an absent {@code status} defaults to {@code DRAFT}, so it can never fail this invariant, and
   * repeating that fallback in two places would let them drift.
   */
  static void requireCompletionInvariant(CreateSessionRequest request) {
    requireCompletionInvariant(statusOf(request), request.completedAt());
  }

  /**
   * The identical BR-02 check, over {@link ReplaceSessionRequest} — the type that carries {@code
   * status} and {@code completedAt} on the other route that writes them both. {@code replace} runs
   * this ahead of the exercise rules for the same reason {@link #requireCompletionInvariant
   * (CreateSessionRequest)} does on create, and the two overloads share {@link
   * #requireCompletionInvariant(SessionStatus, Instant)} beneath them so the rule itself is stated
   * once.
   */
  static void requireCompletionInvariant(ReplaceSessionRequest request) {
    requireCompletionInvariant(defaultStatus(request.status()), request.completedAt());
  }

  private static void requireCompletionInvariant(SessionStatus status, Instant completedAt) {
    if (status == SessionStatus.COMPLETED && completedAt == null) {
      throw new BusinessRuleException("A completed session must record when it completed");
    }
  }

  /**
   * One {@code If-Match}, on the session — the same single aggregate-wide guard {@code
   * RoutineFieldWriter.requireVersion} states for a routine, carried one level: a session's
   * exercises and their own sets carry {@code version} columns of their own but no endpoint and no
   * independent addressing, so two clients editing different exercises of one session conflict —
   * which is what an aggregate means. Equality rather than {@code <=}: a version the row has never
   * reached is as wrong as a stale one, and accepting it would let a client write against a session
   * it has never seen.
   */
  static void requireVersion(WorkoutSession session, int ifMatch) {
    if (session.getVersion() != ifMatch) {
      throw new VersionConflictException("Session has changed", session.getVersion());
    }
  }

  /**
   * Every session-level field a replacement names, <b>including the ones it leaves out</b> — the
   * direct analogue of {@code RoutineFieldWriter.apply(Routine, ReplaceRoutineRequest)}. {@code
   * status} defaults to {@code DRAFT} exactly as {@link #newSession} does on create, since BR-02
   * has already run by the time this is called and cannot be bypassed by an absent value. {@code
   * userId} is absent from the request and untouched here: the owner is the authenticated caller,
   * never the payload, on every write path.
   *
   * <p>{@code resolvedPlaceId} arrives already resolved, not a {@link PlaceLinkResolver} to call
   * from here: {@link SessionReplaceWriter#replace} resolves it up front, ahead of the reconciler
   * and every child write, so a foreign or absent place refuses the whole replacement before
   * anything is touched. This method only writes what it is handed and cannot itself throw {@link
   * com.reprise.place.PlaceLinkException}.
   */
  static void apply(WorkoutSession session, ReplaceSessionRequest request, UUID resolvedPlaceId) {
    session.setPerformedOn(request.performedOn());
    session.setPlaceId(resolvedPlaceId);
    session.setStatus(defaultStatus(request.status()));
    session.setStartedAt(request.startedAt());
    session.setCompletedAt(request.completedAt());
    session.setDurationSeconds(request.durationSeconds());
    session.setPerceivedEffort(request.perceivedEffort());
    session.setNote(request.note());
    session.setClientUpdatedAt(request.clientUpdatedAt());
  }

  /**
   * Every field a patch names, <b>and none it leaves out</b> — the exact opposite of {@link
   * #apply(WorkoutSession, ReplaceSessionRequest, UUID)}, and the whole difference between {@code
   * PUT} and {@code PATCH}. A null here is a field the client did not mention, so writing it would
   * discard data nobody asked to remove. Nothing touches {@code status} or {@code completedAt}, and
   * nothing here could: {@link PatchSessionRequest} carries neither field, for the reasons stated
   * on that record. Nothing touches the exercise list either, for the same reason {@code
   * RoutineFieldWriter}'s own patch overload does not touch a routine's.
   *
   * <p>A field the request names in {@code clearFields} is then set to null; a place is cleared
   * without the resolver, since there is nothing to resolve.
   */
  static void apply(WorkoutSession session, PatchSessionRequest request, PlaceLinkResolver places) {
    setIfPresent(request.performedOn(), session::setPerformedOn);
    if (request.placeId() != null) {
      session.setPlaceId(places.resolve(session.getUserId(), request.placeId()));
    }
    setIfPresent(request.startedAt(), session::setStartedAt);
    setIfPresent(request.durationSeconds(), session::setDurationSeconds);
    setIfPresent(request.perceivedEffort(), session::setPerceivedEffort);
    setIfPresent(request.note(), session::setNote);
    setIfPresent(request.clientUpdatedAt(), session::setClientUpdatedAt);
    if (request.clearFields() != null) {
      request.clearFields().forEach(field -> clear(session, field));
    }
  }

  private static void clear(WorkoutSession session, PatchSessionRequest.ClearableField field) {
    switch (field) {
      case NOTE -> session.setNote(null);
      case PLACE_ID -> session.setPlaceId(null);
      case STARTED_AT -> session.setStartedAt(null);
      case DURATION_SECONDS -> session.setDurationSeconds(null);
      case PERCEIVED_EFFORT -> session.setPerceivedEffort(null);
    }
  }

  private static <T> void setIfPresent(T value, Consumer<T> setter) {
    if (value != null) {
      setter.accept(value);
    }
  }

  /**
   * Builds the row a create payload describes and writes it, returning <b>what the flush
   * produced</b> — the version Hibernate assigns during it is the value the client's next {@code
   * If-Match} must carry.
   *
   * <p>The primary key decides a re-used id, rather than a {@code SELECT} first, for the same
   * reason {@code RoutineFieldWriter.insert} does: two concurrent creates would both pass a
   * check-then-act and one of them would still meet the key. Only that key is translated; any other
   * constraint keeps its own exception and the advice's wording, because answering "a session with
   * that id already exists" to a broken foreign key would be a lie that reads like a diagnosis.
   *
   * <p>The repository arrives as a parameter, not a field of an injected component — the same
   * reason {@code RoutineFieldWriter.insert} takes one: {@code WorkoutSessionServiceCreateTest}
   * mocks the repository and drives the whole translation through it, and a collaborator holding
   * the repository would be mocked there instead and enforce nothing.
   *
   * <p>{@code routineId} is an internal parameter, not a field on {@link CreateSessionRequest}: it
   * names the routine {@code draftFromRoutine} composed this request from, a fact about that call
   * rather than a client assertion, and {@code create} — the request's other caller — always passes
   * {@code null}. Writing it inside this same {@code saveAndFlush} is what keeps a drafted
   * session's {@code version} at 0 and its {@code updatedAt} equal to its {@code created_at}, the
   * way any other freshly inserted row's do; a second {@code UPDATE} issued after this one would
   * bump both.
   */
  static WorkoutSession insert(
      WorkoutSessionRepository workoutSessionRepository,
      UUID userId,
      CreateSessionRequest request,
      UUID routineId,
      PlaceLinkResolver places,
      UUID mutationId) {
    try {
      WorkoutSession row =
          workoutSessionRepository.saveAndFlush(newSession(userId, request, routineId, places));
      if (request.clientUpdatedAt() != null) {
        workoutSessionRepository.recordClientStamp(row, null, mutationId);
      }
      return row;
    } catch (DataIntegrityViolationException e) {
      if (e.getCause() instanceof ConstraintViolationException violation
          && WORKOUT_SESSIONS_PRIMARY_KEY.equals(violation.getConstraintName())) {
        throw new DuplicateResourceException("A session with that id already exists");
      }
      throw e;
    }
  }

  private static WorkoutSession newSession(
      UUID userId, CreateSessionRequest request, UUID routineId, PlaceLinkResolver places) {
    WorkoutSession session = new WorkoutSession();
    session.setId(request.id() == null ? UuidV7.generate() : request.id());
    session.setUserId(userId);
    session.setRoutineId(routineId);
    session.setPerformedOn(request.performedOn());
    session.setPlaceId(places.resolve(userId, request.placeId()));
    session.setStatus(statusOf(request));
    session.setStartedAt(request.startedAt());
    session.setCompletedAt(request.completedAt());
    session.setDurationSeconds(request.durationSeconds());
    session.setPerceivedEffort(request.perceivedEffort());
    session.setNote(request.note());
    session.setClientUpdatedAt(request.clientUpdatedAt());
    return session;
  }

  /** {@code request.status()}, defaulted — see {@link #defaultStatus}. */
  private static SessionStatus statusOf(CreateSessionRequest request) {
    return defaultStatus(request.status());
  }

  /**
   * {@code status}, defaulted to {@code DRAFT} when a request omits it — matching {@code
   * workout_sessions.status}'s own column {@code DEFAULT}. Shared by {@link #statusOf} and {@link
   * #apply(WorkoutSession, ReplaceSessionRequest, UUID)} so the fallback is stated once for every
   * write path that can leave {@code status} unnamed.
   */
  private static SessionStatus defaultStatus(SessionStatus status) {
    return status == null ? SessionStatus.DRAFT : status;
  }
}
