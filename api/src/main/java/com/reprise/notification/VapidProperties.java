package com.reprise.notification;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The server's VAPID identity for Web Push. Blank keys switch reminders off; they are never an
 * error. {@link VapidKeys} checks a configured pair.
 *
 * @param publicKey the 65-byte uncompressed P-256 point, base64url
 * @param privateKey the 32-byte P-256 scalar, base64url
 * @param subject who is sending, as an {@code https:} or {@code mailto:} URI; push services use it
 *     to reach the operator
 */
@ConfigurationProperties(prefix = "app.push")
record VapidProperties(String publicKey, String privateKey, String subject) {

  /** Keeps the private key out of any log line that prints the bound properties. */
  @Override
  public String toString() {
    return "VapidProperties[publicKey=%s, privateKey=****, subject=%s]"
        .formatted(publicKey, subject);
  }
}
