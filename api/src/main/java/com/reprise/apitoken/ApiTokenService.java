package com.reprise.apitoken;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.auth.TokenHasher;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.BusinessRuleException;
import com.reprise.exception.InvalidRequestException;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.exception.UnauthenticatedException;
import com.reprise.security.JwtService;
import com.reprise.user.User;
import com.reprise.user.UserRepository;

import lombok.RequiredArgsConstructor;

/** Owns API token management and supplies the authentication and revocation ports. */
@Service
@RequiredArgsConstructor
class ApiTokenService implements ApiTokenAuthenticator, ApiTokenRevoker {
  private static final Logger LOG = LoggerFactory.getLogger(ApiTokenService.class);
  private static final String PREFIX = "rpr_live_";
  private static final int DEFAULT_EXPIRY_DAYS = 90;
  private static final int MAX_LIVE_TOKENS = 10;

  private final ApiTokenRepository tokens;
  private final UserRepository users;
  private final ApiTokenToucher toucher;
  private final Clock clock;

  @Transactional
  public CreatedToken create(
      UUID owner, long credentialsStamp, String name, Set<ApiScope> scopes, Integer expiresInDays) {
    User user =
        users
            .findByIdForUpdate(owner)
            .orElseThrow(() -> new UnauthenticatedException("Authentication is required"));
    if (user.getCredentialsChangedAt() == null
        || JwtService.epochMicros(user.getCredentialsChangedAt()) != credentialsStamp) {
      throw new UnauthenticatedException("Authentication is required");
    }
    if (user.getDeletionRequestedAt() != null) {
      throw new BusinessRuleException("Account deletion is pending");
    }
    String cleanName = validateName(name);
    validateScopes(scopes);
    int days = validateDays(expiresInDays);
    Instant now = clock.instant();
    if (tokens.countLiveByUserId(owner, now) >= MAX_LIVE_TOKENS) {
      throw new BusinessRuleException("At most 10 live API tokens are allowed");
    }
    String raw = PREFIX + TokenHasher.newRawToken();
    ApiToken token = new ApiToken();
    token.setId(UuidV7.generate());
    token.setUserId(owner);
    token.setName(cleanName);
    token.setScopes(scopes);
    token.setTokenHash(TokenHasher.sha256Hex(raw));
    token.setTokenPrefix(raw.substring(PREFIX.length(), PREFIX.length() + 8));
    token.setExpiresAt(now.plus(days, ChronoUnit.DAYS));
    return new CreatedToken(tokens.save(token), raw);
  }

  @Transactional(readOnly = true)
  public List<ApiToken> list(UUID owner) {
    return tokens.findLiveByUserId(owner, clock.instant());
  }

  @Transactional(readOnly = true)
  public CurrentApiTokenResponse current(UUID tokenId, boolean writeToolsEnabled) {
    return tokens
        .findById(tokenId)
        .map(token -> CurrentApiTokenResponse.from(token, writeToolsEnabled))
        .orElseThrow(() -> new ResourceNotFoundException("API token not found"));
  }

  @Transactional
  public void revoke(UUID owner, UUID id) {
    ApiToken token =
        tokens.findById(id).orElseThrow(() -> new ResourceNotFoundException("API token not found"));
    if (!owner.equals(token.getUserId())) {
      throw new ResourceNotFoundException("API token not found");
    }
    if (token.getRevokedAt() == null) {
      tokens.revoke(id, owner, clock.instant());
    }
  }

  @Override
  public Optional<AuthenticatedToken> authenticate(String raw) {
    if (raw == null || !raw.startsWith(PREFIX)) {
      return Optional.empty();
    }
    Optional<ApiToken> found = tokens.findByTokenHash(TokenHasher.sha256Hex(raw));
    Instant now = clock.instant();
    if (found.isEmpty() || !found.get().isLive(now)) {
      return Optional.empty();
    }
    ApiToken token = found.get();
    // Recording last use is approximate and must never deny a valid token.
    try {
      toucher.touch(token.getId(), now);
    } catch (RuntimeException e) {
      LOG.warn("Failed to record last use for API token id={}: {}", token.getId(), e.getMessage());
    }
    return Optional.of(new AuthenticatedToken(token.getId(), token.getUserId(), token.getScopes()));
  }

  @Override
  @Transactional
  public void revokeAll(UUID userId) {
    tokens.revokeAll(userId, clock.instant());
  }

  private static String validateName(String name) {
    String clean = name == null ? "" : name.trim();
    if (clean.isEmpty() || clean.length() > 80) {
      throw new InvalidRequestException("API token name must have 1 to 80 characters");
    }
    return clean;
  }

  private static void validateScopes(Set<ApiScope> scopes) {
    if (scopes == null || scopes.isEmpty() || scopes.stream().anyMatch(scope -> scope == null)) {
      throw new InvalidRequestException("Choose at least one supported API token scope");
    }
  }

  private static int validateDays(Integer requested) {
    int days = requested == null ? DEFAULT_EXPIRY_DAYS : requested;
    if (days < 1 || days > 365) {
      throw new InvalidRequestException("API token expiry must be 1 to 365 days");
    }
    return days;
  }
}
