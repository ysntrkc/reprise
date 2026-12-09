package com.reprise.exercise;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * The catalogue's {@code equipment} column, asked as a set-membership question over a whole list of
 * ids rather than read as rows.
 *
 * <p>Its own interface rather than two more methods on {@link ExerciseRepository}: that file sits
 * at Checkstyle's {@code FileLength max=300} and this addition pushed it to 342, and the project's
 * rule for that is to extract a named thing rather than shorten what is already written. The name
 * earns itself anyway — every other query there returns exercises or their ids for the catalogue's
 * own routes, while these two exist to answer one question another aggregate asks.
 *
 * <p>Package-private for {@link ExerciseRepository}'s reason: nothing outside this feature reads
 * exercises directly, and what {@code com.reprise.routine} needs of it arrives through {@link
 * ExerciseVisibility}.
 */
interface ExerciseEquipmentRepository extends Repository<Exercise, UUID> {

  /**
   * The {@code equipment} value {@code free-exercise-db} gives a movement performed with no
   * equipment at all.
   *
   * <p>Confirmed against the feed itself rather than assumed — 111 of its 873 entries carry it,
   * beside {@code barbell}, {@code dumbbell}, {@code cable}, {@code machine}, {@code bands}, {@code
   * kettlebells}, {@code e-z curl bar}, {@code exercise ball}, {@code medicine ball}, {@code foam
   * roll}, {@code other}, and 77 entries carrying none — and {@code CatalogImportService.apply}
   * stores {@code entry.equipment()} verbatim with no normalisation, so the feed's spelling
   * <em>is</em> the column's spelling.
   *
   * <p>A constant rather than a literal in the query because it is a value from outside the
   * project, and the failure mode of getting it wrong is silent: every entry seeds {@code false},
   * which is exactly what a column nothing seeds looks like. {@code RoutineBodyweightSeedIT} is
   * what catches that, against a real row.
   */
  String BODYWEIGHT_EQUIPMENT = "body only";

  /**
   * Of these ids, the ones {@code userId} may reference whose {@code equipment} is the given value
   * — asked of the whole list at once, because a call per entry is a round trip per entry.
   *
   * <p>The visibility predicates are {@link ExerciseRepository#findVisibleIds}'s, through the same
   * {@link ExerciseRepository#VISIBLE_TO_USER} constant, so the two answers cannot come to disagree
   * about who may see what. An id absent from the result names a row with different equipment, a
   * tombstoned row, someone else's row, or no row at all — the caller cannot tell those apart, and
   * has no need to: all four seed {@code false}.
   */
  @Query(
      "SELECT e.id FROM Exercise e "
          + "WHERE e.id IN :ids AND e.deletedAt IS NULL AND e.equipment = :equipment AND "
          + ExerciseRepository.VISIBLE_TO_USER)
  Set<UUID> findIdsByEquipment(
      @Param("userId") UUID userId,
      @Param("ids") Collection<UUID> ids,
      @Param("equipment") String equipment);

  /**
   * {@link #findIdsByEquipment} with the one equipment value the bodyweight seed cares about, so
   * {@link #BODYWEIGHT_EQUIPMENT} has exactly one reader and no caller has to know it — the shape
   * {@code ExerciseRepository.search}'s default overload uses to keep a derivation in one place.
   */
  default Set<UUID> findBodyweightIds(UUID userId, Collection<UUID> ids) {
    return findIdsByEquipment(userId, ids, BODYWEIGHT_EQUIPMENT);
  }
}
