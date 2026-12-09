package com.reprise.sync;

import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

/**
 * One mutation, one transaction.
 *
 * <p>A separate bean on purpose. Spring's {@code @Transactional} is proxy-based, so a self-call
 * from {@code SyncService}'s loop into its own annotated method would not start a transaction at
 * all and every mutation in a batch would share the caller's — silently turning this into the
 * batch-wide transaction spec §3.1 rejects, with no test failing to say so. Crossing a bean
 * boundary is what makes {@code REQUIRES_NEW} real.
 */
@Component
@RequiredArgsConstructor
class MutationApplier {

  private final SyncHandlerFactory handlers;

  @Transactional(propagation = Propagation.REQUIRES_NEW)
  public MutationOutcome applyInOwnTransaction(UUID userId, Mutation mutation) {
    return handlers.forType(mutation.entityType()).apply(userId, mutation);
  }
}
