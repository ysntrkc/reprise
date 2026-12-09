package com.reprise.exercise.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import com.reprise.exercise.ExerciseKind;
import com.reprise.exercise.ExerciseSource;

import tools.jackson.databind.ObjectMapper;

class WgerClientTest {
  private static final URI FIRST = URI.create("https://wger.test/api/v2/exerciseinfo/?limit=2");
  private static final URI SECOND =
      URI.create("https://wger.test/api/v2/exerciseinfo/?limit=2&offset=2");
  private static final UUID SWING = UUID.fromString("1b020b3a-3732-4c7e-92fd-a0cec90ed69b");
  private static final UUID YOGA = UUID.fromString("8ca01d32-2e86-49a1-a130-b99219432e42");
  private static final UUID COUCH = UUID.fromString("26168c76-5e2a-4321-8755-5ca42bd341ad");

  @Mock private WgerSelection selection;
  private MockRestServiceServer server;
  private RestClient restClient;
  private WgerClient client;

  @BeforeEach
  void bindTheMockServer() {
    MockitoAnnotations.openMocks(this);
    RestClient.Builder builder = RestClient.builder();
    server = MockRestServiceServer.bindTo(builder).build();
    restClient = builder.build();
    client =
        new WgerClient(
            restClient,
            new CatalogProperties(URI.create("https://feed.test/fedb.json"), FIRST, false),
            new ObjectMapper(),
            selection);
    choose(SWING, YOGA, COUCH);
  }

  @Test
  void should_followNextUntilNull_when_theFeedHasSeveralPages() {
    // given
    normalPages();
    // when
    List<CatalogEntry> entries = client.fetch();
    // then
    assertThat(entries)
        .extracting(CatalogEntry::externalId)
        .containsExactly(SWING.toString(), YOGA.toString(), COUCH.toString());
    assertThat(entries.get(1).name()).isEqualTo("Yoga exercise: Cow-cat");
    server.verify();
  }

  @Test
  void should_keepOnlySelectedExercises_when_theFeedCarriesMore() {
    // given
    choose(COUCH);
    normalPages();
    // when / then
    assertThat(client.fetch())
        .extracting(CatalogEntry::externalId)
        .containsExactly(COUCH.toString());
  }

  @Test
  void should_throw_when_nextLeavesTheConfiguredHost() {
    // given
    page(FIRST, fixture(1).replace(SECOND.toString(), "https://evil.test/page"));
    // when / then
    assertThatThrownBy(client::fetch)
        .isInstanceOf(RestClientException.class)
        .hasMessageContaining("origin");
  }

  @Test
  void should_throw_when_nextDowngradesToHttp() {
    // given
    page(
        FIRST,
        fixture(1)
            .replace(SECOND.toString(), "http://wger.test/api/v2/exerciseinfo/?limit=2&offset=2"));
    // when / then
    assertThatThrownBy(client::fetch)
        .isInstanceOf(RestClientException.class)
        .hasMessageContaining("origin");
  }

  @Test
  void should_throw_when_nextChangesThePort() {
    // given
    page(
        FIRST,
        fixture(1)
            .replace(
                SECOND.toString(), "https://wger.test:8443/api/v2/exerciseinfo/?limit=2&offset=2"));
    // when / then
    assertThatThrownBy(client::fetch)
        .isInstanceOf(RestClientException.class)
        .hasMessageContaining("origin");
  }

  @Test
  void should_throw_when_theResultCountDisagreesWithCount() {
    // given
    page(FIRST, fixture(1).replace("\"count\": 3", "\"count\": 5"));
    page(SECOND, fixture(2));
    // when / then
    assertThatThrownBy(client::fetch)
        .isInstanceOf(RestClientException.class)
        .hasMessageContaining("count");
  }

  @Test
  void should_throw_when_aLaterPageFails() {
    // given
    page(FIRST, fixture(1));
    server.expect(requestTo(SECOND)).andRespond(withServerError());
    // when / then
    assertThatThrownBy(client::fetch)
        .isInstanceOf(RestClientException.class)
        .hasMessageContaining("500");
  }

  @Test
  void should_throw_when_thePageCapIsExceeded() {
    // given: each response points back to the first URL
    String self = fixture(1).replace(SECOND.toString(), FIRST.toString());
    for (int i = 0; i < WgerClient.MAX_PAGES; i++) {
      page(FIRST, self);
    }
    // when / then
    assertThatThrownBy(client::fetch)
        .isInstanceOf(RestClientException.class)
        .hasMessageContaining("50");
    server.verify();
  }

  @Test
  void should_throw_when_theFeedExceedsTheTotalSizeCap() {
    // given
    String page1 = fixture(1);
    String page2 = fixture(2);
    int cap = page1.getBytes(StandardCharsets.UTF_8).length + 10;
    page(FIRST, page1);
    page(SECOND, page2);
    WgerPages pages = new WgerPages(restClient, FIRST, new ObjectMapper(), cap);

    // when / then
    assertThatThrownBy(pages::readAll)
        .isInstanceOf(RestClientException.class)
        .hasMessageContaining("total cap");
    server.verify();
  }

  @Test
  void should_throw_when_aPageIsNotJson() {
    // given
    page(FIRST, "not json");
    // when / then
    assertThatThrownBy(client::fetch)
        .isInstanceOf(RestClientException.class)
        .hasMessageContaining("JSON");
  }

  @Test
  void should_omitSelectedEntries_when_theUuidIsAbsentOrIdIsStale() {
    // given
    choose(SWING, YOGA, COUCH, UUID.randomUUID());
    normalPages();
    // when / then
    assertThat(client.fetch())
        .extracting(CatalogEntry::externalId)
        .containsExactly(SWING.toString(), YOGA.toString(), COUCH.toString());
  }

  @Test
  void should_omitTheEntry_when_theSelectedIdIsStale() {
    // given
    Map<UUID, WgerSelection.Entry> chosen = selected(SWING, YOGA, COUCH);
    chosen.put(
        SWING,
        new WgerSelection.Entry(SWING, 999, "Swing", ExerciseKind.STRENGTH, "strength", null));
    when(selection.byUuid()).thenReturn(chosen);
    normalPages();
    // when / then
    assertThat(client.fetch())
        .extracting(CatalogEntry::externalId)
        .containsExactly(YOGA.toString(), COUCH.toString());
  }

  @Test
  void should_omitTheEntry_when_theEnglishLicenceDiffers() {
    // given: replace the only translation licence on Couch Stretch
    page(FIRST, fixture(1));
    page(SECOND, fixture(2).replace("\"license\": 2", "\"license\": 3"));
    // when / then
    assertThat(client.fetch())
        .extracting(CatalogEntry::externalId)
        .containsExactly(SWING.toString(), YOGA.toString());
  }

  @Test
  void should_omitTheEntry_when_theLicenceIdIsUnknown() {
    // given: alter the exercise licence object, leaving translation licence intact
    page(FIRST, fixture(1));
    page(
        SECOND,
        fixture(2)
            .replace("\"id\": 2,\n        \"full_name\"", "\"id\": 99,\n        \"full_name\""));
    // when / then
    assertThat(client.fetch())
        .extracting(CatalogEntry::externalId)
        .containsExactly(SWING.toString(), YOGA.toString());
  }

  @Test
  void should_omitTheEntry_when_noEnglishTranslationExists() {
    // given
    page(FIRST, fixture(1));
    page(SECOND, fixture(2).replace("\"language\": 2", "\"language\": 13"));
    // when / then
    assertThat(client.fetch())
        .extracting(CatalogEntry::externalId)
        .containsExactly(SWING.toString(), YOGA.toString());
  }

  @Test
  void should_refuseTheWholeFeed_when_aSelectedNameIsBlank() {
    // given
    page(FIRST, fixture(1));
    page(SECOND, fixture(2).replace("Couch Stretch", "  "));
    // when / then
    assertThatThrownBy(client::fetch)
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining(COUCH.toString());
  }

  @Test
  void should_refuseTheWholeFeed_when_aSelectedNameExceeds160Characters() {
    // given
    page(FIRST, fixture(1));
    page(SECOND, fixture(2).replace("Couch Stretch", "x".repeat(161)));
    // when / then
    assertThatThrownBy(client::fetch)
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining(COUCH.toString());
  }

  @Test
  void should_saySourceWger_when_asked() {
    // given / when / then
    assertThat(client.source()).isEqualTo(ExerciseSource.WGER);
  }

  private void choose(UUID... uuids) {
    when(selection.byUuid()).thenReturn(selected(uuids));
  }

  private static Map<UUID, WgerSelection.Entry> selected(UUID... uuids) {
    Map<UUID, WgerSelection.Entry> map = new LinkedHashMap<>();
    for (UUID uuid : uuids) {
      int id = uuid.equals(SWING) ? 9 : uuid.equals(YOGA) ? 1244 : 2525;
      map.put(
          uuid,
          new WgerSelection.Entry(uuid, id, "Selected", ExerciseKind.STRENGTH, "strength", null));
    }
    return map;
  }

  private void normalPages() {
    page(FIRST, fixture(1));
    page(SECOND, fixture(2));
  }

  private void page(URI url, String json) {
    server.expect(requestTo(url)).andRespond(withSuccess(json, MediaType.APPLICATION_JSON));
  }

  private static String fixture(int page) {
    try {
      return new ClassPathResource("catalog/wger/page-" + page + ".json")
          .getContentAsString(StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }
}
