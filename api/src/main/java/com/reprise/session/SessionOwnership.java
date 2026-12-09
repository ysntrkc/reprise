package com.reprise.session;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/**
 * Which ids in a payload belong to somebody other than the caller, at each of the three levels a
 * session has.
 *
 * <p>A port rather than a widened repository, for {@link SessionReader}'s reason: the session
 * repositories stay package-private, so no other feature reaches past this rule into the rows.
 *
 * <p><b>An id that names no row is not foreign.</b> Clients mint UUIDv7 ids offline and send them
 * with the row they create (Key Decision 1), so an unknown id is a row that does not exist yet, not
 * a refusal. What these methods answer is narrower and is the only question an importer may ask: of
 * the ids that DO name a row, which ones are someone else's.
 *
 * <p>Tombstones are deliberately not filtered. A soft-deleted row still has an owner, and hiding it
 * here would report a stranger's deleted session as "free to write over".
 *
 * <p>Whole-list on purpose: an upload carries hundreds of ids and a call per id is hundreds of
 * round trips for a question three {@code IN} clauses answer.
 */
public interface SessionOwnership {

  /** Of these session ids, those that exist and belong to someone other than {@code userId}. */
  Set<UUID> foreignSessionIds(UUID userId, Collection<UUID> sessionIds);

  /** Of these session-exercise ids, those whose session belongs to someone else. */
  Set<UUID> foreignSessionExerciseIds(UUID userId, Collection<UUID> sessionExerciseIds);

  /** Of these set ids, those whose session belongs to someone else. */
  Set<UUID> foreignSetIds(UUID userId, Collection<UUID> setIds);
}
