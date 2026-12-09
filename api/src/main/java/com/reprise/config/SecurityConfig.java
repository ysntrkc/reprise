package com.reprise.config;

import java.util.function.Supplier;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import com.reprise.apitoken.ApiTokenAuthenticator;
import com.reprise.oauth.OAuthAccessTokenAuthenticator;
import com.reprise.security.ApiTokenAuthentication;
import com.reprise.security.ApiTokenAuthenticationFilter;
import com.reprise.security.FeatureProperties;
import com.reprise.security.JwtAuthenticationFilter;
import com.reprise.security.JwtService;
import com.reprise.security.TokenRouteScopes;
import com.reprise.security.TokenRouteScopes.ScopeRequirement;
import com.reprise.user.UserRepository;

/**
 * Deny by default, with API-token authentication before JWT authentication. The token filter
 * resolves {@code rpr_} bearers; the JWT filter skips them and never overwrites an authentication.
 * Token authorisation consults the scope route table before any public or role rule, and its write
 * scopes are gated by {@code app.features.mcp-write-tools}. Other callers retain the existing
 * rules.
 *
 * <p>Both filters are constructed here rather than injected, and neither is a bean: Spring Boot
 * registers every {@code Filter} bean with the servlet container as well, which would give it a
 * second life outside the chain — on dispatch types the chain does not cover, ordered only by the
 * accident of having no {@code @Order}. Each belongs to this chain and nothing else.
 */
@Configuration
@EnableWebSecurity
class SecurityConfig {

  /**
   * The five auth endpoints the API-endpoints document marks "Auth: None". Named one by one,
   * because {@code /api/v1/auth} is not a uniformly public space — {@code /auth/logout} is
   * documented "Auth: JWT", and a wildcard here would publish it, along with any later
   * authenticated endpoint under the same prefix, without anyone deciding to.
   *
   * <p>Pinned to {@code POST} below for the same reason the path list is written out. "Auth: None"
   * is a statement about the one method each of these maps; permitting every method publishes
   * whatever a later commit maps on the same path — a {@code GET /auth/password/reset} that took
   * its token from the query string, say — without anyone deciding to. The actuator rules alongside
   * pin {@code GET} already; this makes the method part of the decision everywhere. CORS preflight
   * is unaffected: the CORS filter answers an {@code OPTIONS} preflight before authorisation is
   * consulted, which {@code CorsIT} drives against an endpoint that is not public at all.
   */
  private static final String[] PUBLIC_AUTH_ENDPOINTS = {
    "/api/v1/auth/register",
    "/api/v1/auth/login",
    "/api/v1/auth/refresh",
    "/api/v1/auth/password/forgot",
    "/api/v1/auth/password/reset"
  };

  @Bean
  SecurityFilterChain filterChain(
      HttpSecurity http,
      Environment environment,
      AuthenticationEntryPoint entryPoint,
      AccessDeniedHandler deniedHandler,
      JwtService jwtService,
      ApiTokenAuthenticator authenticator,
      OAuthAccessTokenAuthenticator oauthAuthenticator,
      UserRepository userRepository,
      TokenRouteScopes routes,
      FeatureProperties features)
      throws Exception {
    http.csrf(csrf -> csrf.disable())
        .cors(Customizer.withDefaults())
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        // The chain rejects before the dispatcher runs, so the @RestControllerAdvice never
        // sees these requests; without explicit handlers they answer with an empty 403.
        .exceptionHandling(
            handling ->
                handling.authenticationEntryPoint(entryPoint).accessDeniedHandler(deniedHandler))
        .authorizeHttpRequests(auth -> configureAuthorizations(auth, environment, routes, features))
        .addFilterBefore(
            new JwtAuthenticationFilter(jwtService), UsernamePasswordAuthenticationFilter.class)
        .addFilterBefore(
            new ApiTokenAuthenticationFilter(authenticator, oauthAuthenticator, userRepository),
            JwtAuthenticationFilter.class);

    return http.build();
  }

  private static void configureAuthorizations(
      AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry auth,
      Environment environment,
      TokenRouteScopes routes,
      FeatureProperties features) {
    auth.requestMatchers(
            request ->
                SecurityContextHolder.getContext().getAuthentication()
                    instanceof ApiTokenAuthentication)
        .access(
            (authentication, context) -> tokenDecision(authentication, context, routes, features));
    auth.requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**").permitAll();
    auth.requestMatchers(HttpMethod.GET, "/actuator/info").permitAll();
    // Reachable in production only from the internal network: Caddy does not route /actuator,
    // so permitting it here does not expose it publicly.
    auth.requestMatchers(HttpMethod.GET, "/actuator/prometheus").permitAll();
    if (environment.matchesProfiles("dev")) {
      auth.requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll();
    }
    // AuthorizationFilter runs on ERROR dispatches too, and the security context is not carried
    // into one: gating /error answers an authenticated caller with a 401 in place of the error
    // they asked about.
    auth.requestMatchers("/error").permitAll();
    auth.requestMatchers(HttpMethod.POST, PUBLIC_AUTH_ENDPOINTS).permitAll();
    auth.requestMatchers(HttpMethod.GET, "/.well-known/oauth-authorization-server").permitAll();
    auth.requestMatchers(HttpMethod.GET, "/api/v1/oauth/authorize").permitAll();
    auth.requestMatchers(HttpMethod.POST, "/api/v1/oauth/token").permitAll();
    auth.requestMatchers(HttpMethod.GET, "/api/v1/routine-shares/token/*").permitAll();
    // Only an administrator issues invitations.
    auth.requestMatchers("/api/v1/invites/**").hasRole("ADMIN");
    auth.anyRequest().authenticated();
  }

  private static AuthorizationDecision tokenDecision(
      Supplier<? extends Authentication> authentication,
      RequestAuthorizationContext context,
      TokenRouteScopes routes,
      FeatureProperties features) {
    ApiTokenAuthentication token = (ApiTokenAuthentication) authentication.get();
    var request = context.getRequest();
    String path = request.getRequestURI().substring(request.getContextPath().length());
    var required = routes.decision(HttpMethod.valueOf(request.getMethod()), path);
    if (required == TokenRouteScopes.AnyToken.INSTANCE) {
      return new AuthorizationDecision(true);
    }
    if (!(required instanceof ScopeRequirement scope) || !token.hasScope(scope.scope())) {
      return new AuthorizationDecision(false);
    }
    if (scope.scope().wire().endsWith(":write") && !features.mcpWriteTools()) {
      request.setAttribute("reprise.featureDisabled", Boolean.TRUE);
      return new AuthorizationDecision(false);
    }
    return new AuthorizationDecision(true);
  }
}
