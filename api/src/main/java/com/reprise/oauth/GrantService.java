package com.reprise.oauth;

import java.net.URI;
import java.time.Clock;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.apitoken.ApiScope;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.oauth.dto.GrantResponse;

import lombok.RequiredArgsConstructor;

/** Lists and revokes the caller's connected assistants. */
@Service
@RequiredArgsConstructor
class GrantService {

  private final OAuthGrantRepository grants;
  private final Clock clock;

  @Transactional(readOnly = true)
  List<GrantResponse> list(UUID userId) {
    return grants.findUsable(userId, clock.instant()).stream()
        .map(GrantService::toResponse)
        .toList();
  }

  /** Revokes a live grant of the caller; another user's or an already revoked one is a 404. */
  @Transactional
  void revoke(UUID userId, UUID id) {
    if (grants.revokeOwned(id, userId, clock.instant()) == 0) {
      throw new ResourceNotFoundException("Grant not found");
    }
  }

  private static GrantResponse toResponse(OAuthGrant grant) {
    return new GrantResponse(
        grant.getId(),
        grant.getClientName(),
        URI.create(grant.getClientId()).getHost(),
        grant.getScopes().stream().map(ApiScope::wire).sorted().toList(),
        grant.getCreatedAt(),
        grant.getLastUsedAt());
  }
}
