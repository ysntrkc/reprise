package com.reprise.exercise.catalog;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Converts selected wger facts into the existing catalogue vocabulary (spec §5.2 and §7.1). */
final class WgerMapping {
  private static final Logger LOG = LoggerFactory.getLogger(WgerMapping.class);
  private static final Map<Integer, String> MUSCLES =
      Map.ofEntries(
          Map.entry(1, "biceps"),
          Map.entry(2, "shoulders"),
          Map.entry(4, "chest"),
          Map.entry(5, "triceps"),
          Map.entry(6, "abdominals"),
          Map.entry(7, "calves"),
          Map.entry(8, "glutes"),
          Map.entry(9, "traps"),
          Map.entry(10, "quadriceps"),
          Map.entry(11, "hamstrings"),
          Map.entry(12, "lats"),
          Map.entry(13, "biceps"),
          Map.entry(14, "abdominals"),
          Map.entry(15, "calves"));

  /** Serratus anterior has no counterpart in the catalogue vocabulary. */
  private static final Set<Integer> DROPPED_MUSCLES = Set.of(3);

  private static final Map<String, String> LOAD_EQUIPMENT =
      Map.of(
          "Barbell",
          "barbell",
          "SZ-Bar",
          "e-z curl bar",
          "Dumbbell",
          "dumbbell",
          "Kettlebell",
          "kettlebells",
          "Cable machine",
          "cable",
          "Resistance band",
          "bands",
          "Swiss Ball",
          "exercise ball");
  private static final List<String> PRIORITY =
      List.of(
          "barbell", "e-z curl bar", "dumbbell", "kettlebells", "cable", "bands", "exercise ball");
  private static final Set<String> BODYWEIGHT =
      Set.of("none (bodyweight exercise)", "Bench", "Incline bench", "Pull-up bar", "Gym mat");
  private static final Map<Integer, String> LICENCES =
      Map.of(1, "CC-BY-SA-3.0", 2, "CC-BY-SA-4.0", 3, "CC0-1.0");

  private WgerMapping() {}

  static Optional<String> licenseCode(int id) {
    return Optional.ofNullable(LICENCES.get(id));
  }

  static List<String> muscles(List<Integer> ids) {
    if (ids == null) {
      return List.of();
    }
    Set<Integer> unknown =
        ids.stream()
            .filter(Objects::nonNull)
            .filter(id -> !MUSCLES.containsKey(id) && !DROPPED_MUSCLES.contains(id))
            .collect(Collectors.toCollection(LinkedHashSet::new));
    if (!unknown.isEmpty()) {
      LOG.warn("unknown wger muscle ids omitted: {}", unknown);
    }
    return ids.stream().map(MUSCLES::get).filter(Objects::nonNull).distinct().toList();
  }

  static String equipment(List<String> names) {
    if (names == null || names.isEmpty()) {
      return "body only";
    }
    Set<String> mapped =
        names.stream()
            .map(LOAD_EQUIPMENT::get)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
    for (String candidate : PRIORITY) {
      if (mapped.contains(candidate)) {
        return candidate;
      }
    }
    return names.stream().allMatch(BODYWEIGHT::contains) ? "body only" : "other";
  }

  static String authors(String translationAuthor, String exerciseAuthor) {
    String joined =
        Stream.of(translationAuthor, exerciseAuthor)
            .filter(Objects::nonNull)
            .map(String::strip)
            .filter(value -> !value.isEmpty())
            .distinct()
            .collect(Collectors.joining("; "));
    return joined.isEmpty() ? null : joined;
  }

  static CatalogEntry toEntry(
      WgerFeed.Exercise exercise, WgerFeed.Translation english, WgerSelection.Entry selected) {
    List<String> instructions = MarkdownText.paragraphs(english.descriptionSource());
    String selectedEquipment = selected.equipment();
    String actualEquipment =
        selectedEquipment != null ? selectedEquipment : equipment(names(exercise.equipment()));
    return new CatalogEntry(
        exercise.uuid().toString(),
        english.name() == null ? "" : english.name().strip(),
        null,
        null,
        null,
        actualEquipment,
        selected.category(),
        selected.kind(),
        muscleNames(exercise.muscles()),
        muscleNames(exercise.musclesSecondary()),
        instructions.isEmpty() ? null : instructions,
        List.of(),
        licenseCode(exercise.license().id()).orElseThrow(),
        authors(english.licenseAuthor(), exercise.licenseAuthor()),
        "https://wger.de/exercise/%d/view/".formatted(exercise.id()));
  }

  private static List<String> muscleNames(List<WgerFeed.Muscle> values) {
    return muscles(values == null ? List.of() : values.stream().map(WgerFeed.Muscle::id).toList());
  }

  private static List<String> names(List<WgerFeed.Named> values) {
    return values == null ? List.of() : values.stream().map(WgerFeed.Named::name).toList();
  }
}
