package com.reprise.notification;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import tools.jackson.databind.json.JsonMapper;

/**
 * Delivers a message to every subscription a user has, through the push service each one names. A
 * failure for one subscription never stops the next, and nothing here throws to the caller: the
 * outcome is written on the subscription row instead.
 *
 * <p>The endpoint is a capability URL, so it appears in no log line and no exception message is
 * logged, because an HTTP client's can quote it.
 */
@Component
class PushSender {

  private static final Logger LOG = LoggerFactory.getLogger(PushSender.class);
  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
  private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);

  private final VapidSigner signer;
  private final WebPushEncryptor encryptor;
  private final PushSubscriptionRepository subscriptions;
  private final Clock clock;
  private final HttpClient client;
  private final JsonMapper json = JsonMapper.builder().build();

  @Autowired
  PushSender(
      VapidSigner signer,
      WebPushEncryptor encryptor,
      PushSubscriptionRepository subscriptions,
      Clock clock) {
    this(signer, encryptor, subscriptions, clock, newClient());
  }

  PushSender(
      VapidSigner signer,
      WebPushEncryptor encryptor,
      PushSubscriptionRepository subscriptions,
      Clock clock,
      HttpClient client) {
    this.signer = signer;
    this.encryptor = encryptor;
    this.subscriptions = subscriptions;
    this.clock = clock;
    this.client = client;
  }

  /** No redirects: a push service must not be able to point the server at another address. */
  static HttpClient newClient() {
    return HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NEVER)
        .connectTimeout(CONNECT_TIMEOUT)
        .build();
  }

  void sendToUser(UUID userId, PushMessage message) {
    byte[] payload = json.writeValueAsBytes(message);
    for (PushSubscription subscription : subscriptions.findByUserId(userId)) {
      try {
        send(subscription, payload);
      } catch (RuntimeException failure) {
        // bookkeeping failed (the database, not the push service); the next device still gets its
        // message. The class only: a message can quote the capability URL.
        LOG.error(
            "Recording the push to subscription {} failed ({})",
            subscription.getId(),
            failure.getClass().getSimpleName());
      }
    }
  }

  private void send(PushSubscription subscription, byte[] payload) {
    Instant now = clock.instant();
    Integer status = post(subscription, payload, now);
    if (status != null && status >= 200 && status < 300) {
      subscriptions.markSuccess(subscription.getId(), now);
    } else if (status != null && (status == 404 || status == 410)) {
      // the browser has dropped the subscription for good
      subscriptions.delete(subscription);
    } else {
      subscriptions.markFailure(subscription.getId(), now);
      LOG.warn(
          "Push to subscription {} failed ({})",
          subscription.getId(),
          status == null ? "no answer" : "status " + status);
    }
  }

  /** The push service's status, or {@code null} when nothing could be sent or no answer came. */
  private Integer post(PushSubscription subscription, byte[] payload, Instant now) {
    try {
      URI endpoint = URI.create(subscription.getEndpoint());
      byte[] body =
          encryptor.encrypt(
              payload,
              EcKeys.publicKey(decode(subscription.getP256dhKey())),
              decode(subscription.getAuthKey()));
      HttpRequest request =
          HttpRequest.newBuilder(endpoint)
              .timeout(REQUEST_TIMEOUT)
              .header("Authorization", signer.authorization(endpoint, now))
              .header("TTL", "3600")
              .header("Content-Encoding", "aes128gcm")
              .header("Urgency", "normal")
              .POST(HttpRequest.BodyPublishers.ofByteArray(body))
              .build();
      return client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return null;
    } catch (IOException | RuntimeException e) {
      LOG.debug("Push attempt failed with {}", e.getClass().getSimpleName());
      return null;
    }
  }

  private static byte[] decode(String base64Url) {
    return Base64.getUrlDecoder().decode(base64Url);
  }
}
