package com.reprise.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import com.reprise.auth.dto.response.TokenPairResponse;
import com.reprise.common.util.UuidV7;
import com.reprise.security.JwtProperties;
import com.reprise.security.JwtService;
import com.reprise.user.Role;
import com.reprise.user.TestUsers;
import com.reprise.user.UnitSystem;
import com.reprise.user.User;
import com.reprise.user.UserMapper;

/**
 * The mechanism half of the split: what a session is made of, with nobody deciding whether it
 * should exist. Every assertion here used to live in {@code AuthServiceTest} or {@code
 * RefreshRotationTest}, against whichever policy path happened to reach the minting code.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TokenPairIssuerTest {

  private static final Instant NOW = Instant.parse("2026-08-11T09:00:00Z");

  /** When the account's credential was set — long before this pair is minted. */
  private static final Instant STAMPED_AT = Instant.parse("2026-07-01T08:00:00.111222Z");

  private static final UUID FAMILY = UUID.randomUUID();

  @Mock private RefreshTokenRepository refreshTokenRepository;
  @Mock private JwtService jwtService;
  @Mock private UserMapper userMapper;

  private TokenPairIssuer issuer;
  private User user;

  @BeforeEach
  void setUp() {
    JwtProperties properties =
        new JwtProperties(
            Duration.ofMinutes(15), Duration.ofDays(30), "https://api.reprise.io", "x");
    issuer =
        new TokenPairIssuer(
            refreshTokenRepository,
            jwtService,
            userMapper,
            properties,
            Clock.fixed(NOW, ZoneOffset.UTC));
    user = new User();
    user.setId(UuidV7.generate());
    user.setEmail("user@example.com");
    user.setDisplayName("User");
    user.setUnitSystem(UnitSystem.METRIC);
    user.setRole(Role.USER);
    TestUsers.stampCredentials(user, STAMPED_AT);
    given(jwtService.issueAccessToken(any(), anyString(), any(), any())).willReturn("access-token");
    given(refreshTokenRepository.save(any(RefreshToken.class)))
        .willAnswer(call -> call.getArgument(0));
  }

  @Test
  void should_bindTheGenerationToTheAccountAndFamily_when_aPairIsIssued() {
    // given / when
    TokenPairResponse response = issuer.issue(user, FAMILY, "junit");

    // then: the caller is signed in as this account, in this chain, and nothing else
    ArgumentCaptor<RefreshToken> saved = ArgumentCaptor.forClass(RefreshToken.class);
    verify(refreshTokenRepository).save(saved.capture());
    assertThat(saved.getValue().getUserId()).isEqualTo(user.getId());
    assertThat(saved.getValue().getFamilyId()).isEqualTo(FAMILY);
    assertThat(response.accessToken()).isEqualTo("access-token");
    assertThat(response.refreshToken()).isNotBlank();
    assertThat(response.expiresIn()).isEqualTo(900);
  }

  @Test
  void should_storeTheRefreshTokenAsADigest_when_aPairIsIssued() {
    // given / when
    TokenPairResponse response = issuer.issue(user, FAMILY, "junit");

    // then: the value the client holds is never the value on disk
    ArgumentCaptor<RefreshToken> saved = ArgumentCaptor.forClass(RefreshToken.class);
    verify(refreshTokenRepository).save(saved.capture());
    assertThat(saved.getValue().getTokenHash())
        .isEqualTo(TokenHasher.sha256Hex(response.refreshToken()));
    assertThat(saved.getValue().getExpiresAt()).isEqualTo(NOW.plus(Duration.ofDays(30)));
    assertThat(saved.getValue().getFamilyId()).isNotNull();
  }

  @Test
  void should_carryTheAccountsCredentialStampIntoTheAccessToken_when_aPairIsIssued() {
    // given / when: taken from the entity the caller's transaction loaded, which is the only
    // copy that can be promised to match the row. A pair minted with a stale stamp is an access
    // token refused on its first use; one minted with none is an access token nothing can refuse.
    issuer.issue(user, FAMILY, "junit");

    // then
    verify(jwtService).issueAccessToken(user.getId(), "user@example.com", Role.USER, STAMPED_AT);
  }

  @Test
  void should_truncateTheUserAgent_when_itIsLongerThanTheColumn() {
    // given: refresh_tokens.user_agent is varchar(255) in V1 and browsers do send longer
    // headers, so an untruncated value fails the insert and turns a valid login into a 500
    String longAgent = "Mozilla/5.0 ".repeat(40);

    // when
    issuer.issue(user, FAMILY, longAgent);

    // then
    ArgumentCaptor<RefreshToken> saved = ArgumentCaptor.forClass(RefreshToken.class);
    verify(refreshTokenRepository).save(saved.capture());
    assertThat(longAgent.length()).isGreaterThan(255);
    assertThat(saved.getValue().getUserAgent()).hasSize(255).isEqualTo(longAgent.substring(0, 255));
  }

  @Test
  void should_recordNoUserAgent_when_theHeaderIsAbsent() {
    // given / when: the header is optional, and a missing one must not become a failed login
    issuer.issue(user, FAMILY, null);

    // then
    ArgumentCaptor<RefreshToken> saved = ArgumentCaptor.forClass(RefreshToken.class);
    verify(refreshTokenRepository).save(saved.capture());
    assertThat(saved.getValue().getUserAgent()).isNull();
  }
}
