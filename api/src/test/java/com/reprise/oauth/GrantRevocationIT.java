package com.reprise.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import com.reprise.AbstractIntegrationTest;
import com.reprise.apitoken.ApiScope;
import com.reprise.common.util.UuidV7;
import com.reprise.security.JwtService;

import tools.jackson.databind.ObjectMapper;

@AutoConfigureMockMvc
@Import(StubClientMetadata.class)
class GrantRevocationIT extends AbstractIntegrationTest {

  @Autowired private JdbcTemplate jdbc;
  @Autowired private OAuthGrantRepository grants;
  @Autowired private OAuthGrantRevoker revoker;
  @Autowired private GrantRevocation revocation;
  @Autowired private TransactionTemplate transactions;
  @Autowired private MockMvc mvc;
  @Autowired private ClientRegistry registry;
  @Autowired private JwtService jwtService;
  @Autowired private ObjectMapper json;

  private OAuthFlow flow;

  @BeforeEach
  @AfterEach
  void clean() {
    StubClientMetadata.reset();
    registry.clearCaches();
    flow = new OAuthFlow(mvc, jdbc, jwtService, json);
    jdbc.execute("TRUNCATE TABLE users CASCADE");
  }

  @Test
  void should_revokeEveryLiveGrantOfTheUser_when_revokeAll() {
    // given: two users with two grants each
    UUID first = fixture.user().id();
    UUID second = fixture.user().id();
    UUID a1 = grant(first);
    UUID a2 = grant(first);
    UUID b1 = grant(second);
    UUID b2 = grant(second);

    // when
    transactions.executeWithoutResult(status -> revoker.revokeAll(first));

    // then
    assertThat(revokedAt(a1)).isNotNull();
    assertThat(revokedAt(a2)).isNotNull();
    assertThat(revokedAt(b1)).isNull();
    assertThat(revokedAt(b2)).isNull();
  }

  @Test
  void should_commitRevocation_when_callerTransactionRollsBack() {
    // given
    UUID id = grant(fixture.user().id());

    // when: the caller's transaction fails after asking for the revocation
    try {
      transactions.executeWithoutResult(
          status -> {
            revocation.revokeNow(id);
            throw new IllegalStateException("caller rolls back");
          });
    } catch (IllegalStateException expected) {
      // the point of the test
    }

    // then
    assertThat(revokedAt(id)).isNotNull();
  }

  private UUID grant(UUID userId) {
    OAuthGrant grant = new OAuthGrant();
    grant.setId(UuidV7.generate());
    grant.setUserId(userId);
    grant.setClientId("https://client.example/metadata.json");
    grant.setClientName("Claude");
    grant.setRedirectUri("https://client.example/callback");
    grant.setResource("https://reprise.example/mcp");
    grant.setScopes(Set.of(ApiScope.SESSIONS_READ));
    return grants.saveAndFlush(grant).getId();
  }

  private Object revokedAt(UUID id) {
    return jdbc.queryForObject(
        "select revoked_at from oauth_grants where id = ?", java.sql.Timestamp.class, id);
  }

  @Test
  void should_refuseRedeemingACodeIssuedBeforeRevokeAll_when_userGrantsAreRevoked()
      throws Exception {
    // Given: a code issued but not yet redeemed
    UUID user = fixture.user().id();
    String code = flow.code(user, "[\"sessions:read\"]");

    // When
    transactions.executeWithoutResult(status -> revoker.revokeAll(user));

    // Then
    mvc.perform(
            post("/api/v1/oauth/token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("grant_type", "authorization_code")
                .param("code", code)
                .param("client_id", StubClientMetadata.CHATGPT)
                .param("redirect_uri", AuthorizeIT.REDIRECT)
                .param("code_verifier", OAuthFlow.VERIFIER)
                .with(
                    r -> {
                      r.setRemoteAddr("10.8.0.1");
                      return r;
                    }))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("invalid_grant"));
  }
}
