package com.reprise.session;

import java.util.UUID;

import com.reprise.exception.ResourceNotFoundException;

/**
 * A session the caller may see: theirs, and not tombstoned. Anything else is 404 — a session that
 * does not exist, one that was deleted and one belonging to someone else are one answer, because a
 * distinguishable refusal tells the caller that a stranger's session exists. {@link
 * WorkoutSessionRepository#findByIdAndUserIdAndDeletedAtIsNull} already folds both the owner scope
 * and the tombstone filter into its query, the same single-lookup shape {@code
 * com.reprise.routine.RoutineService#require} builds from two separate {@code filter} calls.
 *
 * <p>Extracted from {@link WorkoutSessionService}, which was at the {@code FileLength} checkstyle
 * limit before {@link SessionReader#exportRows} was added to it — the same reason {@link
 * SessionWritePipeline} and {@link SessionFromRoutineDrafter} were extracted from it earlier.
 */
final class SessionOwnershipGuard {

  private SessionOwnershipGuard() {}

  static WorkoutSession require(
      WorkoutSessionRepository workoutSessionRepository, UUID userId, UUID sessionId) {
    return workoutSessionRepository
        .findByIdAndUserIdAndDeletedAtIsNull(sessionId, userId)
        .orElseThrow(() -> new ResourceNotFoundException("Session not found"));
  }
}
