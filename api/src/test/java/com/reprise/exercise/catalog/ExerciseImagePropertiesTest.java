package com.reprise.exercise.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

class ExerciseImagePropertiesTest {

  private static ExerciseImageProperties with(String baseUrl) {
    return new ExerciseImageProperties(true, URI.create(baseUrl), Path.of("/tmp/x"), 1024);
  }

  @Test
  void should_accept_when_baseUrlEndsWithSlash() {
    // Given / When / Then
    assertThat(with("https://img.test/exercises/").baseUrl().getPath()).isEqualTo("/exercises/");
  }

  @Test
  void should_refuse_when_baseUrlHasNoTrailingSlash() {
    // Given a base URL that would lose its last segment when names are resolved against it
    // When / Then
    assertThatThrownBy(() -> with("https://img.test/exercises"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("app.catalog.images.base-url must end with '/'");
  }

  @Test
  void should_refuseWithTheSameMessage_when_baseUrlIsOpaque() {
    // Given an opaque URI, whose getPath() is null
    // When / Then
    assertThatThrownBy(() -> with("mailto:x"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("app.catalog.images.base-url must end with '/'");
  }
}
