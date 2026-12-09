package com.reprise.exercise.catalog;

import java.net.URI;
import java.nio.file.Path;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Where the free-exercise-db images come from and where they go (sub-project 23). Off unless a
 * profile turns it on: tests and dev never download, prod does ({@code application-prod.yml}).
 *
 * @param baseUrl the directory the feed's image names are relative to; must end with {@code /}
 *     because names are resolved against it and a missing slash would drop its last segment
 * @param dir the volume directory the images are written under
 * @param maxFileBytes the largest single image the fetcher accepts
 */
@Validated
@ConfigurationProperties(prefix = "app.catalog.images")
record ExerciseImageProperties(
    boolean enabled, @NotNull URI baseUrl, @NotNull Path dir, @Positive long maxFileBytes) {

  ExerciseImageProperties {
    if (baseUrl != null && (baseUrl.getPath() == null || !baseUrl.getPath().endsWith("/"))) {
      throw new IllegalArgumentException("app.catalog.images.base-url must end with '/'");
    }
  }
}
