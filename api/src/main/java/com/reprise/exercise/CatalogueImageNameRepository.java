package com.reprise.exercise;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/**
 * The one read the image mirror needs. Its own interface rather than a method on {@link
 * ExerciseRepository}, which is already at the file-length limit.
 */
interface CatalogueImageNameRepository extends Repository<Exercise, UUID> {

  /**
   * Distinct image names of live free-exercise-db rows, sorted. Native because {@code unnest} over
   * a {@code text[]} column has no JPQL spelling.
   */
  @Query(
      value =
          "SELECT DISTINCT unnest(image_paths) AS name FROM exercises "
              + "WHERE source = 'FREE_EXERCISE_DB' AND deleted_at IS NULL ORDER BY name",
      nativeQuery = true)
  List<String> findLiveCatalogueImagePaths();
}
