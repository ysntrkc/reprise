package com.reprise.exercise.catalog;

import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;

import org.springframework.http.HttpRequest;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse;
import org.springframework.web.client.RestClientException;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Reads the entire paged feed before the importer can write or retire a catalogue row.
 *
 * <p>Pagination is confined to the configured origin (scheme, host, port) because a downgraded link
 * would let the network rewrite catalogue text every user syncs.
 *
 * <p>The size cap applies cumulatively across all pages rather than per page. All parsed pages are
 * retained in memory until the whole feed is fetched and the count check passes; capping pages
 * individually would allow 50 pages of up to 16 MiB each (~800 MiB), which would exhaust the
 * container heap (production gives the API container 448 MiB).
 */
final class WgerPages {
  private final RestClient client;
  private final URI configuredUrl;
  private final ObjectMapper mapper;
  private final int maxTotalBytes;
  private int readSoFar;

  WgerPages(RestClient client, URI configuredUrl, ObjectMapper mapper) {
    this(client, configuredUrl, mapper, FreeExerciseDbClient.MAX_BODY_BYTES);
  }

  WgerPages(RestClient client, URI configuredUrl, ObjectMapper mapper, int maxTotalBytes) {
    this.client = client;
    this.configuredUrl = configuredUrl;
    this.mapper = mapper;
    this.maxTotalBytes = maxTotalBytes;
  }

  List<WgerFeed.Exercise> readAll() {
    readSoFar = 0;
    List<WgerFeed.Exercise> all = new ArrayList<>();
    URI next = configuredUrl;
    int expected = -1;
    for (int pageNumber = 0; next != null; pageNumber++) {
      if (pageNumber == WgerClient.MAX_PAGES) {
        throw new RestClientException("wger feed exceeds 50 pages");
      }
      WgerFeed.Page page = read(next);
      if (page.results() == null || page.count() < 0) {
        throw new RestClientException("wger page has no results or invalid count");
      }
      if (expected < 0) {
        expected = page.count();
      }
      all.addAll(page.results());
      next = page.next();
      if (next != null && !sameOrigin(configuredUrl, next)) {
        throw new RestClientException("wger next URL leaves the configured origin: " + next);
      }
    }
    if (all.size() != expected) {
      throw new RestClientException(
          "wger result count %d disagrees with first page count %d"
              .formatted(all.size(), expected));
    }
    return all;
  }

  /**
   * Confines pagination to the configured origin (scheme, host, port) because a downgraded link
   * would let the network rewrite catalogue text every user syncs.
   */
  private static boolean sameOrigin(URI a, URI b) {
    if (a == null || b == null) {
      return false;
    }
    if (a.getScheme() == null || !a.getScheme().equalsIgnoreCase(b.getScheme())) {
      return false;
    }
    if (a.getHost() == null || !a.getHost().equalsIgnoreCase(b.getHost())) {
      return false;
    }
    return effectivePort(a) == effectivePort(b);
  }

  private static int effectivePort(URI uri) {
    int port = uri.getPort();
    if (port != -1) {
      return port;
    }
    if ("https".equalsIgnoreCase(uri.getScheme())) {
      return 443;
    }
    if ("http".equalsIgnoreCase(uri.getScheme())) {
      return 80;
    }
    return -1;
  }

  private WgerFeed.Page read(URI url) {
    return client
        .get()
        .uri(url)
        .accept(MediaType.APPLICATION_JSON)
        .exchangeForRequiredValue((request, response) -> parse(url, request, response));
  }

  private WgerFeed.Page parse(URI url, HttpRequest request, ConvertibleClientHttpResponse response)
      throws IOException {
    HttpStatusCode status = response.getStatusCode();
    if (!status.is2xxSuccessful()) {
      throw new RestClientException("wger feed at %s answered %s".formatted(url, status));
    }
    if (readSoFar >= maxTotalBytes) {
      throw new RestClientException(
          "wger feed exceeded the %d byte total cap".formatted(maxTotalBytes));
    }
    byte[] body;
    try {
      body = FreeExerciseDbClient.bounded(response.getBody(), maxTotalBytes - readSoFar);
    } catch (RestClientException e) {
      throw new RestClientException(
          "wger feed exceeded the %d byte total cap".formatted(maxTotalBytes), e);
    }
    readSoFar += body.length;
    try {
      WgerFeed.Page page = mapper.readValue(body, WgerFeed.Page.class);
      if (page == null) {
        throw new RestClientException("wger page is null at " + url);
      }
      return page;
    } catch (JacksonException e) {
      throw new RestClientException(
          "wger page at %s is not valid JSON: %s".formatted(url, e.getOriginalMessage()), e);
    }
  }
}
