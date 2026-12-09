package com.reprise.oauth;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import tools.jackson.databind.ObjectMapper;

/**
 * Fetches a client metadata document over HTTPS with no redirects, a short deadline and a size cap,
 * so a hostile or broken host cannot hold a request thread or exhaust memory.
 */
@Component
class HttpClientMetadataFetcher implements ClientMetadataFetcher {

  private static final Logger LOG = LoggerFactory.getLogger(HttpClientMetadataFetcher.class);
  private static final String UNREADABLE = "The assistant's client document could not be read";

  private final HttpClient client;
  private final Duration totalTimeout;
  private final int maxBytes;
  private final ObjectMapper mapper;
  private final boolean requireHttps;

  @Autowired
  HttpClientMetadataFetcher(ObjectMapper mapper) {
    this(
        HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofSeconds(3))
            .build(),
        Duration.ofSeconds(5),
        65_536,
        true,
        mapper);
  }

  HttpClientMetadataFetcher(
      HttpClient client,
      Duration totalTimeout,
      int maxBytes,
      boolean requireHttps,
      ObjectMapper mapper) {
    this.requireHttps = requireHttps;
    this.client = client;
    this.totalTimeout = totalTimeout;
    this.maxBytes = maxBytes;
    this.mapper = mapper;
  }

  @Override
  public ClientDocument fetch(String clientIdUrl) {
    CompletableFuture<HttpResponse<byte[]>> future = null;
    try {
      URI uri = URI.create(clientIdUrl);
      if (requireHttps && !"https".equals(uri.getScheme())) {
        throw new IOException("client document URL is not https");
      }
      HttpRequest request =
          HttpRequest.newBuilder(uri)
              .timeout(totalTimeout)
              .header("Accept", "application/json")
              .GET()
              .build();
      future = client.sendAsync(request, this::bodyHandler);
      HttpResponse<byte[]> response = future.get(totalTimeout.toMillis(), TimeUnit.MILLISECONDS);
      requireJson200(response.statusCode(), response.headers());
      return mapper.readValue(response.body(), ClientDocument.class);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw failed(clientIdUrl, cancel(future, e));
    } catch (TimeoutException | ExecutionException | IOException | RuntimeException e) {
      throw failed(clientIdUrl, cancel(future, e));
    }
  }

  private static Exception cancel(CompletableFuture<?> future, Exception cause) {
    if (future != null) {
      future.cancel(true);
    }
    return cause;
  }

  /** Reads the body only for a 200 JSON response, and never more than {@code maxBytes}. */
  private HttpResponse.BodySubscriber<byte[]> bodyHandler(HttpResponse.ResponseInfo info) {
    try {
      requireJson200(info.statusCode(), info.headers());
    } catch (IOException e) {
      return HttpResponse.BodySubscribers.replacing(new byte[0]);
    }
    return HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofByteArray(), maxBytes)
        .apply(info);
  }

  private static void requireJson200(int status, HttpHeaders headers) throws IOException {
    if (status != 200) {
      throw new IOException("status " + status);
    }
    String type = headers.firstValue("Content-Type").orElse("");
    String mediaType = type.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
    if (!"application/json".equals(mediaType)) {
      throw new IOException("content type " + mediaType);
    }
  }

  private static UntrustedClientException failed(String url, Exception cause) {
    LOG.warn("Client metadata fetch failed for {}", url, cause);
    return new UntrustedClientException(UNREADABLE);
  }
}
