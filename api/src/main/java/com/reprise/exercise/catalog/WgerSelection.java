package com.reprise.exercise.catalog;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import com.reprise.exercise.ExerciseKind;

import lombok.RequiredArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Loads and validates the curated selection of wger exercises (spec §2.1).
 *
 * <p>A committed selection file rather than a runtime rule because wger's feed quality means a rule
 * would import junk, and a rule's output cannot be reviewed before it ships. The {@code name}
 * attribute in the selection is for human reviewers only; the imported name always comes from the
 * feed's English translation.
 */
@Component
@RequiredArgsConstructor
class WgerSelection {

  private static final String SELECTION_RESOURCE = "catalog/wger-selection.json";
  private static final TypeReference<List<Entry>> ENTRY_LIST = new TypeReference<>() {};

  static final Set<String> CATEGORIES =
      Set.of(
          "strength",
          "stretching",
          "plyometrics",
          "powerlifting",
          "olympic weightlifting",
          "strongman",
          "cardio");

  static final Set<String> EQUIPMENT =
      Set.of(
          "bands",
          "barbell",
          "body only",
          "cable",
          "dumbbell",
          "e-z curl bar",
          "exercise ball",
          "foam roll",
          "kettlebells",
          "machine",
          "medicine ball",
          "other");

  private final ObjectMapper objectMapper;

  private Map<UUID, Entry> cache;

  /**
   * One entry in {@code catalog/wger-selection.json}.
   *
   * @param uuid wger's exercise UUID; becomes the catalogue row's {@code external_id}
   * @param wgerId wger's numeric id; cross-checked against the feed and documentation for reviewers
   * @param name English name at curation time; for reviewers only, imported name comes from feed
   * @param kind measure kind ({@code STRENGTH}, {@code CARDIO}, or {@code HOLD})
   * @param category free-exercise-db category vocabulary
   * @param equipment optional override in free-exercise-db equipment vocabulary, or null
   */
  public record Entry(
      UUID uuid, int wgerId, String name, ExerciseKind kind, String category, String equipment) {}

  synchronized Map<UUID, Entry> byUuid() {
    if (cache != null) {
      return cache;
    }
    byte[] json;
    try {
      json = new ClassPathResource(SELECTION_RESOURCE).getContentAsByteArray();
    } catch (IOException e) {
      throw new IllegalStateException(
          "failed to read " + SELECTION_RESOURCE + " from classpath", e);
    }
    List<Entry> entries = parse(json, objectMapper);
    Map<UUID, Entry> map = new LinkedHashMap<>();
    for (Entry entry : entries) {
      map.put(entry.uuid(), entry);
    }
    cache = Collections.unmodifiableMap(map);
    return cache;
  }

  static List<Entry> parse(byte[] json, ObjectMapper mapper) {
    if (json == null) {
      throw new IllegalStateException("wger-selection.json is invalid: json is null");
    }
    List<Entry> entries;
    try {
      entries = mapper.readValue(json, ENTRY_LIST);
    } catch (JacksonException e) {
      throw new IllegalStateException("wger-selection.json is invalid: " + e.getMessage(), e);
    }
    if (entries == null) {
      throw new IllegalStateException("wger-selection.json is invalid: content is null");
    }
    List<String> violations = validateAll(entries);
    if (!violations.isEmpty()) {
      throw new IllegalStateException("wger-selection.json is invalid: " + violations);
    }
    return List.copyOf(entries);
  }

  private static List<String> validateAll(List<Entry> entries) {
    List<String> violations = new ArrayList<>();
    Set<UUID> seenUuids = new HashSet<>();
    Set<Integer> seenWgerIds = new HashSet<>();
    for (int i = 0; i < entries.size(); i++) {
      validateEntry(i, entries.get(i), violations, seenUuids, seenWgerIds);
    }
    return violations;
  }

  private static void validateEntry(
      int index,
      Entry entry,
      List<String> violations,
      Set<UUID> seenUuids,
      Set<Integer> seenWgerIds) {
    if (entry == null) {
      violations.add("entry " + index + " is null");
      return;
    }
    validateIdentity(index, entry, violations, seenUuids, seenWgerIds);
    validateProperties(index, entry, violations);
  }

  private static void validateIdentity(
      int index,
      Entry entry,
      List<String> violations,
      Set<UUID> seenUuids,
      Set<Integer> seenWgerIds) {
    if (entry.uuid() == null) {
      violations.add("entry " + index + ": uuid is null");
    } else if (!seenUuids.add(entry.uuid())) {
      violations.add("entry " + index + ": duplicate uuid " + entry.uuid());
    }
    if (entry.wgerId() <= 0) {
      violations.add("entry " + index + ": wgerId must be positive but was " + entry.wgerId());
    } else if (!seenWgerIds.add(entry.wgerId())) {
      violations.add("entry " + index + ": duplicate wgerId " + entry.wgerId());
    }
  }

  private static void validateProperties(int index, Entry entry, List<String> violations) {
    if (entry.name() == null || entry.name().isBlank()) {
      violations.add("entry " + index + ": name is null or blank");
    }
    if (entry.kind() == null) {
      violations.add("entry " + index + ": kind is null");
    }
    validateCategoryAndEquipment(index, entry, violations);
  }

  private static void validateCategoryAndEquipment(
      int index, Entry entry, List<String> violations) {
    if (entry.category() == null) {
      violations.add("entry " + index + ": category is null");
    } else if (!CATEGORIES.contains(entry.category())) {
      violations.add("entry " + index + ": unknown category '" + entry.category() + "'");
    }
    if (entry.equipment() != null && !EQUIPMENT.contains(entry.equipment())) {
      violations.add("entry " + index + ": unknown equipment '" + entry.equipment() + "'");
    }
  }
}
