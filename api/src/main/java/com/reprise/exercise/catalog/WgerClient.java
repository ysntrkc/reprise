package com.reprise.exercise.catalog;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.reprise.exercise.ExerciseSource;

import lombok.RequiredArgsConstructor;
import tools.jackson.databind.ObjectMapper;

/**
 * Fetches wger's entire exerciseinfo feed before selecting entries (spec §5.1 and §5.4).
 *
 * <p>A later page failure must throw before the importer writes or retires anything. Missing or
 * stale curated entries are omitted with one WARN because upstream content can change; an invalid
 * selected name refuses the whole run because it is a curation defect that cannot be written. The
 * page reader confines pagination to the configured origin (scheme, host and port) so upstream
 * cannot move our client elsewhere, or onto plain HTTP, through {@code next}.
 */
@Component
@RequiredArgsConstructor
class WgerClient implements ExerciseCatalogSource {
  static final int ENGLISH = 2;
  static final int MAX_PAGES = 50;
  private static final Logger LOG = LoggerFactory.getLogger(WgerClient.class);

  private final RestClient catalogRestClient;
  private final CatalogProperties properties;
  private final ObjectMapper objectMapper;
  private final WgerSelection selection;

  @Override
  public ExerciseSource source() {
    return ExerciseSource.WGER;
  }

  @Override
  public List<CatalogEntry> fetch() {
    List<WgerFeed.Exercise> all =
        new WgerPages(catalogRestClient, properties.wgerUrl(), objectMapper).readAll();
    Map<UUID, WgerFeed.Exercise> byUuid = index(all);
    List<CatalogEntry> entries = new ArrayList<>();
    List<String> omitted = new ArrayList<>();
    for (WgerSelection.Entry selected : selection.byUuid().values()) {
      usable(byUuid.get(selected.uuid()), selected, omitted)
          .ifPresent(
              translation ->
                  entries.add(
                      WgerMapping.toEntry(byUuid.get(selected.uuid()), translation, selected)));
    }
    requireWritableNames(entries);
    if (!omitted.isEmpty()) {
      LOG.warn("wger selection entries left out of this import: {}", omitted);
    }
    return entries;
  }

  private static Map<UUID, WgerFeed.Exercise> index(List<WgerFeed.Exercise> all) {
    Map<UUID, WgerFeed.Exercise> byUuid = new HashMap<>();
    for (WgerFeed.Exercise exercise : all) {
      if (exercise == null || exercise.uuid() == null) {
        throw new IllegalStateException("wger feed contains an exercise without a uuid");
      }
      if (byUuid.putIfAbsent(exercise.uuid(), exercise) != null) {
        throw new IllegalStateException("wger feed repeats uuid " + exercise.uuid());
      }
    }
    return byUuid;
  }

  private static Optional<WgerFeed.Translation> usable(
      WgerFeed.Exercise exercise, WgerSelection.Entry selected, List<String> omitted) {
    if (exercise == null) {
      return omit(selected, "absent from feed", omitted);
    }
    if (exercise.id() != selected.wgerId()) {
      return omit(selected, "id differs from selection", omitted);
    }
    Optional<WgerFeed.Translation> english =
        exercise.translations() == null
            ? Optional.empty()
            : exercise.translations().stream()
                .filter(t -> t != null && t.language() == ENGLISH)
                .findFirst();
    if (english.isEmpty()) {
      return omit(selected, "no English translation", omitted);
    }
    if (exercise.license() == null || WgerMapping.licenseCode(exercise.license().id()).isEmpty()) {
      return omit(selected, "unknown licence", omitted);
    }
    if (english.get().license() != exercise.license().id()) {
      return omit(selected, "translation licence differs", omitted);
    }
    return english;
  }

  private static Optional<WgerFeed.Translation> omit(
      WgerSelection.Entry selected, String reason, List<String> omitted) {
    omitted.add(selected.uuid() + " (" + reason + ")");
    return Optional.empty();
  }

  private static void requireWritableNames(List<CatalogEntry> entries) {
    List<String> invalid =
        entries.stream()
            .filter(entry -> entry.name().isBlank() || entry.name().length() > 160)
            .map(CatalogEntry::externalId)
            .toList();
    if (!invalid.isEmpty()) {
      throw new IllegalStateException(
          "wger selected names are blank or longer than 160: " + invalid);
    }
  }
}
