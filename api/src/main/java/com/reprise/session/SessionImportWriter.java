package com.reprise.session;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.reprise.session.dto.request.CreateSessionRequest;

/**
 * Writes one session that arrived in an import, creating it or replacing the caller's existing one
 * with the same id.
 *
 * <p>A port because {@code SessionWriter} is package-private and stays that way (Key Decision 11):
 * the importer must not hold the session package's write surface, only the one operation it needs.
 * The choice between create and replace, and the version that replace requires, both live here --
 * in the package that owns the rows -- rather than in a caller that would have to read a session
 * just to learn its version.
 */
public interface SessionImportWriter {

  /**
   * Creates the session, or replaces it when {@code request.id()} already names a live session of
   * {@code userId}'s. Replacing is what keeps importing the same file twice from duplicating it.
   *
   * <p><b>Any other taken id is created under a fresh one.</b> That covers the case a restore runs
   * into constantly -- a session of the caller's own that they have since deleted, whose id the
   * tombstone still holds -- and, in theory, another account's id, which the importer's own guard
   * refuses long before here. Neither is replaced: one deleted day must not fail a whole restore,
   * and reviving a tombstone would undo a delete every other device has already synced.
   */
  ImportOutcome upsert(UUID userId, CreateSessionRequest request);

  /**
   * Which of {@code requests} would be refused by BR-03 (the 48-hour reopen window) if {@link
   * #upsert} replaced the caller's session with them. Read-only: it builds each replacement exactly
   * as {@code upsert} does and asks the same rule, without writing. A request whose id does not
   * name one of {@code userId}'s live sessions is a create, which BR-03 never refuses, so it is
   * never in the result. With no client {@code reopenedAt} in a file, each is judged at the server
   * clock now.
   *
   * @return the ids of the refused sessions
   */
  Set<UUID> replaceRefusals(UUID userId, List<CreateSessionRequest> requests);

  /**
   * Moves {@code updated_at} to now on every session of {@code userId}'s stamped at or after {@code
   * since}, as the last write of an import. A row is stamped when written but visible only at
   * commit, and a pull's cursor trusts that the gap is shorter than {@code PullAssembler.LAG}; an
   * import can outlast it, so the stamp is renewed just before commit. {@code version} is left
   * alone.
   */
  void restampSince(UUID userId, Instant since);

  /** Which of the two happened, so an importer can report created and updated separately. */
  enum ImportOutcome {
    CREATED,
    UPDATED
  }
}
