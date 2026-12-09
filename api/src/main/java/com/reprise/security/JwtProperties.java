package com.reprise.security;

import java.time.Duration;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Missing or invalid JWT configuration fails startup rather than the first login. */
@Validated
@ConfigurationProperties(prefix = "app.jwt")
public record JwtProperties(
    @NotNull Duration accessTtl,
    @NotNull Duration refreshTtl,
    @NotBlank String issuer,
    @NotBlank String secret) {

  /**
   * Written out because a record's generated one prints every component, and {@code secret} is the
   * HMAC key every access token in this system is signed with — so anything that ever renders the
   * bound properties renders the key. Nothing does today: this is insurance (constraint 17), of the
   * kind whose absence is only discovered by a log line somebody added in a hurry.
   *
   * <p>The rest is printed, so the object stays worth reading and nobody deletes this to see a TTL.
   * A component added to this record must be added here too, or it will not appear at all — {@code
   * JwtPropertiesTest} walks {@code getRecordComponents()} and fails on any name this string does
   * not mention, so that is caught rather than merely written down.
   */
  @Override
  public String toString() {
    return "JwtProperties[accessTtl=%s, refreshTtl=%s, issuer=%s, secret=****]"
        .formatted(accessTtl, refreshTtl, issuer);
  }
}
