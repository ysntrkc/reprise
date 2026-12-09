package com.reprise.common.util;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * SHA-256 as lower-case hex. Lives in {@code common} rather than in either package that needs it,
 * because both do: {@code com.reprise.auth.TokenHasher} hashes the credentials this application
 * issues, and {@code com.reprise.security.AuthRateLimiter} fingerprints a submitted email address
 * so that a rate-limit warning can be correlated without the address reaching the log.
 *
 * <p>Putting it here rather than sharing {@code TokenHasher} keeps the one dependency edge this
 * codebase has pointing the way it already points: five classes in {@code auth} import {@code
 * security} and none goes the other way, so {@code security} reaching into {@code auth} for a
 * digest would have made the only package cycle in the repository, and made it for a log line.
 */
public final class HexDigest {

  private HexDigest() {}

  public static String sha256Hex(String raw) {
    try {
      byte[] digest =
          MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 unavailable", e);
    }
  }
}
