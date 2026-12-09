package com.reprise.notification;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.common.util.UuidV7;
import com.reprise.exception.FieldViolationException;
import com.reprise.exception.FieldViolationException.FieldViolation;
import com.reprise.exception.ResourceNotFoundException;

import lombok.RequiredArgsConstructor;

/**
 * Who the server will push to. The endpoint is a URL the server later calls with its own
 * credentials, so a subscription is accepted only for {@code https} on a known push service —
 * otherwise a signed-in user could aim the server at an address inside its own network.
 */
@Service
@RequiredArgsConstructor
class PushSubscriptionService {

  /** A host matches when it is one of these or a subdomain of one. */
  private static final List<String> PUSH_SERVICE_HOSTS =
      List.of(
          "fcm.googleapis.com",
          "push.services.mozilla.com",
          "push.apple.com",
          "notify.windows.com");

  private static final String UNKNOWN_SERVICE = "must be an https URL of a known push service";
  private static final int AUTH_LENGTH = 16;
  private static final Base64.Encoder BASE64URL = Base64.getUrlEncoder().withoutPadding();

  private final PushSubscriptionRepository subscriptions;
  private final PushSender sender;

  /**
   * Stores the subscription for {@code userId}. A known endpoint is the same device, so its row is
   * kept and moves to the caller: someone who signed out on a shared phone must not keep receiving
   * the next person's reminders there.
   */
  @Transactional
  UUID subscribe(UUID userId, CreateSubscriptionRequest request) {
    String endpoint = request.endpoint().strip();
    requireKnownPushService(endpoint);
    byte[] p256dh = decoded(request.keys().p256dh(), "keys.p256dh", EcKeys.POINT_LENGTH);
    String auth =
        BASE64URL.encodeToString(decoded(request.keys().auth(), "keys.auth", AUTH_LENGTH));
    if (!isUsablePoint(p256dh)) {
      throw refused("keys.p256dh", "must be a 65-byte uncompressed P-256 point");
    }
    PushSubscription subscription =
        subscriptions.findByEndpoint(endpoint).orElseGet(PushSubscription::new);
    if (subscription.getId() == null) {
      subscription.setId(UuidV7.generate());
      subscription.setEndpoint(endpoint);
    }
    subscription.setUserId(userId);
    subscription.setP256dhKey(BASE64URL.encodeToString(p256dh));
    subscription.setAuthKey(auth);
    subscription.setUserAgent(request.userAgent());
    subscriptions.save(subscription);
    return subscription.getId();
  }

  @Transactional(readOnly = true)
  List<SubscriptionSummaryResponse> list(UUID userId) {
    return subscriptions.findByUserIdOrderByCreatedAtAscIdAsc(userId).stream()
        .map(
            row ->
                new SubscriptionSummaryResponse(
                    row.getId(), SubscriptionLabel.fromUserAgent(row.getUserAgent()),
                    row.getCreatedAt(), row.getLastSuccessAt()))
        .toList();
  }

  @Transactional
  void unsubscribe(UUID userId, UUID id) {
    subscriptions.delete(
        subscriptions
            .findByIdAndUserId(id, userId)
            .orElseThrow(() -> new ResourceNotFoundException("No such subscription")));
  }

  /** Sends the sample notification to the caller's own devices. */
  void sendTest(UUID userId) {
    sender.sendToUser(userId, PushMessage.test());
  }

  private static void requireKnownPushService(String endpoint) {
    URI uri;
    try {
      uri = new URI(endpoint);
    } catch (URISyntaxException e) {
      throw refused("endpoint", UNKNOWN_SERVICE);
    }
    String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
    // an explicit port or credentials belong to no push service the server should call
    boolean plainHttps =
        "https".equalsIgnoreCase(uri.getScheme())
            && (uri.getPort() == -1 || uri.getPort() == 443)
            && uri.getUserInfo() == null;
    boolean known =
        plainHttps
            && PUSH_SERVICE_HOSTS.stream()
                .anyMatch(allowed -> host.equals(allowed) || host.endsWith("." + allowed));
    if (!known) {
      throw refused("endpoint", UNKNOWN_SERVICE);
    }
  }

  /** The decoded key, once it matches the length the protocol fixes. */
  private static byte[] decoded(String value, String field, int length) {
    byte[] bytes;
    try {
      bytes = Base64.getUrlDecoder().decode(value.strip());
    } catch (IllegalArgumentException e) {
      throw refused(field, "must be base64url");
    }
    if (bytes.length != length) {
      throw refused(field, "must decode to " + length + " bytes");
    }
    return bytes;
  }

  private static boolean isUsablePoint(byte[] p256dh) {
    try {
      EcKeys.publicKey(p256dh);
      return true;
    } catch (IllegalArgumentException e) {
      return false;
    }
  }

  private static FieldViolationException refused(String field, String message) {
    return new FieldViolationException(List.of(new FieldViolation(field, message)));
  }
}
