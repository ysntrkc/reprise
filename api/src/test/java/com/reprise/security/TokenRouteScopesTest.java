package com.reprise.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.HttpMethod;

import com.reprise.apitoken.ApiScope;
import com.reprise.security.TokenRouteScopes.AnyToken;
import com.reprise.security.TokenRouteScopes.Denied;
import com.reprise.security.TokenRouteScopes.ScopeRequirement;

class TokenRouteScopesTest {

  private final TokenRouteScopes routes = new TokenRouteScopes();

  @ParameterizedTest
  @MethodSource("allowedRoutes")
  void should_requireSpecifiedScope_when_routeIsClassified(
      HttpMethod method, String path, ApiScope scope) {
    assertThat(routes.decision(method, path)).isEqualTo(new ScopeRequirement(scope));
    assertThat(routes.hasExplicitEntry(method, path)).isTrue();
  }

  static Stream<Arguments> allowedRoutes() {
    return Stream.of(
        row("GET", "/exercises/filters", ApiScope.EXERCISES_READ),
        row("GET", "/exercises", ApiScope.EXERCISES_READ),
        row("GET", "/exercises/123", ApiScope.EXERCISES_READ),
        row("POST", "/exercises", ApiScope.EXERCISES_WRITE),
        row("PATCH", "/exercises/123", ApiScope.EXERCISES_WRITE),
        row("DELETE", "/exercises/123", ApiScope.EXERCISES_WRITE),
        row("GET", "/routines", ApiScope.ROUTINES_READ),
        row("GET", "/routines/123", ApiScope.ROUTINES_READ),
        row("POST", "/routines", ApiScope.ROUTINES_WRITE),
        row("PUT", "/routines/123", ApiScope.ROUTINES_WRITE),
        row("PATCH", "/routines/123", ApiScope.ROUTINES_WRITE),
        row("DELETE", "/routines/123", ApiScope.ROUTINES_WRITE),
        row("POST", "/routines/123/duplicate", ApiScope.ROUTINES_WRITE),
        row("POST", "/routines/from-session/123", ApiScope.ROUTINES_WRITE),
        row("GET", "/workout-sessions/last-values", ApiScope.SESSIONS_READ),
        row("GET", "/workout-sessions", ApiScope.SESSIONS_READ),
        row("GET", "/workout-sessions/123", ApiScope.SESSIONS_READ),
        row("POST", "/workout-sessions", ApiScope.SESSIONS_WRITE),
        row("PUT", "/workout-sessions/123", ApiScope.SESSIONS_WRITE),
        row("PATCH", "/workout-sessions/123", ApiScope.SESSIONS_WRITE),
        row("DELETE", "/workout-sessions/123", ApiScope.SESSIONS_WRITE),
        row("POST", "/workout-sessions/123/complete", ApiScope.SESSIONS_WRITE),
        row("POST", "/workout-sessions/123/reopen", ApiScope.SESSIONS_WRITE),
        row("POST", "/workout-sessions/from-routine/123", ApiScope.SESSIONS_WRITE),
        row("GET", "/body-measurements/series", ApiScope.MEASUREMENTS_READ),
        row("GET", "/body-measurements", ApiScope.MEASUREMENTS_READ),
        row("GET", "/body-measurements/123", ApiScope.MEASUREMENTS_READ),
        row("POST", "/body-measurements", ApiScope.MEASUREMENTS_WRITE),
        row("PUT", "/body-measurements/123", ApiScope.MEASUREMENTS_WRITE),
        row("DELETE", "/body-measurements/123", ApiScope.MEASUREMENTS_WRITE),
        row("GET", "/places", ApiScope.PLACES_READ),
        row("GET", "/analytics/summary", ApiScope.ANALYTICS_READ),
        row("GET", "/analytics/progression", ApiScope.ANALYTICS_READ),
        row("GET", "/analytics/personal-records", ApiScope.ANALYTICS_READ),
        row("GET", "/export/sessions", ApiScope.SESSIONS_READ),
        row("GET", "/export/measurements", ApiScope.MEASUREMENTS_READ),
        row("GET", "/export/sessions/template", ApiScope.SESSIONS_WRITE),
        row("POST", "/import/sessions", ApiScope.SESSIONS_WRITE),
        row("POST", "/import/sessions/confirm", ApiScope.SESSIONS_WRITE));
  }

  private static Arguments row(String method, String path, ApiScope scope) {
    return Arguments.of(HttpMethod.valueOf(method), "/api/v1" + path, scope);
  }

  @ParameterizedTest
  @MethodSource("deniedRoutes")
  void should_explicitlyDeny_when_routeIsForbidden(HttpMethod method, String path) {
    assertThat(routes.decision(method, path)).isInstanceOf(Denied.class);
    assertThat(routes.hasExplicitEntry(method, path)).isTrue();
  }

  static Stream<Arguments> deniedRoutes() {
    return Stream.of(
            "/api/v1/places/123",
            "/api/v1/sync",
            "/api/v1/sync/pull",
            "/api/v1/users",
            "/api/v1/users/me",
            "/api/v1/account",
            "/api/v1/account/deletion",
            "/api/v1/api-tokens",
            "/api/v1/api-tokens/123",
            "/api/v1/invites",
            "/api/v1/invites/123",
            "/api/v1/auth",
            "/api/v1/auth/login",
            "/api/v1/oauth/grants",
            "/api/v1/oauth/requests/x",
            "/api/v1/notifications",
            "/api/v1/notifications/vapid-key",
            "/api/v1/notifications/reminders/123",
            "/.well-known/oauth-authorization-server",
            "/actuator",
            "/actuator/health",
            "/error",
            "/v3/api-docs",
            "/v3/api-docs/swagger-config",
            "/swagger-ui",
            "/swagger-ui/index.html",
            "/swagger-ui.html")
        .map(path -> Arguments.of(HttpMethod.GET, path));
  }

  @Test
  void should_explicitlyDeny_when_notificationRoutesUseAnyMethod() {
    for (HttpMethod method :
        new HttpMethod[] {HttpMethod.POST, HttpMethod.PATCH, HttpMethod.DELETE}) {
      for (String path :
          new String[] {
            "/api/v1/notifications/test",
            "/api/v1/notifications/subscriptions",
            "/api/v1/notifications/reminders/123"
          }) {
        assertThat(routes.decision(method, path))
            .as("%s %s", method, path)
            .isSameAs(Denied.INSTANCE);
        assertThat(routes.hasExplicitEntry(method, path)).as("%s %s", method, path).isTrue();
      }
    }
  }

  @Test
  void should_explicitlyDeny_when_routineShareRoutes() {
    String id = UUID.randomUUID().toString();
    for (String path :
        new String[] {"/api/v1/routine-shares/incoming", "/api/v1/routine-shares/token/abc"}) {
      assertThat(routes.decision(HttpMethod.GET, path)).isSameAs(Denied.INSTANCE);
      assertThat(routes.hasExplicitEntry(HttpMethod.GET, path)).isTrue();
    }
    String path = "/api/v1/routines/" + id + "/shares";
    assertThat(routes.decision(HttpMethod.POST, path)).isSameAs(Denied.INSTANCE);
    assertThat(routes.hasExplicitEntry(HttpMethod.POST, path)).isTrue();
    assertThat(routes.hasExplicitMapping(HttpMethod.POST, "/api/v1/routines/{id}/shares")).isTrue();
  }

  @Test
  void should_requireSymptomsRead_when_readingTheDiary() {
    // Given/When/Then
    for (String path :
        new String[] {
          "/api/v1/symptoms", "/api/v1/symptoms/" + UUID.randomUUID(), "/api/v1/symptom-issues"
        }) {
      assertThat(routes.decision(HttpMethod.GET, path))
          .as(path)
          .isEqualTo(new ScopeRequirement(ApiScope.SYMPTOMS_READ));
    }
    assertThat(routes.decision(HttpMethod.GET, "/api/v1/export/symptoms"))
        .isInstanceOf(Denied.class);
  }

  @Test
  void should_requireSymptomsWrite_when_loggingASymptom() {
    // Given/When/Then
    assertThat(routes.decision(HttpMethod.POST, "/api/v1/symptoms"))
        .isEqualTo(new ScopeRequirement(ApiScope.SYMPTOMS_WRITE));
  }

  @Test
  void should_denyEveryOtherPlacesRoute_when_onlyTheListIsAllowed() {
    // Given/When/Then: the literal GET list is the only places route a token may reach
    assertThat(routes.decision(HttpMethod.GET, "/api/v1/places"))
        .isEqualTo(new ScopeRequirement(ApiScope.PLACES_READ));
    assertThat(routes.decision(HttpMethod.GET, "/api/v1/places/"))
        .isEqualTo(new ScopeRequirement(ApiScope.PLACES_READ));
    for (HttpMethod method :
        new HttpMethod[] {HttpMethod.POST, HttpMethod.PUT, HttpMethod.PATCH, HttpMethod.DELETE}) {
      assertThat(routes.decision(method, "/api/v1/places"))
          .as("%s list", method)
          .isInstanceOf(Denied.class);
      assertThat(routes.decision(method, "/api/v1/places/123"))
          .as("%s item", method)
          .isInstanceOf(Denied.class);
    }
    assertThat(routes.decision(HttpMethod.GET, "/api/v1/places/123")).isInstanceOf(Denied.class);
    assertThat(routes.decision(HttpMethod.GET, "/api/v1/places/123/rack"))
        .isInstanceOf(Denied.class);
  }

  @Test
  void should_explicitlyDeny_when_exportIsSensitive() {
    for (String path : new String[] {"/api/v1/export/symptoms", "/api/v1/export/archive"}) {
      assertThat(routes.decision(HttpMethod.GET, path)).isInstanceOf(Denied.class);
      assertThat(routes.hasExplicitEntry(HttpMethod.GET, path)).isTrue();
    }
  }

  @Test
  void should_denyWithoutExplicitEntry_when_methodOrPathIsUnlisted() {
    for (String path : new String[] {"/api/v1/exercises/extra/segment", "/api/v1/new-route"}) {
      assertThat(routes.decision(HttpMethod.GET, path)).isInstanceOf(Denied.class);
      assertThat(routes.hasExplicitEntry(HttpMethod.GET, path)).isFalse();
    }
    assertThat(routes.decision(HttpMethod.OPTIONS, "/api/v1/exercises")).isInstanceOf(Denied.class);
    assertThat(routes.hasExplicitEntry(HttpMethod.HEAD, "/api/v1/exercises")).isFalse();
  }

  @Test
  void should_classifyTrailingSlashesLikeTheirCanonicalPaths() {
    assertThat(routes.decision(HttpMethod.GET, "/api/v1/sync/pull/"))
        .isEqualTo(routes.decision(HttpMethod.GET, "/api/v1/sync/pull"));
    assertThat(routes.decision(HttpMethod.GET, "/api/v1/exercises/"))
        .isEqualTo(new ScopeRequirement(ApiScope.EXERCISES_READ));
  }

  @Test
  void should_admitAnyToken_when_routeIsCurrentTokenIntrospection() {
    // Given/When/Then: the one api-tokens row a token may call, ordered before the family denial
    assertThat(routes.decision(HttpMethod.GET, "/api/v1/api-tokens/current"))
        .isSameAs(AnyToken.INSTANCE);
    assertThat(routes.decision(HttpMethod.GET, "/api/v1/api-tokens/current/"))
        .isSameAs(AnyToken.INSTANCE);
    assertThat(routes.hasExplicitEntry(HttpMethod.GET, "/api/v1/api-tokens/current")).isTrue();
    assertThat(routes.hasExplicitMapping(HttpMethod.GET, "/api/v1/api-tokens/current")).isTrue();
  }

  @Test
  void should_denyOtherApiTokenRoutes_when_currentIsAnyToken() {
    for (HttpMethod method :
        new HttpMethod[] {HttpMethod.POST, HttpMethod.PUT, HttpMethod.PATCH, HttpMethod.DELETE}) {
      assertThat(routes.decision(method, "/api/v1/api-tokens/current")).isInstanceOf(Denied.class);
    }
    assertThat(routes.decision(HttpMethod.GET, "/api/v1/api-tokens")).isInstanceOf(Denied.class);
    assertThat(routes.decision(HttpMethod.GET, "/api/v1/api-tokens/123"))
        .isInstanceOf(Denied.class);
    assertThat(routes.decision(HttpMethod.GET, "/api/v1/api-tokens/current/extra"))
        .isInstanceOf(Denied.class);
  }

  @Test
  void should_denyOAuthTokenEndpoint_when_calledWithAnApiToken() {
    // Given / When / Then
    assertThat(routes.decision(HttpMethod.POST, "/api/v1/oauth/token")).isInstanceOf(Denied.class);
    assertThat(routes.hasExplicitEntry(HttpMethod.POST, "/api/v1/oauth/token")).isTrue();
  }
}
