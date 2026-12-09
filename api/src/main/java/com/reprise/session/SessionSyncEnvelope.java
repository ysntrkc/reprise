package com.reprise.session;

import com.reprise.session.dto.request.CreateSessionRequest;
import com.reprise.session.dto.request.ReplaceSessionRequest;
import com.reprise.sync.Mutation;

/**
 * The envelope substitution {@link SessionSyncHandler#bind} applies to a converted payload before
 * validation — extracted for the identical {@code FileLength} reason {@link SessionWritePipeline}
 * and {@link SessionFieldWriter} were: {@code SessionSyncHandler} reached the 300-line limit once
 * {@code routineId} joined the fields {@link #applyEnvelope(CreateSessionRequest, Mutation)}
 * carries through unchanged.
 *
 * <p>The envelope's {@code entityId} and {@code clientUpdatedAt} are authoritative over anything
 * the payload itself carries: spec §2's wire shape names both as siblings of {@code payload}, not
 * fields inside it. A create that trusted the payload's own (usually absent) {@code id} would store
 * the row under a fresh UUID while reporting the client's id applied — Key Decision 1's "ids stay
 * stable across the boundary" broken on the very first sync.
 *
 * <p>{@code routineId} rides along untouched on the create overload, exactly as {@code note} and
 * every other payload field does: it is not part of the envelope, so nothing here substitutes it.
 * This is the route that matters most for it — a session composed offline from a routine reaches
 * the server through a push, not through {@code POST /workout-sessions}, which has no network to be
 * reached over — so a version that nulled it here would silently drop the link on exactly the path
 * {@code SessionRoutineLinkResolver} exists for. {@link ReplaceSessionRequest} carries no such
 * field at all, for the reason {@link CreateSessionRequest}'s own javadoc gives.
 *
 * <p>{@code reopenedAt} falls back to the envelope's {@code clientUpdatedAt} when the payload omits
 * it — a bundle predating the field never sends one, and {@code clientUpdatedAt}, the last local
 * edit, is never earlier than the reopen, so the fallback can only err towards refusal (spec §3.5).
 */
final class SessionSyncEnvelope {

  private SessionSyncEnvelope() {}

  static CreateSessionRequest applyEnvelope(CreateSessionRequest request, Mutation mutation) {
    return new CreateSessionRequest(
        mutation.entityId(),
        request.performedOn(),
        request.placeId(),
        request.status(),
        request.startedAt(),
        request.completedAt(),
        request.durationSeconds(),
        request.perceivedEffort(),
        request.note(),
        request.routineId(),
        mutation.clientUpdatedAt(),
        request.exercises());
  }

  static ReplaceSessionRequest applyEnvelope(ReplaceSessionRequest request, Mutation mutation) {
    return new ReplaceSessionRequest(
        request.performedOn(),
        request.placeId(),
        request.status(),
        request.startedAt(),
        request.completedAt(),
        request.durationSeconds(),
        request.perceivedEffort(),
        request.note(),
        mutation.clientUpdatedAt(),
        request.exercises(),
        request.reopenedAt() == null ? mutation.clientUpdatedAt() : request.reopenedAt());
  }
}
