package com.reprise.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import com.reprise.AbstractIntegrationTest;
import com.reprise.security.TokenRouteScopes.AnyToken;
import com.reprise.security.TokenRouteScopes.Denied;

class TokenRouteCoverageIT extends AbstractIntegrationTest {

  // Actuator registers a second RequestMappingHandlerMapping (controllerEndpointHandlerMapping);
  // the application controllers are all in the MVC one.
  @Autowired
  @Qualifier("requestMappingHandlerMapping")
  private RequestMappingHandlerMapping mappings;

  @Autowired private TokenRouteScopes routes;

  @Test
  void should_haveExplicitPolicyForEveryApplicationControllerMapping() {
    mappings
        .getHandlerMethods()
        .forEach(
            (info, handler) -> {
              if (!handler.getBeanType().getName().startsWith("com.reprise.")
                  || isTestSource(handler.getBeanType())) {
                return;
              }
              // A mapping with no method condition answers every method; the loop below would
              // then check nothing and pass for it.
              assertThat(info.getMethodsCondition().getMethods()).as("%s", handler).isNotEmpty();
              for (String path : patterns(info)) {
                for (org.springframework.web.bind.annotation.RequestMethod method :
                    info.getMethodsCondition().getMethods()) {
                  assertThat(routes.hasExplicitMapping(HttpMethod.valueOf(method.name()), path))
                      .as("%s %s (%s)", method, path, handler)
                      .isTrue();
                }
              }
            });
  }

  @Test
  void should_explicitlyDenyInfrastructureAndPublicRoutes() {
    for (String path :
        Set.of(
            "/error",
            "/actuator",
            "/actuator/health",
            "/v3/api-docs",
            "/v3/api-docs/swagger-config",
            "/swagger-ui",
            "/swagger-ui/index.html",
            "/swagger-ui.html",
            "/api/v1/auth/login")) {
      assertThat(routes.hasExplicitEntry(HttpMethod.GET, path)).as(path).isTrue();
      assertThat(routes.decision(HttpMethod.GET, path)).as(path).isInstanceOf(Denied.class);
    }
  }

  @Test
  void should_requirePlacesReadOnlyOnTheListRoute_and_denyTheRestOfThePlacesFamily() {
    assertThat(routes.decision(HttpMethod.GET, "/api/v1/places"))
        .isEqualTo(
            new TokenRouteScopes.ScopeRequirement(com.reprise.apitoken.ApiScope.PLACES_READ));
    for (HttpMethod method : new HttpMethod[] {HttpMethod.POST, HttpMethod.PATCH}) {
      assertThat(routes.decision(method, "/api/v1/places"))
          .as("%s", method)
          .isInstanceOf(Denied.class);
    }
    assertThat(routes.decision(HttpMethod.GET, "/api/v1/places/" + java.util.UUID.randomUUID()))
        .isInstanceOf(Denied.class);
  }

  @Test
  void should_admitAnyTokenOnlyOnCurrentTokenRoute_and_denyApiTokenManagement() {
    assertThat(routes.decision(HttpMethod.GET, "/api/v1/api-tokens/current"))
        .isSameAs(AnyToken.INSTANCE);
    for (String path :
        Set.of("/api/v1/api-tokens", "/api/v1/api-tokens/" + java.util.UUID.randomUUID())) {
      assertThat(routes.decision(HttpMethod.GET, path)).as(path).isInstanceOf(Denied.class);
    }
    assertThat(routes.decision(HttpMethod.DELETE, "/api/v1/api-tokens/current"))
        .isInstanceOf(Denied.class);
  }

  /**
   * Controllers compiled from {@code src/test} (such as {@code ThrowingTestController}) are in this
   * context but never ship, so they need no production policy. Decided by where the class was
   * loaded from rather than by name, so a production controller cannot opt out by naming.
   */
  private static boolean isTestSource(Class<?> type) {
    var source = type.getProtectionDomain().getCodeSource();
    return source != null && source.getLocation().getPath().contains("/test-classes/");
  }

  private static Set<String> patterns(RequestMappingInfo info) {
    var condition = info.getPathPatternsCondition();
    assertThat(condition).as("PathPatternParser must be active").isNotNull();
    return condition.getPatternValues();
  }
}
