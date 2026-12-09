package com.reprise.exercise.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

class HttpExerciseImageFetcherTest {

  private static final byte[] TEN_BYTES = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10};

  @TempDir Path dir;

  private HttpServer server;
  private final List<String> requested = new CopyOnWriteArrayList<>();
  private final CountDownLatch releaseHandlers = new CountDownLatch(1);
  private Path target;

  @BeforeEach
  void startServer() throws IOException {
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    target = dir.resolve("out.part");
  }

  @AfterEach
  void stopServer() {
    releaseHandlers.countDown();
    server.stop(0);
  }

  private int port() {
    return server.getAddress().getPort();
  }

  private HttpExerciseImageFetcher fetcher() {
    return fetcher(Duration.ofSeconds(30));
  }

  private HttpExerciseImageFetcher fetcher(Duration deadline) {
    server.start();
    return new HttpExerciseImageFetcher(
        new ExerciseImageProperties(
            true, URI.create("http://127.0.0.1:" + port() + "/exercises/"), dir, 1024),
        HttpExerciseImageFetcher.newClient(),
        deadline);
  }

  private void answer(String path, int status, String contentType, byte[] body, long length) {
    server.createContext(
        path,
        exchange -> {
          requested.add(exchange.getRequestURI().getPath());
          if (contentType != null) {
            exchange.getResponseHeaders().set("Content-Type", contentType);
          }
          exchange.sendResponseHeaders(status, length);
          if (length != -1 && body != null) {
            try (OutputStream out = exchange.getResponseBody()) {
              out.write(body);
            }
          }
          exchange.close();
        });
  }

  private void redirect(String path, String location) {
    server.createContext(
        path,
        (HttpExchange exchange) -> {
          requested.add(exchange.getRequestURI().getPath());
          if (location != null) {
            exchange.getResponseHeaders().set("Location", location);
          }
          exchange.sendResponseHeaders(302, -1);
          exchange.close();
        });
  }

  @Test
  void should_writeTheBody_when_serverAnswers200Image() throws IOException {
    answer("/exercises/A/0.jpg", 200, "image/jpeg", TEN_BYTES, TEN_BYTES.length);

    long size = fetcher().fetch("A/0.jpg", target);

    assertThat(size).isEqualTo(10);
    assertThat(Files.readAllBytes(target)).isEqualTo(TEN_BYTES);
  }

  @Test
  void should_requestTheNameUnderTheBase_when_fetching() throws IOException {
    answer("/exercises/", 200, "image/jpeg", TEN_BYTES, TEN_BYTES.length);

    fetcher().fetch("Barbell_Squat/0.jpg", target);

    assertThat(requested).containsExactly("/exercises/Barbell_Squat/0.jpg");
  }

  @Test
  void should_skip_when_statusIsNot200() {
    answer("/exercises/A/0.jpg", 404, "text/plain", new byte[0], -1);

    assertThatThrownBy(() -> fetcher().fetch("A/0.jpg", target))
        .isInstanceOf(ImageFetchException.class);
    assertThat(target).doesNotExist();
  }

  @Test
  void should_skip_when_contentTypeIsNotImage() {
    answer("/exercises/A/0.jpg", 200, "text/html", TEN_BYTES, TEN_BYTES.length);

    assertThatThrownBy(() -> fetcher().fetch("A/0.jpg", target))
        .isInstanceOf(ImageFetchException.class);
    assertThat(target).doesNotExist();
  }

  @Test
  void should_skip_when_bodyExceedsTheLimit() {
    // chunked: no Content-Length, so only counting bytes can catch it
    answer("/exercises/A/0.jpg", 200, "image/jpeg", new byte[2000], 0);

    assertThatThrownBy(() -> fetcher().fetch("A/0.jpg", target))
        .isInstanceOf(ImageFetchException.class);
    assertThat(target).doesNotExist();
  }

  @Test
  void should_skip_when_contentLengthExceedsTheLimit() {
    answer("/exercises/A/0.jpg", 200, "image/jpeg", new byte[5000], 5000);

    assertThatThrownBy(() -> fetcher().fetch("A/0.jpg", target))
        .isInstanceOf(ImageFetchException.class)
        .hasMessageContaining("5000");
    assertThat(target).doesNotExist();
  }

  @Test
  void should_followOneRedirect_when_itStaysOnTheHost() throws IOException {
    redirect("/exercises/A/0.jpg", "http://127.0.0.1:" + port() + "/other/A/0.jpg");
    answer("/other/A/0.jpg", 200, "image/jpeg", TEN_BYTES, TEN_BYTES.length);

    long size = fetcher().fetch("A/0.jpg", target);

    assertThat(size).isEqualTo(10);
    assertThat(Files.readAllBytes(target)).isEqualTo(TEN_BYTES);
  }

  @Test
  void should_skip_when_redirectLeavesTheHost() {
    redirect("/exercises/A/0.jpg", "http://localhost:" + port() + "/other/A/0.jpg");
    answer("/other/A/0.jpg", 200, "image/jpeg", TEN_BYTES, TEN_BYTES.length);

    assertThatThrownBy(() -> fetcher().fetch("A/0.jpg", target))
        .isInstanceOf(ImageFetchException.class);
    assertThat(requested).doesNotContain("/other/A/0.jpg");
    assertThat(target).doesNotExist();
  }

  @Test
  void should_skip_when_redirectedTwice() {
    redirect("/exercises/A/0.jpg", "http://127.0.0.1:" + port() + "/other/A/0.jpg");
    redirect("/other/A/0.jpg", "http://127.0.0.1:" + port() + "/third/A/0.jpg");
    answer("/third/A/0.jpg", 200, "image/jpeg", TEN_BYTES, TEN_BYTES.length);

    assertThatThrownBy(() -> fetcher().fetch("A/0.jpg", target))
        .isInstanceOf(ImageFetchException.class);
    assertThat(requested).doesNotContain("/third/A/0.jpg");
  }

  @Test
  void should_skip_when_serverIsUnreachable() {
    HttpExerciseImageFetcher fetcher = fetcher();
    server.stop(0);

    assertThatThrownBy(() -> fetcher.fetch("A/0.jpg", target))
        .isInstanceOf(ImageFetchException.class);
  }

  @Test
  void should_skip_when_connectionDropsMidBody() {
    server.createContext(
        "/exercises/A/0.jpg",
        exchange -> {
          exchange.getResponseHeaders().set("Content-Type", "image/jpeg");
          exchange.sendResponseHeaders(200, 500);
          exchange.getResponseBody().write(new byte[100]);
          exchange.getResponseBody().flush();
          exchange.close();
        });

    assertThatThrownBy(() -> fetcher().fetch("A/0.jpg", target))
        .isInstanceOf(ImageFetchException.class);
    assertThat(target).doesNotExist();
  }

  @Test
  void should_skip_when_bodyStallsPastTheDeadline() {
    server.createContext(
        "/exercises/A/0.jpg",
        exchange -> {
          exchange.getResponseHeaders().set("Content-Type", "image/jpeg");
          exchange.sendResponseHeaders(200, 100);
          exchange.getResponseBody().write(new byte[10]);
          exchange.getResponseBody().flush();
          try {
            releaseHandlers.await();
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
          exchange.close();
        });
    HttpExerciseImageFetcher fetcher = fetcher(Duration.ofMillis(500));

    assertTimeoutPreemptively(
        Duration.ofSeconds(3),
        () ->
            assertThatThrownBy(() -> fetcher.fetch("A/0.jpg", target))
                .isInstanceOf(ImageFetchException.class)
                .hasMessageContaining("timed out"));
    assertThat(target).doesNotExist();
  }

  @Test
  void should_skip_when_locationIsMalformed() {
    redirect("/exercises/A/0.jpg", "http://[bad");

    assertThatThrownBy(() -> fetcher().fetch("A/0.jpg", target))
        .isInstanceOf(ImageFetchException.class);
    assertThat(target).doesNotExist();
  }

  @Test
  void should_followARelativeLocation_when_itStaysOnTheHost() throws IOException {
    redirect("/exercises/A/0.jpg", "/other/A/0.jpg");
    answer("/other/A/0.jpg", 200, "image/jpeg", TEN_BYTES, TEN_BYTES.length);

    long size = fetcher().fetch("A/0.jpg", target);

    assertThat(size).isEqualTo(10);
    assertThat(requested).containsExactly("/exercises/A/0.jpg", "/other/A/0.jpg");
  }

  @Test
  void should_skip_when_redirectHasNoLocation() {
    redirect("/exercises/A/0.jpg", null);

    assertThatThrownBy(() -> fetcher().fetch("A/0.jpg", target))
        .isInstanceOf(ImageFetchException.class);
  }

  @Test
  void should_skip_when_redirectChangesTheScheme() {
    redirect("/exercises/A/0.jpg", "https://127.0.0.1:" + port() + "/other/A/0.jpg");

    assertThatThrownBy(() -> fetcher().fetch("A/0.jpg", target))
        .isInstanceOf(ImageFetchException.class);
    assertThat(requested).containsExactly("/exercises/A/0.jpg");
  }

  @Test
  void should_propagateAnIOException_when_theTargetCannotBeWritten() {
    answer("/exercises/A/0.jpg", 200, "image/jpeg", TEN_BYTES, TEN_BYTES.length);
    Path unwritable = dir.resolve("no-such-directory").resolve("out.part");

    assertThatThrownBy(() -> fetcher().fetch("A/0.jpg", unwritable))
        .isInstanceOf(IOException.class);
  }
}
