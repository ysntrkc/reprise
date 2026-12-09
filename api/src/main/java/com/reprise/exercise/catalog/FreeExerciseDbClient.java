package com.reprise.exercise.catalog;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

import org.springframework.http.HttpRequest;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse;
import org.springframework.web.client.RestClientException;

import com.reprise.exercise.ExerciseSource;

import lombok.RequiredArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Reads the free-exercise-db feed; wger has its own paged reader.
 *
 * <p>{@code exchange} rather than {@code retrieve}, for two reasons. The body cap below is the
 * first: {@code retrieve} hands back a fully materialised body, so by the time it returns, the
 * allocation this class exists to refuse has already happened. The second is what the configured
 * URL actually answers with — raw.githubusercontent.com serves every raw file as {@code
 * text/plain}, and no default message converter reads a JSON body out of that content type, so
 * extracting through the converters fails with {@code UnknownContentTypeException} against the one
 * URL this client is pointed at. Reading the bytes and handing them to Jackson consults no content
 * type at all.
 *
 * <p>The price is that {@code exchange} applies no default status handling — this class raises the
 * error itself, and names the status while doing it.
 */
@Component
@RequiredArgsConstructor
class FreeExerciseDbClient implements ExerciseCatalogSource {

  /**
   * 16 MiB. The feed is roughly 4 MB, but {@code app.catalog.url} is configurable, so an unbounded
   * read is a heap exhaustion an operator could cause with a typo — a scheduled job pointed at a
   * large file would take the container down rather than log a failed refresh. Four times the
   * feed's present size leaves it room to grow without anybody editing this. Wger pages use the
   * same cap cumulatively through {@link #bounded(InputStream, int)}.
   *
   * <p>Enforced while reading the stream rather than from {@code Content-Length}, which a chunked
   * response omits and any response may lie about.
   */
  static final int MAX_BODY_BYTES = 16 * 1024 * 1024;

  private static final TypeReference<List<CatalogRecord>> FEED = new TypeReference<>() {};

  private final RestClient catalogRestClient;
  private final CatalogProperties properties;
  private final ObjectMapper objectMapper;

  @Override
  public ExerciseSource source() {
    return ExerciseSource.FREE_EXERCISE_DB;
  }

  @Override
  public List<CatalogEntry> fetch() {
    return catalogRestClient
        .get()
        .uri(properties.url())
        .accept(MediaType.APPLICATION_JSON)
        .exchangeForRequiredValue(this::readFeed)
        .stream()
        .map(FreeExerciseDbClient::toEntry)
        .toList();
  }

  static CatalogEntry toEntry(CatalogRecord record) {
    return new CatalogEntry(
        record.id(),
        record.name(),
        record.force(),
        record.level(),
        record.mechanic(),
        record.equipment(),
        record.category(),
        CatalogKinds.fromCategory(record.category()),
        orEmpty(record.primaryMuscles()),
        orEmpty(record.secondaryMuscles()),
        record.instructions(),
        orEmpty(record.images()),
        null,
        null,
        null);
  }

  private static List<String> orEmpty(List<String> values) {
    return values == null ? List.of() : values;
  }

  private List<CatalogRecord> readFeed(HttpRequest request, ConvertibleClientHttpResponse response)
      throws IOException {
    HttpStatusCode status = response.getStatusCode();
    if (!status.is2xxSuccessful()) {
      throw new RestClientException(
          "the exercise catalogue feed at %s answered %s".formatted(properties.url(), status));
    }
    return parse(bounded(response.getBody()));
  }

  /**
   * Reading and parsing are separated so the two failures stay distinguishable, and that separation
   * is the whole point of this method.
   *
   * <p>Under Jackson 2 a parse failure was a {@code JsonProcessingException}, which is an {@code
   * IOException}, and {@code DefaultRestClient} wraps whatever {@code IOException} escapes the
   * response extractor as {@code ResourceAccessException("I/O error on GET request …")}. So a
   * truncated body, a proxy error page or a half-written mirror all arrived at the import job's
   * WARN wearing the words of a network fault, and the operator reading that line would go looking
   * at the connection. Jackson 3's {@code JacksonException} is unchecked and no longer an {@code
   * IOException}, so it would now escape unwrapped instead — a different wrong answer to the same
   * question, and the catch below is still what makes the message right rather than incidental. The
   * cause is kept so a stack trace still holds Jackson's own location.
   *
   * <p>The argument is a {@code byte[]} the caller has already read to completion, so nothing here
   * can fail for an I/O reason: Jackson 3 reports a stream fault as {@code JacksonIOException},
   * which this catch would also take, and there is no stream left to fault.
   */
  private List<CatalogRecord> parse(byte[] body) {
    try {
      return objectMapper.readValue(body, FEED);
    } catch (JacksonException e) {
      throw new RestClientException(
          "the exercise catalogue feed at %s is not valid JSON: %s"
              .formatted(properties.url(), e.getOriginalMessage()),
          e);
    }
  }

  /**
   * Reads one byte past the cap and no further, so an oversized body costs the cap and not the
   * body: {@code readNBytes} allocates as it reads rather than up front.
   */
  static byte[] bounded(InputStream body) throws IOException {
    return bounded(body, MAX_BODY_BYTES);
  }

  static byte[] bounded(InputStream body, int limit) throws IOException {
    if (limit < 0) {
      throw new RestClientException(
          "the exercise catalogue feed is larger than the %d byte cap".formatted(limit));
    }
    byte[] bytes = body.readNBytes(limit + 1);
    if (bytes.length > limit) {
      throw new RestClientException(
          "the exercise catalogue feed is larger than the %d byte cap".formatted(limit));
    }
    return bytes;
  }
}
