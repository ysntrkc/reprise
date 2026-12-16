package com.reprise.sync;

import java.util.UUID;

/**
 * What became of one mutation. A conflict is a result, not an exception: {@code SyncService}
 * records it and continues to mutation n+1, because one stale row must not cost a user the other
 * 499.
 *
 * <p>{@code serverPayload} is the server's whole copy, carried inline. {@code CLAUDE.md} names sync
 * as the one place both copies travel together — everywhere else a 409 sends the client back for a
 * {@code GET} it has to make anyway, but here the user is shown both and the server copy is already
 * loaded. {@link ConflictReason#FORBIDDEN} is the exception: it carries none, because returning
 * another user's row to prove it is theirs is an existence oracle.
 *
 * <p>The record component is {@code wasApplied}, not {@code applied}: the brief names the static
 * factory below {@code applied()}, and a record component's implicit accessor must return the
 * component's own type, so a same-named static method returning {@code MutationOutcome} does not
 * compile alongside it (javac: "return type of accessor method applied() must match the type of
 * record component applied"). The factory name is fixed by the given test, so the field moved
 * instead.
 */
public record MutationOutcome(
    boolean wasApplied,
    ConflictReason reason,
    Integer serverVersion,
    Object serverPayload,
    Integer stampVersion,
    UUID stampMutationId) {

  public static MutationOutcome applied() {
    return new MutationOutcome(true, null, null, null, null, null);
  }

  public static MutationOutcome conflict(
      ConflictReason reason, Integer serverVersion, Object serverPayload) {
    return conflict(reason, serverVersion, serverPayload, null);
  }

  public static MutationOutcome conflict(
      ConflictReason reason, Integer serverVersion, Object serverPayload, Integer stampVersion) {
    return conflict(reason, serverVersion, serverPayload, stampVersion, null);
  }

  public static MutationOutcome conflict(
      ConflictReason reason,
      Integer serverVersion,
      Object serverPayload,
      Integer stampVersion,
      UUID stampMutationId) {
    return new MutationOutcome(
        false,
        reason,
        serverVersion,
        serverPayload,
        stampVersion,
        reason == ConflictReason.VERSION_MISMATCH ? stampMutationId : null);
  }

  public static MutationOutcome forbidden() {
    return conflict(ConflictReason.FORBIDDEN, null, null);
  }
}
