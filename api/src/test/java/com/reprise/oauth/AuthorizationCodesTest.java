package com.reprise.oauth;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.reprise.apitoken.ApiScope;

class AuthorizationCodesTest {

  private final MutableClock clock = new MutableClock();
  private final AuthorizationCodes codes = new AuthorizationCodes(clock);

  private CodeGrant grant() {
    VerifiedClient client = new VerifiedClient("https://c/x", "C", "c", "https://c/cb", "c", false);
    return new CodeGrant(
        UUID.randomUUID(), client, "ch", "https://r/mcp", Set.of(ApiScope.SESSIONS_READ));
  }

  @Test
  void should_redeemOnce_when_presentedTwice() {
    // Given
    CodeGrant grant = grant();
    String code = codes.issue(grant);

    // When / Then
    assertThat(codes.redeem(code)).contains(grant);
    assertThat(codes.redeem(code)).isEmpty();
  }

  @Test
  void should_notRedeem_when_codeUnknown() {
    // Given / When / Then
    assertThat(codes.redeem("nope")).isEmpty();
  }

  @Test
  void should_expire_when_sixtySecondsPass() {
    // Given
    String code = codes.issue(grant());

    // When
    clock.advance(Duration.ofSeconds(60));

    // Then
    assertThat(codes.redeem(code)).isEmpty();
  }

  @Test
  void should_rememberSpentGrant_when_marked() {
    // Given
    String code = codes.issue(grant());
    UUID grantId = UUID.randomUUID();
    codes.redeem(code);

    // When
    codes.markSpent(code, grantId);

    // Then
    assertThat(codes.spentGrant(code)).contains(grantId);
    clock.advance(Duration.ofMinutes(9));
    assertThat(codes.spentGrant(code)).contains(grantId);
    clock.advance(Duration.ofMinutes(1));
    assertThat(codes.spentGrant(code)).isEmpty();
  }

  @Test
  void should_dropOnlyThatUsersCodes_when_userForgotten() {
    // Given
    CodeGrant mine = grant();
    CodeGrant theirs = grant();
    String mineCode = codes.issue(mine);
    String theirCode = codes.issue(theirs);

    // When
    codes.forgetUser(mine.userId());

    // Then
    assertThat(codes.redeem(mineCode)).isEmpty();
    assertThat(codes.redeem(theirCode)).contains(theirs);
  }
}
