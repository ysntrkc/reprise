package com.reprise.oauth;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Redirect URI matching: exact string, except loopback addresses, where the port is free. */
final class RedirectUris {

  private static final Set<String> LOOPBACK_HOSTS = Set.of("localhost", "127.0.0.1", "[::1]");

  private RedirectUris() {}

  static boolean matches(String requested, List<String> declared) {
    URI req = parse(requested);
    if (req == null) {
      return false;
    }
    if (!isLoopback(req)) {
      return declared.contains(requested);
    }
    return declared.stream()
        .map(RedirectUris::parse)
        .filter(Objects::nonNull)
        .filter(RedirectUris::isLoopback)
        .anyMatch(d -> samePortless(req, d));
  }

  static boolean isLoopback(URI uri) {
    return "http".equals(uri.getScheme())
        && uri.getHost() != null
        && LOOPBACK_HOSTS.contains(uri.getHost())
        && uri.getRawUserInfo() == null
        && uri.getRawFragment() == null;
  }

  private static boolean samePortless(URI a, URI b) {
    return a.getHost().equals(b.getHost())
        && Objects.equals(a.getRawPath(), b.getRawPath())
        && Objects.equals(a.getRawQuery(), b.getRawQuery());
  }

  private static URI parse(String raw) {
    if (raw == null) {
      return null;
    }
    try {
      URI uri = new URI(raw);
      return uri.isAbsolute() ? uri : null;
    } catch (URISyntaxException e) {
      return null;
    }
  }
}
