package com.reprise.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.security.interfaces.ECPublicKey;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.reprise.common.util.UuidV7;
import com.reprise.exception.FieldViolationException;
import com.reprise.exception.ResourceNotFoundException;

@ExtendWith(MockitoExtension.class)
class PushSubscriptionServiceTest {

  private static final String FCM = "https://fcm.googleapis.com/fcm/send/abc123";

  @Mock private PushSubscriptionRepository subscriptions;
  @Mock private PushSender sender;

  private PushSubscriptionService service;
  private final UUID user = UuidV7.generate();
  private String p256dh;
  private String auth;

  @BeforeEach
  void setUp() throws Exception {
    service = new PushSubscriptionService(subscriptions, sender);
    p256dh = base64(EcKeys.encode((ECPublicKey) VapidTestKeys.generate().getPublic()));
    auth = base64(new byte[16]);
  }

  private static String base64(byte[] bytes) {
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  private CreateSubscriptionRequest request(String endpoint, String p256dhKey, String authKey) {
    return new CreateSubscriptionRequest(
        endpoint, new SubscriptionKeys(p256dhKey, authKey), "Safari");
  }

  private static String fieldOf(Throwable thrown) {
    return ((FieldViolationException) thrown).errors().getFirst().get("field");
  }

  @Test
  void should_listOnlySummaryFieldsInCreationOrder_when_theUserHasSubscriptions() {
    // Given: the repository supplies creation order, independent of success time.
    Instant first = Instant.parse("2026-11-03T12:00:00Z");
    Instant second = Instant.parse("2026-11-04T12:00:00Z");
    Instant success = Instant.parse("2026-12-07T12:00:00Z");
    PushSubscription early = subscription(first, success, "Firefox/133.0 (Windows NT 10.0)");
    PushSubscription late = subscription(second, null, null);
    given(subscriptions.findByUserIdOrderByCreatedAtAscIdAsc(user))
        .willReturn(List.of(early, late));

    // When / Then
    assertThat(service.list(user))
        .containsExactly(
            new SubscriptionSummaryResponse(early.getId(), "Firefox · Windows", first, success),
            new SubscriptionSummaryResponse(late.getId(), "Browser", second, null));
    assertThat(SubscriptionSummaryResponse.class.getRecordComponents())
        .extracting(java.lang.reflect.RecordComponent::getName)
        .containsExactly("id", "label", "createdAt", "lastSuccessAt");
  }

  private PushSubscription subscription(
      Instant createdAt, Instant lastSuccessAt, String userAgent) {
    PushSubscription row = new PushSubscription();
    row.setId(UuidV7.generate());
    row.setUserId(user);
    org.springframework.test.util.ReflectionTestUtils.setField(row, "createdAt", createdAt);
    row.setLastSuccessAt(lastSuccessAt);
    row.setUserAgent(userAgent);
    row.setEndpoint(FCM);
    row.setP256dhKey(p256dh);
    row.setAuthKey(auth);
    return row;
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "http://fcm.googleapis.com/fcm/send/abc123",
        "https://evil.example/fcm.googleapis.com",
        "https://fcm.googleapis.com.evil.example/x",
        "https://notfcm.googleapis.com/x",
        "https://fcm.googleapis.com@evil.example/x",
        "https://127.0.0.1/x",
        "https://fcm.googleapis.com:8443/x",
        "https://fcm.googleapis.com:80/x",
        "https://user:secret@fcm.googleapis.com/x",
        "https://user@fcm.googleapis.com/x",
        "ftp://fcm.googleapis.com/x",
        "not a url",
        "/relative/path"
      })
  void should_rejectTheEndpoint_when_itIsNotHttpsOnAKnownPushService(String endpoint) {
    // given / when / then
    assertThatThrownBy(() -> service.subscribe(user, request(endpoint, p256dh, auth)))
        .isInstanceOf(FieldViolationException.class)
        .satisfies(thrown -> assertThat(fieldOf(thrown)).isEqualTo("endpoint"));
    verify(subscriptions, never()).save(any());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "https://fcm.googleapis.com/fcm/send/abc",
        "https://fcm.googleapis.com:443/fcm/send/abc",
        "https://updates.push.services.mozilla.com/wpush/v2/abc",
        "https://push.services.mozilla.com/wpush/v2/abc",
        "https://web.push.apple.com/abc",
        "https://wns2-par02p.notify.windows.com/w/?token=abc",
        "https://FCM.GoogleAPIs.com/fcm/send/abc"
      })
  void should_acceptTheEndpoint_when_itIsHttpsOnAKnownPushService(String endpoint) {
    // given
    given(subscriptions.findByEndpoint(endpoint)).willReturn(Optional.empty());

    // when
    UUID id = service.subscribe(user, request(endpoint, p256dh, auth));

    // then
    assertThat(id).isNotNull();
    verify(subscriptions).save(any(PushSubscription.class));
  }

  @Test
  void should_rejectTheKey_when_p256dhIsNotA65ByteUncompressedPoint() {
    // given: 64 bytes, a compressed-prefix 65 bytes, not base64url at all, and a well-formed
    // 65-byte point that is not on the curve (x = 1, y = 2): every send to it would fail
    byte[] valid = Base64.getUrlDecoder().decode(p256dh);
    byte[] short64 = java.util.Arrays.copyOf(valid, 64);
    byte[] wrongPrefix = valid.clone();
    wrongPrefix[0] = 0x05;
    byte[] offCurve = new byte[EcKeys.POINT_LENGTH];
    offCurve[0] = 0x04;
    offCurve[32] = 1;
    offCurve[64] = 2;

    for (String bad :
        new String[] {base64(short64), base64(wrongPrefix), base64(offCurve), "!!not base64!!"}) {
      // when / then
      assertThatThrownBy(() -> service.subscribe(user, request(FCM, bad, auth)))
          .isInstanceOf(FieldViolationException.class)
          .satisfies(thrown -> assertThat(fieldOf(thrown)).isEqualTo("keys.p256dh"));
    }
    verify(subscriptions, never()).save(any());
  }

  @Test
  void should_rejectTheKey_when_authIsNot16Bytes() {
    // given / when / then
    for (String bad : new String[] {base64(new byte[15]), base64(new byte[17]), "%%"}) {
      assertThatThrownBy(() -> service.subscribe(user, request(FCM, p256dh, bad)))
          .isInstanceOf(FieldViolationException.class)
          .satisfies(thrown -> assertThat(fieldOf(thrown)).isEqualTo("keys.auth"));
    }
    verify(subscriptions, never()).save(any());
  }

  @Test
  void should_storeANewSubscriptionForTheCaller_when_theEndpointIsUnknown() {
    // given
    given(subscriptions.findByEndpoint(FCM)).willReturn(Optional.empty());

    // when
    UUID id = service.subscribe(user, request(FCM, p256dh, auth));

    // then
    ArgumentCaptor<PushSubscription> saved = ArgumentCaptor.forClass(PushSubscription.class);
    verify(subscriptions).save(saved.capture());
    assertThat(saved.getValue().getId()).isEqualTo(id);
    assertThat(saved.getValue().getUserId()).isEqualTo(user);
    assertThat(saved.getValue().getEndpoint()).isEqualTo(FCM);
    assertThat(saved.getValue().getP256dhKey()).isEqualTo(p256dh);
    assertThat(saved.getValue().getAuthKey()).isEqualTo(auth);
    assertThat(saved.getValue().getUserAgent()).isEqualTo("Safari");
  }

  @Test
  void should_moveTheKnownEndpointToTheCaller_when_itIsSubscribedAgain() {
    // given: the endpoint belongs to someone who signed out on the same device
    UUID previousOwner = UuidV7.generate();
    PushSubscription existing = new PushSubscription();
    existing.setId(UuidV7.generate());
    existing.setUserId(previousOwner);
    existing.setEndpoint(FCM);
    existing.setP256dhKey("old");
    existing.setAuthKey("old");
    given(subscriptions.findByEndpoint(FCM)).willReturn(Optional.of(existing));

    // when
    UUID id = service.subscribe(user, request(FCM, p256dh, auth));

    // then: one row, same id, now the caller's and carrying the new keys
    assertThat(id).isEqualTo(existing.getId());
    assertThat(existing.getUserId()).isEqualTo(user);
    assertThat(existing.getP256dhKey()).isEqualTo(p256dh);
    assertThat(existing.getAuthKey()).isEqualTo(auth);
    verify(subscriptions).save(existing);
  }

  @Test
  void should_removeTheCallersSubscription_when_unsubscribing() {
    // given
    PushSubscription mine = new PushSubscription();
    mine.setId(UuidV7.generate());
    given(subscriptions.findByIdAndUserId(mine.getId(), user)).willReturn(Optional.of(mine));

    // when
    service.unsubscribe(user, mine.getId());

    // then
    verify(subscriptions).delete(mine);
  }

  @Test
  void should_answerNotFoundAndKeepTheRow_when_theSubscriptionIsAnotherUsers() {
    // given: the repository is asked for (id, caller) and finds nothing
    UUID someoneElses = UuidV7.generate();
    given(subscriptions.findByIdAndUserId(someoneElses, user)).willReturn(Optional.empty());

    // when / then
    assertThatThrownBy(() -> service.unsubscribe(user, someoneElses))
        .isInstanceOf(ResourceNotFoundException.class);
    verify(subscriptions, never()).delete(any());
  }

  @Test
  void should_sendTheSampleToTheCaller_when_aTestIsRequested() {
    // given / when
    service.sendTest(user);

    // then
    verify(sender).sendToUser(user, PushMessage.test());
  }
}
