package com.reprise.security;

import java.util.ArrayList;
import java.util.List;

import org.springframework.http.HttpMethod;
import org.springframework.http.server.PathContainer;
import org.springframework.stereotype.Component;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

import com.reprise.apitoken.ApiScope;

/** Ordered, explicit scope policy for API tokens. Unclassified requests are denied. */
@Component
public class TokenRouteScopes {

  public sealed interface Decision permits ScopeRequirement, AnyToken, Denied {}

  public record ScopeRequirement(ApiScope scope) implements Decision {}

  /** Any authenticated token may call the route, whatever scopes it holds. */
  public enum AnyToken implements Decision {
    INSTANCE
  }

  public enum Denied implements Decision {
    INSTANCE
  }

  private record Entry(HttpMethod method, String pattern, PathPattern parsed, Decision decision) {
    boolean matches(HttpMethod requestMethod, String path) {
      return (method == null || method.equals(requestMethod))
          && parsed.matches(PathContainer.parsePath(path));
    }
  }

  private final List<Entry> entries;

  public TokenRouteScopes() {
    List<Entry> routes = new ArrayList<>();
    addExerciseRoutes(routes);
    addRoutineRoutes(routes);
    addSessionRoutes(routes);
    addMeasurementRoutes(routes);
    addSymptomRoutes(routes);
    addPlaceRoutes(routes);
    addOtherRoutes(routes);
    addIntrospectionRoutes(routes);
    addDeniedRoutes(routes);
    entries = List.copyOf(routes);
  }

  private static void addExerciseRoutes(List<Entry> routes) {
    allow(routes, HttpMethod.GET, "/api/v1/exercises/filters", ApiScope.EXERCISES_READ);
    allow(routes, HttpMethod.GET, "/api/v1/exercises", ApiScope.EXERCISES_READ);
    allow(routes, HttpMethod.GET, "/api/v1/exercises/{id}", ApiScope.EXERCISES_READ);
    allow(routes, HttpMethod.POST, "/api/v1/exercises", ApiScope.EXERCISES_WRITE);
    allow(routes, HttpMethod.PATCH, "/api/v1/exercises/{id}", ApiScope.EXERCISES_WRITE);
    allow(routes, HttpMethod.DELETE, "/api/v1/exercises/{id}", ApiScope.EXERCISES_WRITE);
  }

  private static void addRoutineRoutes(List<Entry> routes) {
    allow(routes, HttpMethod.GET, "/api/v1/routines", ApiScope.ROUTINES_READ);
    allow(routes, HttpMethod.GET, "/api/v1/routines/{id}", ApiScope.ROUTINES_READ);
    allow(routes, HttpMethod.POST, "/api/v1/routines", ApiScope.ROUTINES_WRITE);
    allow(routes, HttpMethod.PUT, "/api/v1/routines/{id}", ApiScope.ROUTINES_WRITE);
    allow(routes, HttpMethod.PATCH, "/api/v1/routines/{id}", ApiScope.ROUTINES_WRITE);
    allow(routes, HttpMethod.DELETE, "/api/v1/routines/{id}", ApiScope.ROUTINES_WRITE);
    allow(routes, HttpMethod.POST, "/api/v1/routines/{id}/duplicate", ApiScope.ROUTINES_WRITE);
    allow(
        routes,
        HttpMethod.POST,
        "/api/v1/routines/from-session/{sessionId}",
        ApiScope.ROUTINES_WRITE);
  }

  private static void addSessionRoutes(List<Entry> routes) {
    allow(routes, HttpMethod.GET, "/api/v1/workout-sessions/last-values", ApiScope.SESSIONS_READ);
    allow(routes, HttpMethod.GET, "/api/v1/workout-sessions", ApiScope.SESSIONS_READ);
    allow(routes, HttpMethod.GET, "/api/v1/workout-sessions/{id}", ApiScope.SESSIONS_READ);
    allow(routes, HttpMethod.POST, "/api/v1/workout-sessions", ApiScope.SESSIONS_WRITE);
    allow(routes, HttpMethod.PUT, "/api/v1/workout-sessions/{id}", ApiScope.SESSIONS_WRITE);
    allow(routes, HttpMethod.PATCH, "/api/v1/workout-sessions/{id}", ApiScope.SESSIONS_WRITE);
    allow(routes, HttpMethod.DELETE, "/api/v1/workout-sessions/{id}", ApiScope.SESSIONS_WRITE);
    allow(
        routes, HttpMethod.POST, "/api/v1/workout-sessions/{id}/complete", ApiScope.SESSIONS_WRITE);
    allow(routes, HttpMethod.POST, "/api/v1/workout-sessions/{id}/reopen", ApiScope.SESSIONS_WRITE);
    allow(
        routes,
        HttpMethod.POST,
        "/api/v1/workout-sessions/from-routine/{routineId}",
        ApiScope.SESSIONS_WRITE);
  }

  private static void addMeasurementRoutes(List<Entry> routes) {
    allow(routes, HttpMethod.GET, "/api/v1/body-measurements/series", ApiScope.MEASUREMENTS_READ);
    allow(routes, HttpMethod.GET, "/api/v1/body-measurements", ApiScope.MEASUREMENTS_READ);
    allow(routes, HttpMethod.GET, "/api/v1/body-measurements/{id}", ApiScope.MEASUREMENTS_READ);
    allow(routes, HttpMethod.POST, "/api/v1/body-measurements", ApiScope.MEASUREMENTS_WRITE);
    allow(routes, HttpMethod.PUT, "/api/v1/body-measurements/{id}", ApiScope.MEASUREMENTS_WRITE);
    allow(routes, HttpMethod.DELETE, "/api/v1/body-measurements/{id}", ApiScope.MEASUREMENTS_WRITE);
  }

  /**
   * The diary over REST for personal tokens. Never grantable through OAuth ({@code
   * GrantableScopes}), and sync and the symptom export stay denied below.
   */
  private static void addSymptomRoutes(List<Entry> routes) {
    allow(routes, HttpMethod.GET, "/api/v1/symptoms", ApiScope.SYMPTOMS_READ);
    allow(routes, HttpMethod.GET, "/api/v1/symptoms/{id}", ApiScope.SYMPTOMS_READ);
    allow(routes, HttpMethod.GET, "/api/v1/symptom-issues", ApiScope.SYMPTOMS_READ);
    allow(routes, HttpMethod.POST, "/api/v1/symptoms", ApiScope.SYMPTOMS_WRITE);
    allow(routes, HttpMethod.PATCH, "/api/v1/symptoms/{id}", ApiScope.SYMPTOMS_WRITE);
    allow(routes, HttpMethod.DELETE, "/api/v1/symptoms/{id}", ApiScope.SYMPTOMS_WRITE);
  }

  /** Only the list, for resolving a place name; ordered before the {@code /places/**} denial. */
  private static void addPlaceRoutes(List<Entry> routes) {
    allow(routes, HttpMethod.GET, "/api/v1/places", ApiScope.PLACES_READ);
  }

  private static void addOtherRoutes(List<Entry> routes) {
    allow(routes, HttpMethod.GET, "/api/v1/analytics/summary", ApiScope.ANALYTICS_READ);
    allow(routes, HttpMethod.GET, "/api/v1/analytics/progression", ApiScope.ANALYTICS_READ);
    allow(routes, HttpMethod.GET, "/api/v1/analytics/personal-records", ApiScope.ANALYTICS_READ);
    allow(routes, HttpMethod.GET, "/api/v1/export/sessions/template", ApiScope.SESSIONS_WRITE);
    allow(routes, HttpMethod.GET, "/api/v1/export/sessions", ApiScope.SESSIONS_READ);
    allow(routes, HttpMethod.GET, "/api/v1/export/measurements", ApiScope.MEASUREMENTS_READ);
    allow(routes, HttpMethod.POST, "/api/v1/import/sessions/confirm", ApiScope.SESSIONS_WRITE);
    allow(routes, HttpMethod.POST, "/api/v1/import/sessions", ApiScope.SESSIONS_WRITE);
  }

  /**
   * Ordered before the {@code /api-tokens/**} denial: the one management route a token may call.
   */
  private static void addIntrospectionRoutes(List<Entry> routes) {
    add(routes, HttpMethod.GET, "/api/v1/api-tokens/current", AnyToken.INSTANCE);
  }

  private static void addDeniedRoutes(List<Entry> routes) {
    deny(routes, HttpMethod.GET, "/api/v1/export/symptoms");
    deny(routes, HttpMethod.GET, "/api/v1/export/archive");
    for (String family :
        List.of(
            "places",
            "sync",
            "users",
            "account",
            "api-tokens",
            "invites",
            "auth",
            "oauth",
            "notifications",
            "routine-shares")) {
      deny(routes, null, "/api/v1/" + family);
      deny(routes, null, "/api/v1/" + family + "/**");
    }
    deny(routes, null, "/api/v1/routines/{id}/shares");
    deny(routes, null, "/.well-known/**");
    deny(routes, null, "/actuator");
    deny(routes, null, "/actuator/**");
    deny(routes, null, "/error");
    deny(routes, null, "/v3/api-docs");
    deny(routes, null, "/v3/api-docs/**");
    deny(routes, null, "/swagger-ui");
    deny(routes, null, "/swagger-ui/**");
    deny(routes, null, "/swagger-ui.html");
  }

  public Decision decision(HttpMethod method, String path) {
    String normalized = normalize(path);
    return entries.stream()
        .filter(entry -> entry.matches(method, normalized))
        .findFirst()
        .map(Entry::decision)
        .orElse(Denied.INSTANCE);
  }

  /** Distinguishes a listed route from the deny-by-default outcome. */
  public boolean hasExplicitEntry(HttpMethod method, String path) {
    String normalized = normalize(path);
    return entries.stream().anyMatch(entry -> entry.matches(method, normalized));
  }

  /** Checks declared MVC patterns, so a removed literal cannot hide behind a variable route. */
  public boolean hasExplicitMapping(HttpMethod method, String mappingPattern) {
    return entries.stream()
        .anyMatch(
            entry ->
                (entry.method() == null || entry.method().equals(method))
                    && (entry.pattern().equals(mappingPattern)
                        || (entry.decision() == Denied.INSTANCE
                            && entry.pattern().endsWith("/**")
                            && mappingPattern.startsWith(
                                entry.pattern().substring(0, entry.pattern().length() - 2)))));
  }

  private static String normalize(String path) {
    return path.length() > 1 && path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
  }

  private static void allow(List<Entry> routes, HttpMethod method, String path, ApiScope scope) {
    add(routes, method, path, new ScopeRequirement(scope));
  }

  private static void deny(List<Entry> routes, HttpMethod method, String path) {
    add(routes, method, path, Denied.INSTANCE);
  }

  private static void add(List<Entry> routes, HttpMethod method, String path, Decision decision) {
    routes.add(new Entry(method, path, PathPatternParser.defaultInstance.parse(path), decision));
  }
}
