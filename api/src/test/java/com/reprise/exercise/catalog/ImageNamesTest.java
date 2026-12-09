package com.reprise.exercise.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ImageNamesTest {

  @Test
  void should_acceptEveryRealName_when_readFromTheFeedSample() throws Exception {
    // Given the 1746 names free-exercise-db published on 2026-09-29
    List<String> names =
        Files.readAllLines(
            Path.of(getClass().getResource("/catalog/free-exercise-db-image-names.txt").toURI()));

    // When / Then
    assertThat(names).hasSize(1746).allMatch(ImageNames::isAllowed);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "../x/0.jpg",
        "a/b/0.jpg",
        "x/0.svg",
        "/etc/0.jpg",
        "x/../0.jpg",
        "x/a.jpg",
        "x/0.jpg ",
        "x\\0.jpg",
        ""
      })
  void should_reject_when_nameIsOutsideThePattern(String name) {
    // Given a name outside the pattern / When it is checked / Then it is refused
    assertThat(ImageNames.isAllowed(name)).isFalse();
  }

  @Test
  void should_resolveUnderRoot_when_nameIsAllowed(@TempDir Path root) {
    // Given an allowed name and a name that climbs out / When resolved / Then only the first has a
    // path, and it sits under the root
    assertThat(ImageNames.resolve(root, "Barbell_Squat/0.jpg"))
        .contains(root.toAbsolutePath().normalize().resolve("Barbell_Squat/0.jpg"));
    assertThat(ImageNames.resolve(root, "../0.jpg")).isEmpty();
    assertThat(ImageNames.isAllowed(null)).isFalse();
  }
}
