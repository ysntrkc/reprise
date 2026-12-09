package com.reprise.oauth;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Identity, token lifetimes and the client allowlist of the OAuth authorization server.
 *
 * <p>The compact constructor validates, so a deployment with a malformed issuer or resource fails
 * to bind at startup. {@code app.oauth.issuer} and {@code app.oauth.resource} have no default in
 * the prod profile.
 */
@ConfigurationProperties(prefix = "app.oauth")
public record OAuthProperties(
    URI issuer, URI resource, Duration accessTtl, Duration refreshTtl, List<Client> clients) {

  /** A known client document: its URL (the {@code client_id}) and the name shown to the user. */
  public record Client(String clientId, String name) {}

  public OAuthProperties {
    requireUrl(issuer, "app.oauth.issuer");
    requireUrl(resource, "app.oauth.resource");
    String issuerPath = issuer.getRawPath();
    if (issuerPath != null && !issuerPath.isEmpty()) {
      throw new IllegalArgumentException("app.oauth.issuer must have no path");
    }
    String resourcePath = resource.getRawPath();
    if (resourcePath == null || resourcePath.isEmpty() || resourcePath.equals("/")) {
      throw new IllegalArgumentException("app.oauth.resource must name the MCP path, such as /mcp");
    }
    if (isNotPositive(accessTtl) || isNotPositive(refreshTtl)) {
      throw new IllegalArgumentException("app.oauth token lifetimes must be positive");
    }
    if (clients == null || clients.isEmpty()) {
      throw new IllegalArgumentException("app.oauth.clients must list at least one client");
    }
    clients = List.copyOf(clients);
  }

  private static boolean isNotPositive(Duration ttl) {
    return ttl == null || ttl.isNegative() || ttl.isZero();
  }

  private static void requireUrl(URI url, String name) {
    if (url == null || !url.isAbsolute() || url.getHost() == null) {
      throw new IllegalArgumentException(name + " must be an absolute URL");
    }
    boolean loopback = Set.of("localhost", "127.0.0.1").contains(url.getHost());
    if (!"https".equals(url.getScheme()) && !("http".equals(url.getScheme()) && loopback)) {
      throw new IllegalArgumentException(name + " must use https (http only for a loopback host)");
    }
    if (url.getRawUserInfo() != null || url.getRawQuery() != null || url.getRawFragment() != null) {
      throw new IllegalArgumentException(
          name + " must not contain userinfo, a query or a fragment");
    }
  }

  /** Exact match only: a client id is a URL and is never normalised. */
  public Optional<Client> client(String clientId) {
    return clients.stream().filter(c -> c.clientId().equals(clientId)).findFirst();
  }

  public String issuerString() {
    return issuer.toString();
  }

  public String resourceString() {
    return resource.toString();
  }
}
