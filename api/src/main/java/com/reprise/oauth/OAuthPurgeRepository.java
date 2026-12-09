package com.reprise.oauth;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.springframework.stereotype.Repository;

import lombok.RequiredArgsConstructor;

/**
 * Hard deletes of OAuth rows, children before parents: a user's, for the account purge, and the
 * stale ones the cleanup job sweeps.
 */
@Repository
@RequiredArgsConstructor
class OAuthPurgeRepository {

  private final EntityManager entityManager;

  int deleteTokens(UUID userId) {
    return entityManager
        .createNativeQuery(
            """
            DELETE FROM oauth_tokens t USING oauth_grants g
            WHERE t.grant_id = g.id AND g.user_id = :userId
            """)
        .setParameter("userId", userId)
        .executeUpdate();
  }

  int deleteScopes(UUID userId) {
    return entityManager
        .createNativeQuery(
            """
            DELETE FROM oauth_grant_scopes s USING oauth_grants g
            WHERE s.grant_id = g.id AND g.user_id = :userId
            """)
        .setParameter("userId", userId)
        .executeUpdate();
  }

  int deleteGrants(UUID userId) {
    return entityManager
        .createNativeQuery("DELETE FROM oauth_grants WHERE user_id = :userId")
        .setParameter("userId", userId)
        .executeUpdate();
  }

  /**
   * A grant is stale when it was revoked before {@code revokedCutoff}, or when it is older than
   * {@code idleCutoff} and none of its refresh tokens outlives {@code idleCutoff}. The age test
   * keeps a grant that is mid-issue (no token rows yet) from being swept.
   */
  private static final String STALE_GRANTS =
      """
      SELECT g.id FROM oauth_grants g
      WHERE g.revoked_at < :revokedCutoff
         OR (g.created_at < :idleCutoff
             AND NOT EXISTS (SELECT 1 FROM oauth_tokens t
                             WHERE t.grant_id = g.id AND t.kind = 'REFRESH'
                               AND t.expires_at > :idleCutoff))
      """;

  int deleteTokensOfStaleGrants(Instant revokedCutoff, Instant idleCutoff) {
    return staleDelete("DELETE FROM oauth_tokens WHERE grant_id IN (", revokedCutoff, idleCutoff);
  }

  int deleteScopesOfStaleGrants(Instant revokedCutoff, Instant idleCutoff) {
    return staleDelete(
        "DELETE FROM oauth_grant_scopes WHERE grant_id IN (", revokedCutoff, idleCutoff);
  }

  int deleteStaleGrants(Instant revokedCutoff, Instant idleCutoff) {
    return staleDelete("DELETE FROM oauth_grants WHERE id IN (", revokedCutoff, idleCutoff);
  }

  /**
   * Deletes lapsed tokens of one kind. Refresh tokens must outlive the grant rule's window: it
   * judges a grant by its newest refresh token, so deleting one early would make a live grant look
   * refresh-less.
   */
  int deleteTokensExpiredBefore(String kind, Instant cutoff) {
    return entityManager
        .createNativeQuery("DELETE FROM oauth_tokens WHERE kind = :kind AND expires_at < :cutoff")
        .setParameter("kind", kind)
        .setParameter("cutoff", cutoff)
        .executeUpdate();
  }

  private int staleDelete(String head, Instant revokedCutoff, Instant idleCutoff) {
    return entityManager
        .createNativeQuery(head + STALE_GRANTS + ")")
        .setParameter("revokedCutoff", revokedCutoff)
        .setParameter("idleCutoff", idleCutoff)
        .executeUpdate();
  }
}
