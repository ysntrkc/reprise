package com.reprise.session;

import java.util.UUID;

import com.reprise.session.dto.request.CompleteSessionRequest;
import com.reprise.session.dto.request.CreateSessionRequest;
import com.reprise.session.dto.request.DraftSessionRequest;
import com.reprise.session.dto.request.PatchSessionRequest;
import com.reprise.session.dto.request.ReplaceSessionRequest;
import com.reprise.session.dto.response.WorkoutSessionResponse;

/**
 * Write access to one caller's session aggregate — every method that mutates a session, its
 * exercises or their sets. See {@link SessionReader} for the split's rationale.
 *
 * <p>{@code replace} and {@code patch} follow what is actually built, not {@code
 * docs/reprise-specification.md}'s single illustrative {@code update}: the API specifies both
 * {@code PUT} and {@code PATCH}, so it is the document that is out of date, and task 14 of this
 * sub-project brings it back into agreement.
 *
 * <p>{@code complete} and {@code reopen} are the two transitions of the state diagram {@code
 * docs/reprise-database-schema.md} draws for a session. Mechanism and reasoning for both: {@link
 * SessionStateMachine}.
 */
interface SessionWriter {

  WorkoutSessionResponse create(UUID userId, CreateSessionRequest request, UUID mutationId);

  WorkoutSessionResponse replace(
      UUID userId, UUID sessionId, int ifMatch, ReplaceSessionRequest request, UUID mutationId);

  WorkoutSessionResponse patch(
      UUID userId, UUID sessionId, int ifMatch, PatchSessionRequest request);

  WorkoutSessionResponse complete(
      UUID userId, UUID sessionId, int ifMatch, CompleteSessionRequest request);

  WorkoutSessionResponse reopen(UUID userId, UUID sessionId, int ifMatch);

  void delete(UUID userId, UUID sessionId, int ifMatch);

  /**
   * A new {@code DRAFT} session composed from one of the caller's routines, its sets prefilled from
   * what each exercise weighed the last time it was completed. Rules: {@link SessionDraftFactory}.
   *
   * <p>{@code dryRun} composes everything and writes nothing, answering a body whose {@code
   * updatedAt} is null because no row was audited. It is the {@code dryRun} contract {@code
   * docs/reprise-mcp-server.md} promises every write tool, implemented at the REST layer here for
   * the first time.
   */
  WorkoutSessionResponse draftFromRoutine(
      UUID userId, UUID routineId, DraftSessionRequest request, boolean dryRun);
}
