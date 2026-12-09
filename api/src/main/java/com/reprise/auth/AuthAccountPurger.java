package com.reprise.auth;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.reprise.account.AccountPurger;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Component
@RequiredArgsConstructor
@Slf4j
class AuthAccountPurger implements AccountPurger {

  private final ApiTokenPurgeRepository apiTokens;
  private final RefreshTokenRepository refreshTokens;
  private final PasswordResetTokenRepository resetTokens;
  private final InviteRepository invites;

  @Override
  public int order() {
    return 8;
  }

  @Override
  public int purgeUser(UUID userId) {
    int scopeCount = apiTokens.deleteScopes(userId);
    log.info("userId={} table=api_token_scopes rowCount={}", userId, scopeCount);
    int tokenCount = apiTokens.deleteTokens(userId);
    log.info("userId={} table=api_tokens rowCount={}", userId, tokenCount);
    int refreshCount = refreshTokens.purgeForUser(userId);
    log.info("userId={} table=refresh_tokens rowCount={}", userId, refreshCount);
    int resetCount = resetTokens.purgeForUser(userId);
    log.info("userId={} table=password_reset_tokens rowCount={}", userId, resetCount);
    int inviteCount = invites.purgeForUser(userId);
    log.info("userId={} table=invites rowCount={}", userId, inviteCount);
    return scopeCount + tokenCount + refreshCount + resetCount + inviteCount;
  }
}
