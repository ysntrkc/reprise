package com.reprise.oauth;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.springframework.stereotype.Component;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

/**
 * Decides whether an authorize request comes from an allowlisted assistant and returns to an
 * address that assistant declared in its own metadata document.
 *
 * <p>Documents are cached for an hour; a failed fetch is remembered for a minute so a broken or
 * hostile host cannot be used to make the server fetch repeatedly.
 */
@Component
class ClientRegistry {

  private final OAuthProperties properties;
  private final ClientMetadataFetcher fetcher;
  private final Cache<String, ClientDocument> documents;
  private final Cache<String, UntrustedClientException> failures;

  ClientRegistry(OAuthProperties properties, ClientMetadataFetcher fetcher, Clock clock) {
    this.properties = properties;
    this.fetcher = fetcher;
    this.documents = cache(Duration.ofHours(1), clock);
    this.failures = cache(Duration.ofSeconds(60), clock);
  }

  private static <V> Cache<String, V> cache(Duration ttl, Clock clock) {
    return Caffeine.newBuilder()
        .expireAfterWrite(ttl)
        .maximumSize(16)
        .ticker(() -> TimeUnit.MILLISECONDS.toNanos(clock.millis()))
        .build();
  }

  /** Forgets every cached document and failure. Exists for tests. */
  void clearCaches() {
    documents.invalidateAll();
    failures.invalidateAll();
  }

  VerifiedClient verify(String clientId, String redirectUri) {
    OAuthProperties.Client known =
        properties
            .client(clientId)
            .orElseThrow(
                () ->
                    new UntrustedClientException(
                        "This assistant is not one Reprise can connect to"));
    ClientDocument doc = document(clientId);
    requireAcceptable(clientId, doc);
    List<String> declared = doc.redirectUris() == null ? List.of() : doc.redirectUris();
    if (redirectUri == null || !RedirectUris.matches(redirectUri, declared)) {
      throw new UntrustedClientException("The return address is not one this assistant declared");
    }
    URI redirect = URI.create(redirectUri);
    return new VerifiedClient(
        clientId,
        known.name(),
        URI.create(clientId).getHost(),
        redirectUri,
        redirect.getHost(),
        RedirectUris.isLoopback(redirect));
  }

  private static void requireAcceptable(String clientId, ClientDocument doc) {
    if (!clientId.equals(doc.clientId())) {
      throw new UntrustedClientException("The assistant's client document does not name itself");
    }
    if (!offersNone(doc)) {
      throw new UntrustedClientException("The assistant must sign in as a public client");
    }
    if (doc.responseTypes() != null && !doc.responseTypes().contains("code")) {
      throw new UntrustedClientException("The assistant does not use the authorization code flow");
    }
  }

  private static boolean offersNone(ClientDocument doc) {
    return "none".equals(doc.tokenEndpointAuthMethod())
        || (doc.tokenEndpointAuthMethodsSupported() != null
            && doc.tokenEndpointAuthMethodsSupported().contains("none"));
  }

  private ClientDocument document(String clientId) {
    UntrustedClientException failure = failures.getIfPresent(clientId);
    if (failure != null) {
      throw new UntrustedClientException(failure.getMessage());
    }
    ClientDocument cached = documents.getIfPresent(clientId);
    if (cached != null) {
      return cached;
    }
    try {
      ClientDocument fetched = fetcher.fetch(clientId);
      documents.put(clientId, fetched);
      return fetched;
    } catch (UntrustedClientException e) {
      failures.put(clientId, e);
      throw e;
    }
  }
}
