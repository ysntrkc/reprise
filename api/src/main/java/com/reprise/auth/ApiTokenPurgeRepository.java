package com.reprise.auth;

import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.springframework.stereotype.Repository;

import lombok.RequiredArgsConstructor;

@Repository
@RequiredArgsConstructor
class ApiTokenPurgeRepository {

  private final EntityManager entityManager;

  int deleteScopes(UUID userId) {
    return entityManager
        .createNativeQuery(
            """
            DELETE FROM api_token_scopes s USING api_tokens t
            WHERE s.token_id = t.id AND t.user_id = :userId
            """)
        .setParameter("userId", userId)
        .executeUpdate();
  }

  int deleteTokens(UUID userId) {
    return entityManager
        .createNativeQuery("DELETE FROM api_tokens WHERE user_id = :userId")
        .setParameter("userId", userId)
        .executeUpdate();
  }
}
