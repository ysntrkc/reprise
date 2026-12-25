package com.reprise.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.UUID;

import javax.crypto.SecretKey;

import org.springframework.stereotype.Service;

import com.reprise.exception.UnauthenticatedException;
import com.reprise.user.CredentialsChangedAtReader;
import com.reprise.user.Role;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.io.DecodingException;
import io.jsonwebtoken.security.Keys;

/**
 * Issues and validates HS512 access tokens, and only HS512: a token is rejected if it is unsigned
 * ({@code alg: none}) or signed under any other algorithm, even one this key would otherwise
 * verify. Time comes from the injected {@link Clock} on both sides — including jjwt's own expiry
 * check — so expiry is tested by freezing time rather than by sleeping. Every failure mode
 * collapses to {@link UnauthenticatedException}: the caller learns that the token is unusable,
 * never why, and never receives a 500 for a malformed one.
 */
@Service
public class JwtService {

  private static final String EMAIL_CLAIM = "email";
  private static final String ROLE_CLAIM = "role";

  /**
   * {@code users.credentials_changed_at} as microseconds since the epoch — the resolution
   * PostgreSQL stores a {@code timestamptz} at, so the claim and the column are the same number and
   * can be compared for equality rather than for order.
   *
   * <p>Not the token's own {@code iat}, which was the obvious alternative and is a second too
   * coarse: JWT timestamps are whole seconds, so a change committing 900 ms into the second a token
   * was minted in compares equal to it and the token is admitted. Equality on the stamp is also
   * skew-free — both sides of the comparison come from the same row rather than from two clocks —
   * and it fails in the safe direction, because any divergence at all is a refusal.
   */
  private static final String CREDENTIALS_CLAIM = "credentialsChangedAt";

  private static final int HS512_MIN_KEY_BYTES = 64;

  /** One message for every rejection: the caller never learns which check failed. */
  private static final String TOKEN_REJECTED = "Access token is invalid or has expired";

  private final JwtProperties properties;
  private final Clock clock;
  private final CredentialsChangedAtReader credentials;
  private final SecretKey key;

  JwtService(JwtProperties properties, Clock clock, CredentialsChangedAtReader credentials) {
    this.properties = properties;
    this.clock = clock;
    this.credentials = credentials;
    this.key = Keys.hmacShaKeyFor(requireHs512KeyMaterial(properties.secret()));
  }

  /**
   * @param credentialsChangedAt the account's {@code credentials_changed_at} as the caller's own
   *     transaction sees it, carried into the token so a later request can tell whether it has
   *     moved. Pass the value from the loaded row, never a re-read: the row and the token must
   *     agree, and only the transaction holding the row can promise that.
   */
  public String issueAccessToken(
      UUID userId, String email, Role role, Instant credentialsChangedAt) {
    Instant now = clock.instant();
    return Jwts.builder()
        .subject(userId.toString())
        .claim(EMAIL_CLAIM, email)
        .claim(ROLE_CLAIM, role.name())
        .claim(CREDENTIALS_CLAIM, epochMicros(credentialsChangedAt))
        .issuer(properties.issuer())
        .issuedAt(Date.from(now))
        .expiration(Date.from(now.plus(properties.accessTtl())))
        .signWith(key, Jwts.SIG.HS512)
        .compact();
  }

  public CurrentUser parse(String token) {
    return parseVerified(token).user();
  }

  /** Returns the principal and the credential stamp whose current value was verified. */
  public VerifiedAccessToken parseVerified(String token) {
    try {
      Jws<Claims> jws =
          Jwts.parser()
              .verifyWith(key)
              .requireIssuer(properties.issuer())
              .clock(() -> Date.from(clock.instant()))
              // No compressed tokens: jjwt inflates a payload with no size limit
              // (CVE-2026-142242), and no token issued here is ever compressed.
              .zip()
              .clear()
              .and()
              .build()
              .parseSignedClaims(token);
      // verifyWith supplies a key, not an algorithm: jjwt verifies with whichever HMAC variant
      // the header names, and this key is long enough for HS256 too. Without this check, a token
      // signed with the same secret under a weaker algorithm is accepted.
      if (!Jwts.SIG.HS512.getId().equals(jws.getHeader().getAlgorithm())) {
        throw new UnauthenticatedException(TOKEN_REJECTED);
      }
      // jjwt enforces expiry only when the claim is present, so a token minted without exp is
      // valid forever. Everything issueAccessToken produces carries one; a token that does not
      // was minted by something else holding this key, and an access token nobody can outwait
      // is the one credential this system has no way to revoke.
      if (jws.getPayload().getExpiration() == null) {
        throw new UnauthenticatedException(TOKEN_REJECTED);
      }
      CurrentUser principal = toPrincipal(jws.getPayload());
      long stamp = requireCurrentCredentials(principal.userId(), jws.getPayload());
      return new VerifiedAccessToken(principal, stamp);
    } catch (JwtException | IllegalArgumentException e) {
      throw new UnauthenticatedException(TOKEN_REJECTED);
    }
  }

  /**
   * Refuses a token minted before the account's credential was last set — the fifteen minutes a
   * password change or a recovery could not previously reach. The refresh token behind such a
   * session is already swept, so no successor can be minted; this is about the one access token
   * that was already in the caller's hands.
   *
   * <p>Compared for <em>equality</em> against the row rather than for order. The stamp is not this
   * process's opinion about the time: it is a value that came out of the row, went into the token,
   * and comes back to be compared with the row again, so no two clocks meet and skew cannot enter.
   * Order would need a common clock and a resolution finer than JWT's whole seconds, and would
   * still have to decide what to do at the boundary; equality refuses on any divergence at all,
   * which is the direction to fail in.
   *
   * <p>An absent claim and an account with no row are both refusals, and deliberately so: neither
   * is evidence that nothing has changed. Every token this deployment issues carries the claim, and
   * every account it issues one for has a row, so the only tokens these two branches turn away are
   * ones minted before this check existed and ones whose account has since been purged.
   *
   * <p>The refusal is {@link #TOKEN_REJECTED}, like every other one here, so a caller cannot tell
   * "your password changed" from "your token expired" from "that is not a token" (constraint 16).
   */
  private long requireCurrentCredentials(UUID userId, Claims claims) {
    Long minted = claims.get(CREDENTIALS_CLAIM, Long.class);
    Instant current = credentials.forUser(userId).orElse(null);
    if (minted == null || current == null || epochMicros(current) != minted) {
      throw new UnauthenticatedException(TOKEN_REJECTED);
    }
    return minted;
  }

  /**
   * Rejects a token whose claims cannot fill a {@link CurrentUser} rather than letting a missing
   * claim through as a null. {@code Claims#get} answers null for an absent claim instead of
   * throwing, and a null reaches {@code UUID.fromString} or {@code Role.valueOf} as a
   * NullPointerException — which is neither {@link JwtException} nor {@link
   * IllegalArgumentException}, so it would escape as a 500 from a filter that expects a 401. Any
   * other token signed with this key, such as a refresh token presented as a Bearer token, arrives
   * in exactly this shape.
   */
  private CurrentUser toPrincipal(Claims claims) {
    String subject = claims.getSubject();
    String email = claims.get(EMAIL_CLAIM, String.class);
    String role = claims.get(ROLE_CLAIM, String.class);
    if (subject == null || email == null || role == null) {
      throw new UnauthenticatedException(TOKEN_REJECTED);
    }
    // Both throw IllegalArgumentException — caught by parse and answered as a 401 — when the
    // subject is not a UUID or the role is one this version no longer knows.
    return new CurrentUser(UUID.fromString(subject), email, Role.valueOf(role));
  }

  public Duration accessTtl() {
    return properties.accessTtl();
  }

  public static long epochMicros(Instant instant) {
    return ChronoUnit.MICROS.between(Instant.EPOCH, instant);
  }

  /**
   * {@code Keys.hmacShaKeyFor} only refuses material below 256 bits, and answers anything longer
   * with a key sized to fit — so a 256-bit secret would yield an HS256 key that fails at the first
   * signature instead of at startup. Both checks live here so a misconfigured deployment never
   * finishes starting.
   *
   * <p>Neither message repeats the secret, and the decoding failure is deliberately not chained:
   * jjwt names the offending character, and that character is part of the secret.
   */
  private static byte[] requireHs512KeyMaterial(String secret) {
    byte[] material;
    try {
      material = Decoders.BASE64.decode(secret);
    } catch (DecodingException e) {
      // An unset JWT_SECRET arrives as the literal "${JWT_SECRET}": Spring's binder resolves
      // placeholders leniently and @NotBlank is satisfied by the placeholder text, so this is
      // the shape a missing production secret actually takes.
      throw new IllegalStateException(
          "app.jwt.secret is not valid base64 — check that JWT_SECRET is set"
              + " (openssl rand -base64 64)");
    }
    if (material.length < HS512_MIN_KEY_BYTES) {
      throw new IllegalStateException(
          "app.jwt.secret must decode to at least 512 bits for HS512, but decoded to "
              + material.length * Byte.SIZE
              + " bits");
    }
    return material;
  }
}
