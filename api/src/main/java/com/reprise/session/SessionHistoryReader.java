package com.reprise.session;

import java.time.LocalDate;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Historical facts about a caller's sessions, tombstones included, for readers that must name a
 * session a record still links to after it was deleted — the symptom export. Kept apart from {@link
 * SessionReader} so that a caller needing only these two lookups depends on nothing else.
 */
public interface SessionHistoryReader {

  /**
   * Dates for the given sessions of the caller's, including tombstoned sessions. Foreign or absent
   * session ids are simply omitted from the returned map. An empty input yields an empty map.
   */
  Map<UUID, LocalDate> performedOnIncludingDeleted(UUID userId, Set<UUID> sessionIds);

  /**
   * The subset of the given session ids that belong to the caller and are soft-deleted. Foreign,
   * live, or absent session ids are excluded. An empty input yields an empty set.
   */
  Set<UUID> deletedSessionIds(UUID userId, Set<UUID> sessionIds);
}
