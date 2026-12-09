package com.reprise.auth;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.reprise.auth.dto.response.TokenPairResponse;
import com.reprise.common.util.UuidV7;
import com.reprise.security.JwtProperties;
import com.reprise.security.JwtService;
import com.reprise.user.User;
import com.reprise.user.UserMapper;

import lombok.RequiredArgsConstructor;

/**
 * What a session physically is: one refresh generation on disk, one signed access token, and the
 * lifetime quoted back to the client. Registration, login and rotation all end here.
 *
 * <p>Split out of {@link AuthService} along the seam {@code AuthRateLimiter} and {@code
 * FixedWindowCounter} already use — policy from mechanism. <em>Whether</em> a caller may have a
 * session is an argument about invitations, bcrypt, replay detection and lock ordering, and lives
 * next to those; <em>what</em> a session is made of is arithmetic over a row and a set of claims,
 * and lives here. Nothing in this file knows what a password or an invitation is.
 *
 * <p>Cut here rather than along the registration / session-lifecycle seam the class also has,
 * because all three of those paths call this one method: cutting between them would leave the
 * shared mechanism on one side and a service-to-service call across the seam, while cutting at the
 * mechanism leaves two policies depending on one collaborator and no policy depending on another.
 *
 * @implNote Takes no lock, deliberately. {@link AuthService#login} takes {@link
 *     RefreshTokenRepository#lockUser} before calling this and {@link
 *     RefreshRotationService#refresh} takes both locks; {@link AuthService#register} needs neither.
 *     A lock in here would be taken by a registration that already holds an inserted user and a
 *     spent invite — a transaction holding rows while it waits for an advisory lock, which is the
 *     edge {@code lockUser}'s note says must never form.
 */
@Component
@RequiredArgsConstructor
class TokenPairIssuer {

  /** {@code refresh_tokens.user_agent} is {@code varchar(255)} in V1. */
  private static final int USER_AGENT_MAX = 255;

  private final RefreshTokenRepository refreshTokenRepository;
  private final JwtService jwtService;
  private final UserMapper userMapper;
  private final JwtProperties jwtProperties;
  private final Clock clock;

  /**
   * Mints an access token and a fresh refresh generation in the given family.
   *
   * <p>The access token carries {@code user.credentialsChangedAt} as the caller's transaction sees
   * it, and the filter later refuses a token that no longer matches the row. Taken from the entity
   * rather than re-read: only the transaction holding the row can promise that the value in the
   * token is the value on disk, and a re-read here would be answered from the persistence context
   * anyway.
   */
  TokenPairResponse issue(User user, UUID familyId, String userAgent) {
    Instant now = clock.instant();
    String rawRefresh = TokenHasher.newRawToken();

    RefreshToken token = new RefreshToken();
    token.setId(UuidV7.generate());
    token.setUserId(user.getId());
    token.setTokenHash(TokenHasher.sha256Hex(rawRefresh));
    token.setFamilyId(familyId);
    token.setExpiresAt(now.plus(jwtProperties.refreshTtl()));
    token.setUserAgent(fitUserAgent(userAgent));
    refreshTokenRepository.save(token);

    return new TokenPairResponse(
        jwtService.issueAccessToken(
            user.getId(), user.getEmail(), user.getRole(), user.getCredentialsChangedAt()),
        rawRefresh,
        jwtProperties.accessTtl().toSeconds(),
        userMapper.toResponse(user));
  }

  /**
   * The header is attacker-controlled and unbounded, while the column is {@code varchar(255)}, so
   * an over-long one would fail the insert and turn a correct login into a 500. It is kept for
   * recognising a session in a device list, and a truncated value still does that.
   */
  private static String fitUserAgent(String userAgent) {
    if (userAgent == null || userAgent.length() <= USER_AGENT_MAX) {
      return userAgent;
    }
    return userAgent.substring(0, USER_AGENT_MAX);
  }
}
