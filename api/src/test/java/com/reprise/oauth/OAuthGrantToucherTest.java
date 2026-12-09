package com.reprise.oauth;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class OAuthGrantToucherTest {

  @Test
  void should_touchWithFiveMinuteThreshold_when_called() {
    // Given
    OAuthGrantRepository grants = mock(OAuthGrantRepository.class);
    UUID id = UUID.randomUUID();
    Instant now = Instant.parse("2026-10-01T10:00:00Z");

    // When
    new OAuthGrantToucher(grants).touch(id, now);

    // Then
    verify(grants).touch(id, now, now.minusSeconds(300));
  }
}
