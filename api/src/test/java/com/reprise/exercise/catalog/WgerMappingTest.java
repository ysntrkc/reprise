package com.reprise.exercise.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.reprise.exercise.ExerciseKind;

class WgerMappingTest {
  private static final UUID UUID_9 = UUID.fromString("1b020b3a-3732-4c7e-92fd-a0cec90ed69b");

  @Test
  void should_mapKnownLicences_when_wgerNamesThemById() {
    // given / when / then
    assertThat(WgerMapping.licenseCode(1)).contains("CC-BY-SA-3.0");
    assertThat(WgerMapping.licenseCode(2)).contains("CC-BY-SA-4.0");
    assertThat(WgerMapping.licenseCode(3)).contains("CC0-1.0");
    assertThat(WgerMapping.licenseCode(4)).isEmpty();
  }

  @Test
  void should_joinDistinctRealAuthors_when_theExerciseAndTranslationNameThem() {
    // given / when / then
    assertThat(WgerMapping.authors(" alice ", "bob")).isEqualTo("alice; bob");
    assertThat(WgerMapping.authors("alice", "alice")).isEqualTo("alice");
    assertThat(WgerMapping.authors(" ", "bob")).isEqualTo("bob");
    assertThat(WgerMapping.authors(" ", null)).isNull();
  }

  @Test
  void should_deduplicateMuscles_when_wgerIdsShareAVocabularyTerm() {
    // given: 3 is deliberately dropped and 99 is unknown
    // when / then
    assertThat(WgerMapping.muscles(List.of(1, 3, 13, 11, 99, 15)))
        .containsExactly("biceps", "hamstrings", "calves");
  }

  @Test
  void should_chooseEquipmentByPriority_when_severalKindsAreListed() {
    // given / when / then
    assertThat(WgerMapping.equipment(List.of("Bench", "Dumbbell", "Barbell"))).isEqualTo("barbell");
    assertThat(WgerMapping.equipment(List.of("SZ-Bar"))).isEqualTo("e-z curl bar");
    assertThat(WgerMapping.equipment(List.of("Kettlebell"))).isEqualTo("kettlebells");
    assertThat(WgerMapping.equipment(List.of("Cable machine"))).isEqualTo("cable");
    assertThat(WgerMapping.equipment(List.of("Resistance band"))).isEqualTo("bands");
    assertThat(WgerMapping.equipment(List.of("Swiss Ball"))).isEqualTo("exercise ball");
    assertThat(WgerMapping.equipment(List.of("Pull-up bar", "Gym mat"))).isEqualTo("body only");
    assertThat(WgerMapping.equipment(List.of())).isEqualTo("body only");
    assertThat(WgerMapping.equipment(List.of("Rowing machine"))).isEqualTo("other");
  }

  @Test
  void should_buildTheEntry_when_anExerciseIsSelected() {
    // given
    WgerFeed.Exercise exercise =
        new WgerFeed.Exercise(
            9,
            UUID_9,
            List.of(new WgerFeed.Muscle(11), new WgerFeed.Muscle(8)),
            List.of(new WgerFeed.Muscle(10)),
            List.of(new WgerFeed.Named("Kettlebell")),
            new WgerFeed.License(2),
            "deusinvictus",
            List.of());
    WgerFeed.Translation english =
        new WgerFeed.Translation(
            "  Swing  ", "Two handed swing.\n\nKeep a **neutral** spine.", 2, 2, "deusinvictus");
    WgerSelection.Entry selected =
        new WgerSelection.Entry(UUID_9, 9, "Swing", ExerciseKind.STRENGTH, "strength", null);

    // when
    CatalogEntry entry = WgerMapping.toEntry(exercise, english, selected);

    // then
    assertThat(entry.externalId()).isEqualTo(UUID_9.toString());
    assertThat(entry.name()).isEqualTo("Swing");
    assertThat(entry.force()).isNull();
    assertThat(entry.level()).isNull();
    assertThat(entry.mechanic()).isNull();
    assertThat(entry.category()).isEqualTo("strength");
    assertThat(entry.kind()).isEqualTo(ExerciseKind.STRENGTH);
    assertThat(entry.equipment()).isEqualTo("kettlebells");
    assertThat(entry.primaryMuscles()).containsExactly("hamstrings", "glutes");
    assertThat(entry.secondaryMuscles()).containsExactly("quadriceps");
    assertThat(entry.instructions()).containsExactly("Two handed swing.", "Keep a neutral spine.");
    assertThat(entry.imagePaths()).isEmpty();
    assertThat(entry.licenseCode()).isEqualTo("CC-BY-SA-4.0");
    assertThat(entry.licenseAuthor()).isEqualTo("deusinvictus");
    assertThat(entry.sourceUrl()).isEqualTo("https://wger.de/exercise/9/view/");
  }

  @Test
  void
      should_useSelectionEquipmentAndNullInstructions_when_theSelectionOverridesAnEmptyDescription() {
    // given
    WgerFeed.Exercise exercise =
        new WgerFeed.Exercise(
            9,
            UUID_9,
            List.of(),
            List.of(),
            List.of(new WgerFeed.Named("Gym mat")),
            new WgerFeed.License(2),
            null,
            List.of());
    WgerFeed.Translation english = new WgerFeed.Translation("Swing", "", 2, 2, null);
    WgerSelection.Entry selected =
        new WgerSelection.Entry(UUID_9, 9, "Swing", ExerciseKind.HOLD, "stretching", "foam roll");

    // when
    CatalogEntry entry = WgerMapping.toEntry(exercise, english, selected);

    // then
    assertThat(entry.equipment()).isEqualTo("foam roll");
    assertThat(entry.instructions()).isNull();
    assertThat(entry.licenseAuthor()).isNull();
  }
}
