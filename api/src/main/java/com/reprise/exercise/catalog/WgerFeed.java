package com.reprise.exercise.catalog;

import java.net.URI;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/** Only the fields consumed from wger's exerciseinfo pages; upstream may add fields freely. */
final class WgerFeed {
  private WgerFeed() {}

  @JsonIgnoreProperties(ignoreUnknown = true)
  record Page(int count, URI next, List<Exercise> results) {}

  @JsonIgnoreProperties(ignoreUnknown = true)
  record Exercise(
      int id,
      UUID uuid,
      List<Muscle> muscles,
      @JsonProperty("muscles_secondary") List<Muscle> musclesSecondary,
      List<Named> equipment,
      License license,
      @JsonProperty("license_author") String licenseAuthor,
      List<Translation> translations) {}

  @JsonIgnoreProperties(ignoreUnknown = true)
  record Translation(
      String name,
      @JsonProperty("description_source") String descriptionSource,
      int language,
      int license,
      @JsonProperty("license_author") String licenseAuthor) {}

  @JsonIgnoreProperties(ignoreUnknown = true)
  record Muscle(int id) {}

  @JsonIgnoreProperties(ignoreUnknown = true)
  record Named(String name) {}

  @JsonIgnoreProperties(ignoreUnknown = true)
  record License(int id) {}
}
