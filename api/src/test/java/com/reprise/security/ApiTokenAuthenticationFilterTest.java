package com.reprise.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import com.reprise.apitoken.ApiScope;
import com.reprise.apitoken.ApiTokenAuthenticator;
import com.reprise.apitoken.AuthenticatedToken;
import com.reprise.apitoken.OAuthTokenInfo;
import com.reprise.oauth.OAuthAccessTokenAuthenticator;
import com.reprise.user.Role;
import com.reprise.user.User;
import com.reprise.user.UserRepository;

class ApiTokenAuthenticationFilterTest {

  private final ApiTokenAuthenticator authenticator = mock(ApiTokenAuthenticator.class);
  private final UserRepository users = mock(UserRepository.class);
  private final OAuthAccessTokenAuthenticator oauth = mock(OAuthAccessTokenAuthenticator.class);
  private final ApiTokenAuthenticationFilter filter =
      new ApiTokenAuthenticationFilter(authenticator, oauth, users);
  private final MockHttpServletRequest request = new MockHttpServletRequest();
  private final MockHttpServletResponse response = new MockHttpServletResponse();
  private final MockFilterChain chain = new MockFilterChain();

  @AfterEach
  void clearContext() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void should_grantOnlyScopeAuthorities_when_aBearerTokenIsValid() throws Exception {
    // given
    UUID id = UUID.randomUUID(), owner = UUID.randomUUID();
    User user = new User();
    user.setId(owner);
    user.setEmail("a@example.com");
    user.setRole(Role.ADMIN);
    given(authenticator.authenticate("rpr_live_secret"))
        .willReturn(Optional.of(new AuthenticatedToken(id, owner, Set.of(ApiScope.SESSIONS_READ))));
    given(users.findById(owner)).willReturn(Optional.of(user));
    request.addHeader("Authorization", "bearer rpr_live_secret");

    // when
    filter.doFilter(request, response, chain);

    // then
    Authentication result = SecurityContextHolder.getContext().getAuthentication();
    assertThat(result).isInstanceOf(ApiTokenAuthentication.class);
    assertThat(result.getPrincipal())
        .isEqualTo(new CurrentUser(owner, "a@example.com", Role.ADMIN));
    assertThat(result.getAuthorities())
        .extracting(GrantedAuthority::getAuthority)
        .containsExactly("SCOPE_sessions:read");
    assertThat(result.getCredentials()).isNull();
    ApiTokenAuthentication tokenAuthentication = (ApiTokenAuthentication) result;
    assertThat(tokenAuthentication.tokenId()).isEqualTo(id);
    assertThat(tokenAuthentication.hasScope(ApiScope.SESSIONS_READ)).isTrue();
    assertThat(tokenAuthentication.hasScope(ApiScope.SESSIONS_WRITE)).isFalse();
    assertThat(chain.getRequest()).isSameAs(request);
    verifyNoInteractions(oauth);
  }

  @Test
  void should_leaveContextEmpty_when_tokenIsRejected() throws Exception {
    // given
    request.addHeader("Authorization", "Bearer rpr_live_unknown");
    given(authenticator.authenticate("rpr_live_unknown")).willReturn(Optional.empty());

    // when
    filter.doFilter(request, response, chain);

    // then
    assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    verifyNoInteractions(users, oauth);
  }

  @Test
  void should_leaveContextEmpty_when_tokenOwnerIsMissing() throws Exception {
    // given
    UUID owner = UUID.randomUUID();
    request.addHeader("Authorization", "Bearer rpr_live_secret");
    given(authenticator.authenticate("rpr_live_secret"))
        .willReturn(
            Optional.of(
                new AuthenticatedToken(UUID.randomUUID(), owner, Set.of(ApiScope.SESSIONS_READ))));
    given(users.findById(owner)).willReturn(Optional.empty());

    // when
    filter.doFilter(request, response, chain);

    // then
    assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
  }

  @Test
  void should_leaveContextUntouched_when_headerIsAbsent() throws Exception {
    // when
    filter.doFilter(request, response, chain);

    // then
    assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    verifyNoInteractions(authenticator, oauth, users);
    assertThat(chain.getRequest()).isSameAs(request);
  }

  @Test
  void should_leaveContextUntouched_when_bearerValueIsNotAnApiToken() throws Exception {
    // given
    request.addHeader("Authorization", "Bearer jwt.value");

    // when
    filter.doFilter(request, response, chain);

    // then
    assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    verifyNoInteractions(authenticator, oauth, users);
  }

  @Test
  void should_notOverwrite_when_anAuthenticationIsAlreadyPresent() throws Exception {
    // given
    Authentication existing = new UsernamePasswordAuthenticationToken("existing", null, Set.of());
    SecurityContextHolder.getContext().setAuthentication(existing);
    request.addHeader("Authorization", "Bearer rpr_live_secret");

    // when
    filter.doFilter(request, response, chain);

    // then
    assertThat(SecurityContextHolder.getContext().getAuthentication()).isSameAs(existing);
    verifyNoInteractions(authenticator, oauth, users);
  }

  @Test
  void should_propagateDataAccessFailure_when_tokenLookupFails() {
    // given
    request.addHeader("Authorization", "Bearer rpr_live_secret");
    var failure = new DataAccessResourceFailureException("database unavailable");
    given(authenticator.authenticate("rpr_live_secret")).willThrow(failure);

    // when / then
    assertThatThrownBy(() -> filter.doFilter(request, response, chain)).isSameAs(failure);
    verifyNoInteractions(users, oauth);
  }

  @Test
  void should_useOAuthAuthenticatorOnly_when_bearerIsOAuthAccessToken() throws Exception {
    // given
    ApiTokenAuthenticationFilter both =
        new ApiTokenAuthenticationFilter(authenticator, oauth, users);
    UUID grant = UUID.randomUUID(), owner = UUID.randomUUID();
    Instant expires = Instant.parse("2026-10-01T10:00:00Z");
    OAuthTokenInfo info = new OAuthTokenInfo("ChatGPT", "rpr_oat_abcdefgh\u2026", expires);
    User user = new User();
    user.setId(owner);
    user.setEmail("a@example.com");
    user.setRole(Role.USER);
    given(oauth.authenticate("rpr_oat_secret"))
        .willReturn(
            Optional.of(
                new AuthenticatedToken(grant, owner, Set.of(ApiScope.SESSIONS_READ), info)));
    given(users.findById(owner)).willReturn(Optional.of(user));
    request.addHeader("Authorization", "Bearer rpr_oat_secret");

    // when
    both.doFilter(request, response, chain);

    // then
    ApiTokenAuthentication result =
        (ApiTokenAuthentication) SecurityContextHolder.getContext().getAuthentication();
    assertThat(result.oauth()).isEqualTo(info);
    assertThat(result.tokenId()).isEqualTo(grant);
    verifyNoInteractions(authenticator);
  }

  @Test
  void should_leaveContextEmpty_when_oauthTokenRejected() throws Exception {
    // given
    ApiTokenAuthenticationFilter both =
        new ApiTokenAuthenticationFilter(authenticator, oauth, users);
    given(oauth.authenticate("rpr_oat_bad")).willReturn(Optional.empty());
    request.addHeader("Authorization", "Bearer rpr_oat_bad");

    // when
    both.doFilter(request, response, chain);

    // then
    assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    assertThat(chain.getRequest()).isSameAs(request);
  }

  @Test
  void should_carryNoOAuthInfo_when_personalToken() throws Exception {
    // given
    UUID id = UUID.randomUUID(), owner = UUID.randomUUID();
    User user = new User();
    user.setId(owner);
    user.setEmail("a@example.com");
    user.setRole(Role.USER);
    given(authenticator.authenticate("rpr_live_x"))
        .willReturn(Optional.of(new AuthenticatedToken(id, owner, Set.of(ApiScope.SESSIONS_READ))));
    given(users.findById(owner)).willReturn(Optional.of(user));
    request.addHeader("Authorization", "Bearer rpr_live_x");

    // when
    filter.doFilter(request, response, chain);

    // then
    assertThat(
            ((ApiTokenAuthentication) SecurityContextHolder.getContext().getAuthentication())
                .oauth())
        .isNull();
    verifyNoInteractions(oauth);
  }
}
