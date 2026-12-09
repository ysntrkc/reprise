package com.reprise.exercise;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * The visible names of a set of exercises — queried for {@code com.reprise.analytics}, which needs
 * visibility and the exercise name answered in a single round trip.
 *
 * <p>Extracted to a separate interface because {@code ExerciseRepository} is at its 300-line
 * ceiling. References the visibility rule via {@code ExerciseRepository.VISIBLE_TO_USER}.
 *
 * <p>Package-private for the same reason {@code ExerciseRepository} is: nothing outside this
 * feature reads exercises directly. {@link ExerciseVisibility} is the port through which what this
 * repository knows leaves the package.
 */
interface ExerciseNameRepository extends Repository<Exercise, UUID> {

  /**
   * The visible subset of these ids, each with its name — {@code findVisibleIds}'s question and the
   * name the caller may show, answered together.
   *
   * <p>One query rather than a visibility check followed by a name lookup: two round trips could
   * disagree, and a name fetched without the owner clause would tell a caller what a stranger's
   * private exercise is called.
   */
  @Query(
      """
      SELECT e.id, e.name FROM Exercise e
      WHERE e.id IN :ids
        AND e.deletedAt IS NULL
        AND """
          + ExerciseRepository.VISIBLE_TO_USER)
  List<Object[]> findVisibleNames(@Param("userId") UUID userId, @Param("ids") Collection<UUID> ids);

  @Query(
      """
      SELECT e FROM Exercise e
      WHERE e.id IN :ids
        AND e.deletedAt IS NULL
        AND """
          + ExerciseRepository.VISIBLE_TO_USER)
  List<Exercise> findVisible(@Param("userId") UUID userId, @Param("ids") Collection<UUID> ids);

  @Query(
      "SELECT e FROM Exercise e WHERE e.id IN :ids AND (e.ownerId IS NULL OR e.ownerId = :ownerId)")
  List<Exercise> findOwnOrCatalogueIncludingDeleted(
      @Param("ownerId") UUID ownerId, @Param("ids") Collection<UUID> ids);

  @Query(
      "SELECT e.id FROM Exercise e WHERE e.ownerId = :ownerId AND e.nameNormalized = :nameNormalized AND e.deletedAt IS NULL")
  Optional<UUID> findLiveOwnIdByNormalizedName(
      @Param("ownerId") UUID ownerId, @Param("nameNormalized") String nameNormalized);
}
