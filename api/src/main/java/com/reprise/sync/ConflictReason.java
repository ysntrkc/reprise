package com.reprise.sync;

/**
 * Why a mutation was not applied. {@code VERSION_MISMATCH}, {@code DELETED}, {@code NOT_FOUND} and
 * {@link #DATE_TAKEN} are disagreements: the server understood the mutation and declined it, and
 * the client's job is to show a person two versions and let them choose. {@code FORBIDDEN} and
 * {@code MALFORMED} are permanent refusals with nobody to ask — the client should drop the mutation
 * and report it, not retry it. {@link #APPLY_FAILED} and {@link #UNRESOLVED_REFERENCE} mean retry:
 * the former names an unexpected server-side fault; the latter names a session, exercise or issue
 * link that has not resolved for this user. Both retain the mutation in the client's outbox rather
 * than failing the whole request: spec §3.1's argument that one bad mutation must not cost a client
 * the other 499 applies to a fault exactly as it does to an ordinary conflict.
 *
 * <p>The partition is the point. A client that cannot tell a permanent refusal from a transient
 * fault either bothers a user with something unresolvable ({@code APPLY_FAILED} treated as a
 * disagreement) or retries something that can never work ({@code MALFORMED} treated as a fault).
 */
public enum ConflictReason {
  /** {@code baseVersion} is not the row's current version, or was null for a row that exists. */
  VERSION_MISMATCH,
  /** The target is tombstoned server-side. Spec §3.4: never resurrected silently. */
  DELETED,
  /**
   * The mutation names a row that never existed — a {@code DELETE}, or an {@code UPSERT} carrying a
   * {@code baseVersion}.
   */
  NOT_FOUND,
  /** The row exists and belongs to another user. Carries no payload — that would be an oracle. */
  FORBIDDEN,
  /**
   * The server could not apply the mutation at all — an unexpected fault, not a disagreement. Spec
   * §3.3: it carries no {@code serverVersion} and no {@code serverPayload}, so a client that
   * treated it as a disagreement would open a comparison view with nothing on one side and ask the
   * user to resolve something no user can resolve. The honest client action is an unattended retry,
   * not a choice between two copies.
   *
   * <p>Also reported for a create that loses a race for its own id — spec §3.3: not {@code
   * MALFORMED}, because the row already looked absent a moment before the insert, so the same bytes
   * would have succeeded a moment earlier. That is the operational definition of transient, and the
   * retry converges deterministically: the losing client's next attempt finds the row and gets
   * {@code VERSION_MISMATCH} with the server copy, the resolvable answer to "this id is taken".
   * Reporting it permanent would tell an offline client to discard a create that exists nowhere but
   * its own IndexedDB — the data loss Key Decision 1 exists to prevent.
   */
  APPLY_FAILED,
  /**
   * The mutation itself is invalid — an {@code UPSERT} with no payload, a {@code DELETE} with no
   * {@code baseVersion}, a payload that will not bind, or a business rule the payload breaks. Spec
   * §3.3: unlike {@link #APPLY_FAILED}, this is <em>permanent</em> — it fails identically on every
   * retry — so reporting it as a fault would build an infinite retry loop into every client that
   * trusts the contract. Declared after the original five reasons.
   *
   * <p><b>Not</b> a create racing an existing id for its own row — {@link #APPLY_FAILED}'s own
   * javadoc records why that one is transient, not permanent, despite looking like a shape
   * violation at first glance.
   */
  MALFORMED,
  /**
   * BR-03: the replace would reopen a session completed more than 48 hours before the reopen it
   * claims, clamped by what the server knows. Carries {@code serverVersion} and {@code
   * serverPayload} like {@link #VERSION_MISMATCH}, so the client can offer the user the server's
   * copy or their own changes left completed. Not {@link #MALFORMED}: that dead-letters, and the
   * refused payload may hold a whole workout.
   */
  REOPEN_WINDOW_CLOSED,
  /**
   * A symptom's optional session, exercise or issue id is absent or belongs to another user. One
   * reason covers both cases so the refusal does not reveal whether the id exists. The client
   * retries and offers a link repair; no server copy is returned.
   */
  UNRESOLVED_REFERENCE,
  /**
   * BR-04: a pushed body measurement would be a second live row for a date another live row of the
   * same user already holds — a create, or a replace that moves the date. Carries that other row as
   * {@code serverPayload} (its own {@code id}, {@code version} and fields) and its version as
   * {@code serverVersion}, so the client can show both and let the user keep one: keeping the
   * pushed values replaces the other row at that version, keeping the other drops the push. Not
   * {@link #MALFORMED}: the offline row exists nowhere but the device, and dead-lettering it would
   * be the data loss Key Decision 1 forbids.
   *
   * <p>A push that loses the date to a concurrent write after the handler's check reports {@link
   * #APPLY_FAILED} instead: the unique index refuses it after Postgres has aborted the transaction,
   * so the other row cannot be read there. The retry meets the check and answers this reason.
   */
  DATE_TAKEN
}
