package com.reprise.notification;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Signature;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.util.Base64;

import org.springframework.stereotype.Component;

/**
 * The configured VAPID pair, decoded. With both keys blank it is disabled and holds nothing; with
 * one key, a malformed key or a pair that does not belong together it refuses to start, because a
 * wrong key is rejected by every push service and nothing else would say why reminders never
 * arrive. Messages never quote key material.
 */
@Component
class VapidKeys {

  private final ECPrivateKey privateKey;
  private final ECPublicKey publicKey;
  private final String publicKeyBase64Url;

  VapidKeys(VapidProperties properties) {
    boolean hasPublic = hasText(properties.publicKey());
    boolean hasPrivate = hasText(properties.privateKey());
    if (!hasPublic && !hasPrivate) {
      privateKey = null;
      publicKey = null;
      publicKeyBase64Url = null;
      return;
    }
    if (hasPublic != hasPrivate) {
      throw new IllegalStateException("app.push needs both a public and a private key, or neither");
    }
    if (!hasText(properties.subject())) {
      throw new IllegalStateException("app.push.subject is required when the keys are set");
    }
    try {
      privateKey = EcKeys.privateKey(decode(properties.privateKey()));
      publicKey = EcKeys.publicKey(decode(properties.publicKey()));
    } catch (IllegalArgumentException e) {
      // the cause is dropped on purpose: it must not carry key material into a log
      throw new IllegalStateException(
          "app.push keys are malformed: a 32-byte scalar and a 65-byte point, both base64url");
    }
    // re-encoded: a pasted value may carry '=' padding, which browsers and the VAPID header reject
    publicKeyBase64Url =
        Base64.getUrlEncoder().withoutPadding().encodeToString(EcKeys.encode(publicKey));
    probe();
  }

  boolean enabled() {
    return publicKey != null;
  }

  ECPrivateKey privateKey() {
    return privateKey;
  }

  ECPublicKey publicKey() {
    return publicKey;
  }

  String publicKeyBase64Url() {
    return publicKeyBase64Url;
  }

  private static boolean hasText(String value) {
    return value != null && !value.isBlank();
  }

  /** An {@link IllegalArgumentException} on bad base64url, like {@link EcKeys} on a bad length. */
  private static byte[] decode(String value) {
    return Base64.getUrlDecoder().decode(value.strip());
  }

  /** Signs and verifies once: the scalar and the point only agree when they are one pair. */
  private void probe() {
    byte[] message = "reprise".getBytes(StandardCharsets.US_ASCII);
    boolean verified;
    try {
      Signature signer = Signature.getInstance("SHA256withECDSAinP1363Format");
      signer.initSign(privateKey);
      signer.update(message);
      byte[] signature = signer.sign();
      Signature verifier = Signature.getInstance("SHA256withECDSAinP1363Format");
      verifier.initVerify(publicKey);
      verifier.update(message);
      verified = verifier.verify(signature);
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("app.push keys cannot sign and verify", e);
    }
    if (!verified) {
      throw new IllegalStateException("app.push public and private keys are not a pair");
    }
  }
}
