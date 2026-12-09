package com.reprise.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class HttpClientMetadataFetcherTest {

  private static final int MAX = 65_536;
  private static final String DOC =
      "{\"client_id\":\"%s\",\"redirect_uris\":[\"https://a.example/cb\"],"
          + "\"token_endpoint_auth_method\":\"none\",\"response_types\":[\"code\"],\"extra\":1}";

  private HttpServer server;
  private String url;
  private HttpClientMetadataFetcher fetcher;

  @BeforeEach
  void setUp() throws IOException {
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.start();
    url = "http://127.0.0.1:" + server.getAddress().getPort() + "/client.json";
    ObjectMapper mapper = JsonMapper.builder().build();
    fetcher =
        new HttpClientMetadataFetcher(
            HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(1))
                .build(),
            Duration.ofMillis(500),
            MAX,
            false,
            mapper);
  }

  @AfterEach
  void tearDown() {
    server.stop(0);
  }

  private void respond(int status, String contentType, byte[] body) {
    server.createContext(
        "/client.json",
        ex -> {
          if (contentType != null) {
            ex.getResponseHeaders().add("Content-Type", contentType);
          }
          send(ex, status, body);
        });
  }

  private static void send(HttpExchange ex, int status, byte[] body) throws IOException {
    ex.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
    if (body.length > 0) {
      ex.getResponseBody().write(body);
    }
    ex.close();
  }

  @Test
  void should_parseDocument_when_200Json() {
    // Given
    respond(
        200,
        "application/json; charset=utf-8",
        DOC.formatted(url).getBytes(StandardCharsets.UTF_8));

    // When
    ClientDocument doc = fetcher.fetch(url);

    // Then
    assertThat(doc.clientId()).isEqualTo(url);
    assertThat(doc.redirectUris()).containsExactly("https://a.example/cb");
    assertThat(doc.tokenEndpointAuthMethod()).isEqualTo("none");
    assertThat(doc.responseTypes()).containsExactly("code");
  }

  @Test
  void should_refuse_when_redirected() {
    // Given
    server.createContext(
        "/client.json",
        ex -> {
          ex.getResponseHeaders().add("Location", "http://127.0.0.1:1/elsewhere");
          send(ex, 302, new byte[0]);
        });

    // When / Then
    assertThatThrownBy(() -> fetcher.fetch(url)).isInstanceOf(UntrustedClientException.class);
  }

  @Test
  void should_refuse_when_bodyExceedsLimit() {
    // Given
    byte[] big = new byte[MAX + 1];
    java.util.Arrays.fill(big, (byte) ' ');
    respond(200, "application/json", big);

    // When / Then
    assertThatThrownBy(() -> fetcher.fetch(url)).isInstanceOf(UntrustedClientException.class);
  }

  @Test
  void should_refuse_when_contentTypeNotJson() {
    // Given
    respond(200, "text/html", DOC.formatted(url).getBytes(StandardCharsets.UTF_8));

    // When / Then
    assertThatThrownBy(() -> fetcher.fetch(url)).isInstanceOf(UntrustedClientException.class);
  }

  @Test
  void should_refuse_when_slow() {
    // Given
    server.createContext(
        "/client.json",
        ex -> {
          try {
            Thread.sleep(2000);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
          ex.getResponseHeaders().add("Content-Type", "application/json");
          try {
            send(ex, 200, DOC.formatted(url).getBytes(StandardCharsets.UTF_8));
          } catch (IOException ignored) {
            // the client has already gone away
          }
        });

    // When / Then
    assertThatThrownBy(() -> fetcher.fetch(url)).isInstanceOf(UntrustedClientException.class);
  }

  @Test
  void should_refuse_when_malformedJson() {
    // Given
    respond(200, "application/json", "{not json".getBytes(StandardCharsets.UTF_8));

    // When / Then
    assertThatThrownBy(() -> fetcher.fetch(url)).isInstanceOf(UntrustedClientException.class);
  }

  @Test
  void should_refuse_when_status404() {
    // Given
    respond(404, "application/json", "{}".getBytes(StandardCharsets.UTF_8));

    // When / Then
    assertThatThrownBy(() -> fetcher.fetch(url)).isInstanceOf(UntrustedClientException.class);
  }

  @Test
  @Timeout(value = 5)
  void should_refuseWithinTotalTimeout_when_bodyStallsAfterHeaders() {
    // Given
    server.createContext(
        "/client.json",
        ex -> {
          try {
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, 0);
            ex.getResponseBody().flush();
            Thread.sleep(2000);
            ex.getResponseBody().write(DOC.formatted(url).getBytes(StandardCharsets.UTF_8));
          } catch (IOException | InterruptedException ignored) {
            // the client has already gone away
          } finally {
            ex.close();
          }
        });

    // When
    long start = System.nanoTime();

    // Then
    assertThatThrownBy(() -> fetcher.fetch(url)).isInstanceOf(UntrustedClientException.class);
    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(1));
  }

  @Test
  void should_refuseWithoutSending_when_urlIsNotHttps() {
    // Given
    HttpClientMetadataFetcher strict =
        new HttpClientMetadataFetcher(
            HttpClient.newHttpClient(),
            Duration.ofMillis(500),
            MAX,
            true,
            JsonMapper.builder().build());
    respond(200, "application/json", DOC.formatted(url).getBytes(StandardCharsets.UTF_8));

    // When / Then
    assertThatThrownBy(() -> strict.fetch(url)).isInstanceOf(UntrustedClientException.class);
  }
}
