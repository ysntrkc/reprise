package com.reprise.auth;

import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.reprise.security.AuthProperties;

/**
 * The work the scheduler triggers, tested without the scheduler. What a cron expression means is
 * Spring's problem and is not re-tested here; what {@link AuthTokenCleanupJob} computes from a
 * clock and two retention windows is this project's, and a test that slept would prove neither.
 *
 * <p>The two windows are deliberately different values here, and different from each other's
 * defaults, so a job that swept both tables with one of them would fail rather than pass by
 * coincidence.
 */
@ExtendWith(MockitoExtension.class)
class AuthTokenCleanupJobTest {

  private static final Instant NOW = Instant.parse("2026-08-12T03:15:00Z");

  private static final Duration REFRESH_RETENTION = Duration.ofDays(30);

  private static final Duration RESET_RETENTION = Duration.ofDays(7);

  @Mock private RefreshTokenRepository refreshTokenRepository;
  @Mock private PasswordResetTokenRepository resetTokenRepository;

  private AuthTokenCleanupJob job;

  @BeforeEach
  void setUp() {
    AuthProperties properties =
        new AuthProperties(
            null,
            Duration.ofMinutes(30),
            "https://app.reprise.io/reset-password",
            5,
            Duration.ofMinutes(15),
            20,
            Duration.ofMinutes(15),
            5,
            Duration.ofMinutes(15),
            REFRESH_RETENTION,
            RESET_RETENTION);
    job =
        new AuthTokenCleanupJob(
            refreshTokenRepository,
            resetTokenRepository,
            properties,
            Clock.fixed(NOW, ZoneOffset.UTC));
  }

  @Test
  void should_retireRefreshTokensExpiredBeforeTheRetentionCutoff_when_swept() {
    // given
    given(refreshTokenRepository.deleteExpiredBefore(NOW.minus(REFRESH_RETENTION))).willReturn(4);

    // when
    job.sweep();

    // then: the cutoff is the injected clock's instant minus the window, so a token still inside
    // it is out of the statement's reach rather than merely unlikely to be caught
    verify(refreshTokenRepository).deleteExpiredBefore(NOW.minus(REFRESH_RETENTION));
    verifyNoMoreInteractions(refreshTokenRepository);
  }

  @Test
  void should_retirePasswordResetTokensOnTheirOwnWindow_when_swept() {
    // given
    given(resetTokenRepository.deleteExpiredBefore(NOW.minus(RESET_RETENTION))).willReturn(2);

    // when
    job.sweep();

    // then: the shorter window, because a spent reset token is not evidence of anything the way a
    // spent refresh generation is — see PasswordResetTokenRepository.deleteExpiredBefore
    verify(resetTokenRepository).deleteExpiredBefore(NOW.minus(RESET_RETENTION));
    verifyNoMoreInteractions(resetTokenRepository);
  }

  @Test
  void should_sweepBothTables_when_neitherHasAnythingToRemove() {
    // given: the ordinary day, on a deployment with single-digit users
    given(refreshTokenRepository.deleteExpiredBefore(NOW.minus(REFRESH_RETENTION))).willReturn(0);
    given(resetTokenRepository.deleteExpiredBefore(NOW.minus(RESET_RETENTION))).willReturn(0);

    // when
    job.sweep();

    // then: an empty sweep is still a sweep — neither call is conditional on the other's result,
    // so a table that never has rows cannot stop the table that does from being swept
    verify(refreshTokenRepository).deleteExpiredBefore(NOW.minus(REFRESH_RETENTION));
    verify(resetTokenRepository).deleteExpiredBefore(NOW.minus(RESET_RETENTION));
  }
}
