package com.reprise.session;

import static java.util.stream.Collectors.toMap;

import java.time.LocalDate;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

/** The one implementation of {@link SessionHistoryReader}; both reads are owner-scoped queries. */
@Service
@RequiredArgsConstructor
class HistoricalSessionLookup implements SessionHistoryReader {

  private final WorkoutSessionRepository repository;

  @Override
  @Transactional(readOnly = true)
  public Map<UUID, LocalDate> performedOnIncludingDeleted(UUID userId, Set<UUID> sessionIds) {
    if (sessionIds.isEmpty()) {
      return Map.of();
    }
    return repository.findHistoricalDates(userId, sessionIds).stream()
        .collect(toMap(row -> (UUID) row[0], row -> (LocalDate) row[1]));
  }

  @Override
  @Transactional(readOnly = true)
  public Set<UUID> deletedSessionIds(UUID userId, Set<UUID> sessionIds) {
    if (sessionIds.isEmpty()) {
      return Set.of();
    }
    return repository.findDeletedSessionIds(userId, sessionIds);
  }
}
