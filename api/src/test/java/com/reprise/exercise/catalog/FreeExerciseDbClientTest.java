package com.reprise.exercise.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import tools.jackson.databind.ObjectMapper;

/**
 * This client gets a mocked server, never GitHub; wger's paged client has its own server tests.
 *
 * <p>{@link MockRestServiceServer} rather than MockWebServer: it comes with {@code spring-test},
 * which is already on the test classpath, so no dependency is added for it. It intercepts at the
 * {@code ClientHttpRequestFactory}, which is exactly why the response cap this class asserts lives
 * in {@code fetch()} and not in the request factory {@code CatalogConfig} supplies — a cap wired
 * into the factory would be replaced by the mock and could never be tested here.
 */
class FreeExerciseDbClientTest {

  private static final URI FEED_URL = URI.create("https://feed.test/exercises.json");

  private MockRestServiceServer server;
  private FreeExerciseDbClient client;

  @BeforeEach
  void bindTheClientToAMockedServer() {
    RestClient.Builder builder = RestClient.builder();
    server = MockRestServiceServer.bindTo(builder).build();
    client =
        new FreeExerciseDbClient(
            builder.build(),
            new CatalogProperties(
                FEED_URL, URI.create("https://wger.test/api/v2/exerciseinfo/?limit=2"), false),
            new ObjectMapper());
  }

  @Test
  void should_parseEveryField_when_theFeedIsWellFormed() {
    // given
    server
        .expect(requestTo(FEED_URL))
        .andExpect(method(HttpMethod.GET))
        .andRespond(withSuccess(sampleJson(), MediaType.APPLICATION_JSON));

    // when
    List<CatalogEntry> records = client.fetch();

    // then
    assertThat(records).hasSize(2);
    CatalogEntry row = records.getFirst();
    assertThat(row.externalId()).isEqualTo("Seated_Cable_Rows");
    assertThat(row.name()).isEqualTo("Seated Cable Rows");
    assertThat(row.force()).isEqualTo("pull");
    assertThat(row.level()).isEqualTo("beginner");
    assertThat(row.mechanic()).isEqualTo("compound");
    assertThat(row.equipment()).isEqualTo("cable");
    assertThat(row.category()).isEqualTo("strength");
    assertThat(row.primaryMuscles()).containsExactly("middle back");
    assertThat(row.secondaryMuscles()).containsExactly("biceps", "lats");
    assertThat(row.instructions())
        .containsExactly("Sit down on the machine.", "Pull the handle to your torso.");
    assertThat(row.imagePaths())
        .containsExactly("Seated_Cable_Rows/0.jpg", "Seated_Cable_Rows/1.jpg");
    assertThat(records.get(1).externalId()).isEqualTo("Barbell_Squat");
    server.verify();
  }

  @Test
  void should_preserveFieldsAndLeaveLicenceNull_when_mappingAFreeExerciseDbRecord() {
    // given
    CatalogRecord record =
        new CatalogRecord(
            "stretch",
            "Stretch",
            "push",
            "beginner",
            "isolation",
            "body only",
            "stretching",
            null,
            null,
            List.of("Hold."),
            null);

    // when
    CatalogEntry entry = FreeExerciseDbClient.toEntry(record);

    // then
    assertThat(entry.externalId()).isEqualTo("stretch");
    assertThat(entry.force()).isEqualTo("push");
    assertThat(entry.level()).isEqualTo("beginner");
    assertThat(entry.mechanic()).isEqualTo("isolation");
    assertThat(entry.equipment()).isEqualTo("body only");
    assertThat(entry.category()).isEqualTo("stretching");
    assertThat(entry.kind()).isEqualTo(com.reprise.exercise.ExerciseKind.HOLD);
    assertThat(entry.primaryMuscles()).isEmpty();
    assertThat(entry.secondaryMuscles()).isEmpty();
    assertThat(entry.instructions()).containsExactly("Hold.");
    assertThat(entry.imagePaths()).isEmpty();
    assertThat(entry.licenseCode()).isNull();
    assertThat(entry.licenseAuthor()).isNull();
    assertThat(entry.sourceUrl()).isNull();
  }

  @Test
  void should_parseTheFeed_when_itIsServedAsTextPlain() {
    // given: what the configured URL actually answers with. raw.githubusercontent.com serves every
    // raw file as text/plain (it sends X-Content-Type-Options: nosniff with it, deliberately, so
    // nothing renders a repository's HTML), and no default message converter reads JSON out of
    // that content type — so a body extracted through the converters would fail against the one
    // URL this client exists to fetch, while passing every test that stages application/json.
    server.expect(requestTo(FEED_URL)).andRespond(withSuccess(sampleJson(), MediaType.TEXT_PLAIN));

    // when
    List<CatalogEntry> records = client.fetch();

    // then
    assertThat(records).hasSize(2);
    assertThat(records.getFirst().externalId()).isEqualTo("Seated_Cable_Rows");
  }

  @Test
  void should_keepReading_when_theFeedCarriesAPropertyThisRecordDoesNotKnow() {
    // given: the upstream shape is somebody else's decision, so a field added there must not be
    // an outage here. This mapper is a bare ObjectMapper, which fails on an unknown property
    // unless the record says otherwise — so the annotation is what this asserts.
    String json =
        """
        [{"id":"Barbell_Squat","name":"Barbell Squat","tempo":"3010","category":"strength"}]
        """;
    server.expect(requestTo(FEED_URL)).andRespond(withSuccess(json, MediaType.APPLICATION_JSON));

    // when
    List<CatalogEntry> records = client.fetch();

    // then
    assertThat(records).hasSize(1);
    assertThat(records.getFirst().externalId()).isEqualTo("Barbell_Squat");
  }

  @Test
  void should_throw_when_theFeedIsUnavailable() {
    // given: the import job turns this into a WARN and leaves the catalogue serving
    server.expect(requestTo(FEED_URL)).andRespond(withServerError());

    // when / then: the status has to be named, or the caller cannot tell a refusal from a body
    // it failed to read
    assertThatThrownBy(() -> client.fetch())
        .isInstanceOf(RestClientException.class)
        .hasMessageContaining("500");
  }

  @Test
  void should_nameTheFeedAsMalformed_when_theBodyIsNotJson() {
    // given: a truncated body — what a half-written mirror, a proxy error page or a connection
    // cut mid-transfer arrives as. Jackson's failure is a JsonProcessingException, which is an
    // IOException, which DefaultRestClient wraps as ResourceAccessException("I/O error on GET
    // request …"). The import job logs that message and nothing else, so an operator reading the
    // WARN would hunt a network fault while the feed itself is the thing that is broken.
    server
        .expect(requestTo(FEED_URL))
        .andRespond(withSuccess("[{\"id\":\"Barbell_Squat\",", MediaType.APPLICATION_JSON));

    // when / then: the two causes have to be distinguishable in one line of log, so the message
    // has to say which one this is — and must not still say the other
    assertThatThrownBy(() -> client.fetch())
        .isInstanceOf(RestClientException.class)
        .hasMessageContaining(FEED_URL.toString())
        .hasMessageContaining("is not valid JSON")
        .hasMessageNotContaining("I/O error");
  }

  @Test
  void should_throw_when_theBodyIsLargerThanTheCap() {
    // given: valid JSON that would parse perfectly well, and only its size is wrong — the URL is
    // configurable, so an unbounded read is a heap exhaustion a typo could cause
    server
        .expect(requestTo(FEED_URL))
        .andRespond(withSuccess(oversizedFeed(), MediaType.APPLICATION_JSON));

    // when / then
    assertThatThrownBy(() -> client.fetch())
        .isInstanceOf(RestClientException.class)
        .hasMessageContaining(String.valueOf(FreeExerciseDbClient.MAX_BODY_BYTES));
  }

  /** A well-formed array of records whose encoded size is one entry past the cap. */
  private static byte[] oversizedFeed() {
    byte[] entry =
        "{\"id\":\"Barbell_Squat\",\"name\":\"Barbell Squat\",\"category\":\"strength\"}"
            .getBytes(StandardCharsets.UTF_8);
    ByteArrayOutputStream feed =
        new ByteArrayOutputStream(FreeExerciseDbClient.MAX_BODY_BYTES + entry.length + 2);
    feed.write('[');
    while (feed.size() <= FreeExerciseDbClient.MAX_BODY_BYTES) {
      if (feed.size() > 1) {
        feed.write(',');
      }
      feed.writeBytes(entry);
    }
    feed.write(']');
    return feed.toByteArray();
  }

  private static String sampleJson() {
    try (InputStream json =
        FreeExerciseDbClientTest.class.getResourceAsStream(
            "/catalog/free-exercise-db-sample.json")) {
      return new String(json.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException("the sample feed is missing from the test classpath", e);
    }
  }
}
