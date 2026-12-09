package com.reprise.exercise.catalog;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Locale;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Fetches one image over HTTP, streaming it to disk within the size limit. Redirects are handled
 * here, not by the client: one hop, and only to the base URL's own host (spec §3).
 *
 * <p>The whole fetch, headers and body, shares one deadline. {@code HttpRequest.timeout} stops
 * applying once the response headers arrive, so a body that stalls mid-stream would otherwise block
 * {@code read} forever; a watchdog closes the body at the deadline, which fails the blocked read.
 */
@Component
class HttpExerciseImageFetcher implements ExerciseImageFetcher {

  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
  private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(30);
  private static final int BUFFER = 8192;

  /** One daemon thread that closes stalled bodies; cancelled entries leave the queue at once. */
  private static final ScheduledThreadPoolExecutor WATCHDOG = newWatchdog();

  private final ExerciseImageProperties properties;
  private final HttpClient client;
  private final Duration deadline;

  @Autowired
  HttpExerciseImageFetcher(ExerciseImageProperties properties) {
    this(properties, newClient(), REQUEST_TIMEOUT);
  }

  HttpExerciseImageFetcher(
      ExerciseImageProperties properties, HttpClient client, Duration deadline) {
    this.properties = properties;
    this.client = client;
    this.deadline = deadline;
  }

  private static ScheduledThreadPoolExecutor newWatchdog() {
    ScheduledThreadPoolExecutor executor =
        new ScheduledThreadPoolExecutor(
            1,
            task -> {
              Thread thread = new Thread(task, "exercise-image-watchdog");
              thread.setDaemon(true);
              return thread;
            });
    executor.setRemoveOnCancelPolicy(true);
    return executor;
  }

  static HttpClient newClient() {
    return HttpClient.newBuilder()
        .connectTimeout(CONNECT_TIMEOUT)
        .followRedirects(HttpClient.Redirect.NEVER)
        .build();
  }

  @Override
  public long fetch(String name, Path target) throws IOException {
    long expiry = System.nanoTime() + deadline.toNanos();
    URI uri = properties.baseUrl().resolve(name);
    HttpResponse<InputStream> response = send(uri, expiry);
    if (isRedirect(response.statusCode())) {
      URI next = sameHostLocation(uri, response);
      response = send(next, expiry);
      if (isRedirect(response.statusCode())) {
        closeQuietly(response.body());
        throw new ImageFetchException("more than one redirect for " + name);
      }
    }
    requireImage(name, response);
    return copyWithinLimit(name, response.body(), target, expiry);
  }

  private HttpResponse<InputStream> send(URI uri, long expiry) {
    HttpRequest request = HttpRequest.newBuilder(uri).timeout(remaining(expiry)).GET().build();
    try {
      return client.send(request, HttpResponse.BodyHandlers.ofInputStream());
    } catch (IOException e) {
      throw new ImageFetchException("request failed for " + uri + ": " + e, e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new ImageFetchException("interrupted fetching " + uri, e);
    }
  }

  /** Time left before {@code expiry}, never zero: {@code HttpRequest.timeout} must be positive. */
  private static Duration remaining(long expiry) {
    return Duration.ofNanos(Math.max(1, expiry - System.nanoTime()));
  }

  private static boolean isRedirect(int status) {
    return status >= 300 && status < 400;
  }

  /** The redirect target, provided it names the same scheme and host as the request. */
  private static URI sameHostLocation(URI from, HttpResponse<InputStream> response) {
    String location = response.headers().firstValue("Location").orElse(null);
    closeQuietly(response.body());
    URI next = resolveLocation(from, location);
    if (next == null) {
      throw new ImageFetchException("redirect without a Location for " + from);
    }
    if (!Objects.equals(from.getScheme(), next.getScheme())
        || from.getHost() == null
        || !from.getHost().equals(next.getHost())) {
      throw new ImageFetchException("redirect for " + from + " leaves the host");
    }
    return next;
  }

  private static URI resolveLocation(URI from, String location) {
    if (location == null) {
      return null;
    }
    try {
      return from.resolve(location);
    } catch (IllegalArgumentException e) {
      throw new ImageFetchException("redirect for " + from + " has a malformed Location", e);
    }
  }

  private void requireImage(String name, HttpResponse<InputStream> response) {
    String problem = problemWith(response);
    if (problem != null) {
      closeQuietly(response.body());
      throw new ImageFetchException(problem + " for " + name);
    }
  }

  private String problemWith(HttpResponse<InputStream> response) {
    if (response.statusCode() != 200) {
      return "status " + response.statusCode();
    }
    String type = response.headers().firstValue("Content-Type").orElse("");
    if (!type.toLowerCase(Locale.ROOT).startsWith("image/")) {
      return "content type '" + type + "'";
    }
    OptionalLong length = response.headers().firstValueAsLong("Content-Length");
    if (length.isPresent() && length.getAsLong() > properties.maxFileBytes()) {
      return "Content-Length " + length.getAsLong() + " over the limit";
    }
    return null;
  }

  /**
   * Streams the body to {@code target} before {@code expiry}. A failure reading it, including the
   * watchdog closing a stalled one, is remote and becomes {@link ImageFetchException}; a failure
   * writing it is local and propagates.
   */
  private long copyWithinLimit(String name, InputStream body, Path target, long expiry)
      throws IOException {
    AtomicBoolean timedOut = new AtomicBoolean();
    ScheduledFuture<?> watchdog =
        WATCHDOG.schedule(
            () -> {
              timedOut.set(true);
              closeQuietly(body);
            },
            remaining(expiry).toNanos(),
            TimeUnit.NANOSECONDS);
    try {
      return copy(name, body, target, timedOut);
    } catch (ImageFetchException e) {
      Files.deleteIfExists(target);
      throw e;
    } finally {
      watchdog.cancel(false);
    }
  }

  private long copy(String name, InputStream body, Path target, AtomicBoolean timedOut)
      throws IOException {
    long total = 0;
    byte[] buffer = new byte[BUFFER];
    try (InputStream in = body;
        OutputStream out = Files.newOutputStream(target)) {
      int read;
      while ((read = readChunk(name, in, buffer, timedOut)) != -1) {
        total += read;
        if (total > properties.maxFileBytes()) {
          throw new ImageFetchException("body of " + name + " over the limit");
        }
        out.write(buffer, 0, read);
      }
    }
    // A closed stream may read as a clean end rather than an error, so a timeout is checked here
    // too.
    if (timedOut.get()) {
      throw new ImageFetchException("fetching " + name + " timed out");
    }
    return total;
  }

  private static int readChunk(String name, InputStream in, byte[] buffer, AtomicBoolean timedOut) {
    try {
      int read = in.read(buffer);
      if (timedOut.get()) {
        throw new ImageFetchException("fetching " + name + " timed out");
      }
      return read;
    } catch (IOException e) {
      String why = timedOut.get() ? "timed out" : "failed: " + e;
      throw new ImageFetchException("reading " + name + " " + why, e);
    }
  }

  private static void closeQuietly(InputStream body) {
    try {
      body.close();
    } catch (IOException e) {
      // nothing to recover: the body is being abandoned anyway
    }
  }
}
