package com.reprise.security;

import java.io.IOException;
import java.util.Optional;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import com.reprise.apitoken.ApiTokenAuthenticator;
import com.reprise.apitoken.AuthenticatedToken;
import com.reprise.oauth.OAuthAccessTokenAuthenticator;
import com.reprise.user.UserRepository;

/**
 * Resolves API bearer tokens before JWT authentication. An unusable token or absent owner leaves
 * the context empty for the chain's normal authentication entry point. Like the JWT filter, this is
 * constructed only in {@code SecurityConfig}, not registered as a servlet filter bean.
 */
public class ApiTokenAuthenticationFilter extends OncePerRequestFilter {

  private static final String PREFIX = "Bearer ";
  private static final String OAUTH_PREFIX = "rpr_oat_";

  private final ApiTokenAuthenticator authenticator;
  private final OAuthAccessTokenAuthenticator oauthAuthenticator;
  private final UserRepository users;

  public ApiTokenAuthenticationFilter(
      ApiTokenAuthenticator authenticator,
      OAuthAccessTokenAuthenticator oauthAuthenticator,
      UserRepository users) {
    this.authenticator = authenticator;
    this.oauthAuthenticator = oauthAuthenticator;
    this.users = users;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
      throws ServletException, IOException {
    if (SecurityContextHolder.getContext().getAuthentication() == null) {
      String header = request.getHeader("Authorization");
      if (header != null && header.regionMatches(true, 0, PREFIX, 0, PREFIX.length())) {
        String bearer = header.substring(PREFIX.length());
        if (bearer.startsWith("rpr_")) {
          resolve(bearer).ifPresent(SecurityContextHolder.getContext()::setAuthentication);
        }
      }
    }
    filterChain.doFilter(request, response);
  }

  private Optional<ApiTokenAuthentication> resolve(String bearer) {
    Optional<AuthenticatedToken> authenticated =
        bearer.startsWith(OAUTH_PREFIX)
            ? oauthAuthenticator.authenticate(bearer)
            : authenticator.authenticate(bearer);
    return authenticated.flatMap(
        token ->
            users
                .findById(token.userId())
                .map(
                    user ->
                        new ApiTokenAuthentication(
                            new CurrentUser(user.getId(), user.getEmail(), user.getRole()),
                            token.tokenId(),
                            token.scopes(),
                            token.oauth())));
  }
}
