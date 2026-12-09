package com.reprise.session;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validator;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.exception.BusinessRuleException;
import com.reprise.session.dto.request.CreateSessionRequest;
import com.reprise.session.dto.request.ReplaceSessionRequest;
import com.reprise.session.dto.response.WorkoutSessionResponse;

import lombok.RequiredArgsConstructor;

/**
 * Decides create-or-replace for an imported session, inside the package that owns both.
 *
 * <p>The version {@code replace} demands is read here, from the caller's own session, rather than
 * asked of the importer: an {@code If-Match} the client supplied for an import would be a version
 * it learnt from a file, not from the server.
 */
@Service
@RequiredArgsConstructor
class SessionImportWriterService implements SessionImportWriter {

  private final SessionOwnershipRepository ownershipRepository;
  private final WorkoutSessionRepository workoutSessions;
  private final SessionReader reader;
  private final SessionWriter writer;
  private final Validator validator;
  private final Clock clock;

  @Override
  @Transactional
  public ImportOutcome upsert(UUID userId, CreateSessionRequest request) {
    requireValid(request);
    if (request.id() != null && isOwnLiveSession(userId, request.id())) {
      WorkoutSessionResponse current = reader.get(userId, request.id());
      replace(userId, request, current);
      return ImportOutcome.UPDATED;
    }
    writer.create(userId, freeOfATakenId(request));
    return ImportOutcome.CREATED;
  }

  /**
   * BR-03's refusal is re-thrown naming the session, so an import that fails over one old day says
   * which one. Only this path: {@code PUT} and sync keep the plain message, and the exception type
   * they key on is untouched.
   */
  private void replace(UUID userId, CreateSessionRequest request, WorkoutSessionResponse current) {
    try {
      writer.replace(
          userId, request.id(), current.version(), asReplace(request, current.placeId()));
    } catch (ReopenWindowClosedException refused) {
      throw new BusinessRuleException(
          "Session "
              + current.performedOn()
              + " (id "
              + request.id()
              + ") was completed more than 48 hours ago and cannot be reopened by an import;"
              + " nothing was imported.");
    }
  }

  @Override
  @Transactional
  public void restampSince(UUID userId, Instant since) {
    workoutSessions.restampSince(userId, since, clock.instant());
  }

  @Override
  @Transactional(readOnly = true)
  public Set<UUID> replaceRefusals(UUID userId, List<CreateSessionRequest> requests) {
    Set<UUID> ids =
        requests.stream()
            .map(CreateSessionRequest::id)
            .filter(Objects::nonNull)
            .collect(Collectors.toCollection(LinkedHashSet::new));
    if (ids.isEmpty()) {
      return Set.of();
    }
    Map<UUID, WorkoutSession> own = new HashMap<>();
    ownershipRepository
        .findByIdInAndUserIdAndDeletedAtIsNull(ids, userId)
        .forEach(row -> own.put(row.getId(), row));
    Set<UUID> refused = new LinkedHashSet<>();
    for (CreateSessionRequest request : requests) {
      WorkoutSession row = request.id() == null ? null : own.get(request.id());
      if (row != null
          && !SessionStateMachine.replaceAllowed(
              row, asReplace(request, row.getPlaceId()), clock)) {
        refused.add(request.id());
      }
    }
    return refused;
  }

  /**
   * The request, with its id dropped when that id already names a row.
   *
   * <p>The replace branch above handles the caller's own LIVE session. Everything else that still
   * carries a taken id would hit the primary key: a session of the caller's own that they have
   * since deleted -- the ordinary case, restoring a backup that still contains it -- and, in
   * theory, another account's, which the importer's guard refuses long before here. Keeping the id
   * would fail the whole import over one deleted day, and reviving the tombstone would undo a
   * delete the user made and that every other device has already synced. The training comes back as
   * a new row instead.
   */
  private CreateSessionRequest freeOfATakenId(CreateSessionRequest request) {
    if (request.id() == null
        || ownershipRepository.existingSessionIds(List.of(request.id())).isEmpty()) {
      return request;
    }
    return new CreateSessionRequest(
        null,
        request.performedOn(),
        request.placeId(),
        request.status(),
        request.startedAt(),
        request.completedAt(),
        request.durationSeconds(),
        request.perceivedEffort(),
        request.note(),
        request.routineId(),
        request.clientUpdatedAt(),
        request.exercises());
  }

  /**
   * Every bound the REST route gets from {@code @Valid} on its controller.
   *
   * <p>This port has no controller in front of it: a request built from an uploaded file reaches
   * the writers with nothing having checked it, so a file carrying an effort of 99 or a note past
   * its column width would be answered by the database rather than by a field-level 400. The
   * violation is thrown as the same {@link ConstraintViolationException} the global handler already
   * turns into an RFC 9457 problem with an {@code errors} array, so the caller is told which field
   * and why -- and the check runs before the create/replace decision, because a refusal must not
   * depend on which branch the request would have taken.
   */
  private void requireValid(CreateSessionRequest request) {
    Set<ConstraintViolation<CreateSessionRequest>> violations = validator.validate(request);
    if (!violations.isEmpty()) {
      throw new ConstraintViolationException(violations);
    }
  }

  private boolean isOwnLiveSession(UUID userId, UUID sessionId) {
    return !ownershipRepository.ownSessionIds(userId, List.of(sessionId)).isEmpty();
  }

  /**
   * {@code routineId} is deliberately absent from replace: the link is write-once provenance.
   *
   * <p><b>The place falls back to the one already on the row.</b> A replacement normally means
   * every field, including the ones it leaves out -- but an imported file carries a place's NAME
   * and never its id ({@code ImportWriteBuilder}), and place names are deliberately not unique per
   * owner (V16), so the importer cannot resolve one. A null from it means "not carried", not "clear
   * it": restoring a backup would otherwise strip the place off every session in it. An importer
   * that ever does carry an id still wins, because its value is only replaced when absent.
   */
  private static ReplaceSessionRequest asReplace(CreateSessionRequest request, UUID currentPlace) {
    return new ReplaceSessionRequest(
        request.performedOn(),
        request.placeId() == null ? currentPlace : request.placeId(),
        request.status(),
        request.startedAt(),
        request.completedAt(),
        request.durationSeconds(),
        request.perceivedEffort(),
        request.note(),
        request.clientUpdatedAt(),
        request.exercises(),
        null);
  }
}
