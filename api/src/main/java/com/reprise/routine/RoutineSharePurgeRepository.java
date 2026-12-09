package com.reprise.routine;

import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.springframework.stereotype.Repository;

import lombok.RequiredArgsConstructor;

@Repository
@RequiredArgsConstructor
class RoutineSharePurgeRepository {

  private final EntityManager entityManager;

  int deleteForUser(UUID userId) {
    return entityManager
        .createNativeQuery(
            "DELETE FROM routine_shares "
                + "WHERE shared_by_user_id = :userId OR shared_with_user_id = :userId "
                + "OR routine_id IN (SELECT id FROM routines WHERE owner_id = :userId)")
        .setParameter("userId", userId)
        .executeUpdate();
  }
}
