package com.reprise.exercise;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** Archive reads and account purge for custom exercises, apart from the capped main repository. */
interface ExerciseArchiveRepository extends Repository<Exercise, UUID> {

  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Query(value = "DELETE FROM exercises WHERE owner_id = :userId", nativeQuery = true)
  int purgeForOwner(@Param("userId") UUID userId);

  /** Every live custom exercise owned by the user, alphabetical by name then id. */
  @Query(
      """
      SELECT e FROM Exercise e
      WHERE e.ownerId = :userId
        AND e.deletedAt IS NULL
      ORDER BY e.name ASC, e.id ASC
      """)
  List<Exercise> findLiveCustom(@Param("userId") UUID userId);
}
