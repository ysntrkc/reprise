package com.reprise.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.KeyPair;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.reprise.common.util.UuidV7;
import com.reprise.fixture.CapturedLog;

@ExtendWith(MockitoExtension.class)
class PushSenderTest {

  private static final Instant NOW = Instant.parse("2026-10-05T18:00:00Z");
  private static final String ENDPOINT = "https://fcm.googleapis.com/fcm/send/secret-capability";

  @Mock private PushSubscriptionRepository subscriptions;
  @Mock private HttpClient client;

  private PushSender sender;
  private final UUID user = UuidV7.generate();
  private PushSubscription subscription;

  @BeforeEach
  void setUp() throws Exception {
    KeyPair vapid = VapidTestKeys.generate();
    VapidProperties properties = VapidTestKeys.properties(vapid);
    VapidKeys keys = new VapidKeys(properties);
    sender =
        new PushSender(
            new VapidSigner(keys, properties),
            new WebPushEncryptor(),
            subscriptions,
            Clock.fixed(NOW, ZoneOffset.UTC),
            client);
    subscription = subscriptionWithEndpoint(ENDPOINT);
    lenient().when(subscriptions.findByUserId(user)).thenReturn(List.of(subscription));
  }

  private static PushSubscription subscriptionWithEndpoint(String endpoint) throws Exception {
    PushSubscription row = new PushSubscription();
    row.setId(UuidV7.generate());
    row.setUserId(UUID.randomUUID());
    row.setEndpoint(endpoint);
    row.setP256dhKey(VapidTestKeys.publicPoint(VapidTestKeys.generate()));
    row.setAuthKey(Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[16]));
    return row;
  }

  @SuppressWarnings("unchecked")
  private void pushServiceAnswers(int status) throws Exception {
    HttpResponse<Void> response = mock(HttpResponse.class);
    given(response.statusCode()).willReturn(status);
    given(client.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
        .willReturn(response);
  }

  @SuppressWarnings("unchecked")
  private HttpRequest sentRequest() throws Exception {
    ArgumentCaptor<HttpRequest> request = ArgumentCaptor.forClass(HttpRequest.class);
    verify(client).send(request.capture(), any(HttpResponse.BodyHandler.class));
    return request.getValue();
  }

  @Test
  void should_postAnEncryptedBodyWithTheWebPushHeaders_when_sending() throws Exception {
    // given
    pushServiceAnswers(201);

    // when
    sender.sendToUser(user, PushMessage.test());

    // then
    HttpRequest request = sentRequest();
    assertThat(request.method()).isEqualTo("POST");
    assertThat(request.uri().toString()).isEqualTo(ENDPOINT);
    assertThat(request.headers().firstValue("TTL")).contains("3600");
    assertThat(request.headers().firstValue("Content-Encoding")).contains("aes128gcm");
    assertThat(request.headers().firstValue("Urgency")).contains("normal");
    assertThat(request.headers().firstValue("Authorization"))
        .get()
        .asString()
        .startsWith("vapid t=");
    assertThat(request.timeout()).contains(Duration.ofSeconds(10));
    assertThat(request.bodyPublisher()).isPresent();
    assertThat(request.bodyPublisher().orElseThrow().contentLength())
        .isGreaterThan(86); // salt, header and sender key, then the sealed record
  }

  @Test
  void should_stampSuccess_when_thePushServiceAnswers2xx() throws Exception {
    // given
    pushServiceAnswers(201);

    // when
    sender.sendToUser(user, PushMessage.test());

    // then
    verify(subscriptions).markSuccess(subscription.getId(), NOW);
    verify(subscriptions, never()).delete(any());
  }

  @Test
  void should_deleteTheSubscription_when_thePushServiceAnswers410() throws Exception {
    // given
    pushServiceAnswers(410);

    // when
    sender.sendToUser(user, PushMessage.test());

    // then
    verify(subscriptions).delete(subscription);
    verify(subscriptions, never()).markSuccess(any(), any());
    verify(subscriptions, never()).markFailure(any(), any());
  }

  @Test
  void should_deleteTheSubscription_when_thePushServiceAnswers404() throws Exception {
    // given
    pushServiceAnswers(404);

    // when
    sender.sendToUser(user, PushMessage.test());

    // then
    verify(subscriptions).delete(subscription);
  }

  @Test
  void should_stampFailureAndKeepTheRow_when_thePushServiceAnswers500() throws Exception {
    // given
    pushServiceAnswers(500);

    // when
    sender.sendToUser(user, PushMessage.test());

    // then
    verify(subscriptions).markFailure(subscription.getId(), NOW);
    verify(subscriptions, never()).delete(any());
  }

  @Test
  void should_stampFailureAndNeverLogTheEndpoint_when_theConnectionFails() throws Exception {
    // given
    given(client.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
        .willThrow(new IOException("could not reach " + ENDPOINT));

    // when
    try (CapturedLog log = CapturedLog.raisingToDebug("com.reprise.notification")) {
      sender.sendToUser(user, PushMessage.test());

      // then: the failure is recorded, and the capability URL is in no log line
      verify(subscriptions).markFailure(subscription.getId(), NOW);
      assertThat(log.lines()).noneMatch(line -> line.contains("secret-capability"));
    }
  }

  @Test
  void should_stampFailure_when_theStoredKeyCannotBeUsed() throws Exception {
    // given
    subscription.setP256dhKey("AAAA");

    // when
    sender.sendToUser(user, PushMessage.test());

    // then: nothing was sent, and the row says so
    verify(client, never()).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
    verify(subscriptions).markFailure(subscription.getId(), NOW);
  }

  @Test
  void should_goOnToTheNextSubscription_when_oneFails() throws Exception {
    // given
    PushSubscription second = subscriptionWithEndpoint("https://web.push.apple.com/second");
    given(subscriptions.findByUserId(user)).willReturn(List.of(subscription, second));
    @SuppressWarnings("unchecked")
    HttpResponse<Void> created = mock(HttpResponse.class);
    given(created.statusCode()).willReturn(201);
    given(client.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
        .willThrow(new IOException("down"))
        .willReturn(created);

    // when
    sender.sendToUser(user, PushMessage.test());

    // then
    verify(client, times(2)).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
    verify(subscriptions).markFailure(subscription.getId(), NOW);
    verify(subscriptions).markSuccess(second.getId(), NOW);
  }

  @Test
  void should_goOnToTheNextSubscriptionAndNeverLogTheEndpoint_when_bookkeepingFails()
      throws Exception {
    // given: the database refuses the first subscription's stamp, with the URL in its message
    PushSubscription second = subscriptionWithEndpoint("https://web.push.apple.com/second");
    given(subscriptions.findByUserId(user)).willReturn(List.of(subscription, second));
    pushServiceAnswers(201);
    given(subscriptions.markSuccess(subscription.getId(), NOW))
        .willThrow(new IllegalStateException("could not update " + ENDPOINT));

    // when: nothing escapes, so one bad row cannot turn a test send into a 500
    try (CapturedLog log = CapturedLog.raisingToDebug("com.reprise.notification")) {
      sender.sendToUser(user, PushMessage.test());

      // then
      verify(subscriptions).markSuccess(second.getId(), NOW);
      assertThat(log.lines()).noneMatch(line -> line.contains("secret-capability"));
    }
  }

  @Test
  void should_neverFollowRedirectsAndGiveUpConnectingAfterFiveSeconds_when_buildingTheClient() {
    // given / when
    HttpClient built = PushSender.newClient();

    // then: a redirect would let a push service point the server at an address of its choosing
    assertThat(built.followRedirects()).isEqualTo(HttpClient.Redirect.NEVER);
    assertThat(built.connectTimeout()).contains(Duration.ofSeconds(5));
  }
}
