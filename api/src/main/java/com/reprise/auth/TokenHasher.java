package com.reprise.auth;

import java.security.SecureRandom;
import java.util.Base64;

import com.reprise.common.util.HexDigest;

/**
 * Every credential Reprise issues — refresh tokens, invite codes, reset tokens — is handed to the
 * client once and stored only as a digest, so a database copy cannot be redeemed. SHA-256 is
 * correct here and bcrypt is not: these are 256-bit random values, not user-chosen passwords, so
 * there is nothing to brute-force and lookup must stay a single indexed read.
 */
public final class TokenHasher {

  private static final SecureRandom RANDOM = new SecureRandom();
  private static final int TOKEN_BYTES = 32;

  private TokenHasher() {}

  public static String newRawToken() {
    byte[] bytes = new byte[TOKEN_BYTES];
    RANDOM.nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  /**
   * Delegates to {@link HexDigest}, which is in {@code common} because the rate limiter needs the
   * same primitive to fingerprint a submitted address. This method stays because the callers here
   * are hashing <em>credentials</em>, which is a different claim from "hash this string", and it is
   * the claim the javadoc above and {@code TokenHasherTest} are about.
   */
  public static String sha256Hex(String raw) {
    return HexDigest.sha256Hex(raw);
  }
}
