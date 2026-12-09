package com.reprise.exercise;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface ExerciseHistoricalVisibilityRepository extends Repository<Exercise, UUID> {

  @Query(
      """
      SELECT COUNT(e) > 0 FROM Exercise e
      WHERE e.id = :id
        AND (e.ownerId IS NULL OR e.ownerId = :userId)
      """)
  boolean existsVisibleIncludingDeleted(@Param("userId") UUID userId, @Param("id") UUID id);

  @Query(
      """
      SELECT e.id, e.name FROM Exercise e
      WHERE e.id IN :ids
        AND (e.ownerId IS NULL OR e.ownerId = :userId)
      """)
  List<Object[]> findNamesIncludingDeleted(
      @Param("userId") UUID userId, @Param("ids") Set<UUID> ids);
}
