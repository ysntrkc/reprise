package com.reprise.session;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

/** {@link SessionOwnership}, one query per level and none at all for an empty list. */
@Service
@RequiredArgsConstructor
class SessionOwnershipService implements SessionOwnership {

  private final SessionOwnershipRepository repository;

  @Override
  @Transactional(readOnly = true)
  public Set<UUID> foreignSessionIds(UUID userId, Collection<UUID> sessionIds) {
    return foreign(userId, sessionIds, repository::foreignSessionIds);
  }

  @Override
  @Transactional(readOnly = true)
  public Set<UUID> foreignSessionExerciseIds(UUID userId, Collection<UUID> sessionExerciseIds) {
    return foreign(userId, sessionExerciseIds, repository::foreignSessionExerciseIds);
  }

  @Override
  @Transactional(readOnly = true)
  public Set<UUID> foreignSetIds(UUID userId, Collection<UUID> setIds) {
    return foreign(userId, setIds, repository::foreignSetIds);
  }

  private static Set<UUID> foreign(
      UUID userId,
      Collection<UUID> ids,
      BiFunction<UUID, Collection<UUID>, ? extends Collection<UUID>> query) {
    if (ids == null || ids.isEmpty()) {
      return Set.of();
    }
    return new LinkedHashSet<>(query.apply(userId, ids));
  }
}
