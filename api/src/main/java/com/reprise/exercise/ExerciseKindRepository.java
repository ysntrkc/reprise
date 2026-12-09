package com.reprise.exercise;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** Reads the default kinds of live exercises visible to one user in one query. */
interface ExerciseKindRepository extends Repository<Exercise, UUID> {

  @Query(
      """
      SELECT e.id, e.defaultKind FROM Exercise e
      WHERE e.id IN :ids
        AND e.deletedAt IS NULL
        AND """
          + ExerciseRepository.VISIBLE_TO_USER)
  List<Object[]> findVisibleDefaultKinds(
      @Param("userId") UUID userId, @Param("ids") Collection<UUID> ids);
}
