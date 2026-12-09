package com.reprise.exercise;

import java.util.Collection;
import java.util.UUID;

/**
 * Creates one exercise of the caller's own, by name alone.
 *
 * <p>A port for the importer, which needs exactly this and nothing else the catalogue service can
 * do. {@code ExerciseCatalogService} stays package-private, as every service in this feature is.
 */
public interface CustomExerciseCreator {

  /**
   * @return the id of the caller's new exercise.
   */
  UUID createCustom(UUID userId, String name);

  /**
   * Moves {@code updated_at} to now on these exercises of {@code userId}'s, as the last write of an
   * import (see {@code SessionImportWriter#restampSince} for why). {@code version} is left alone.
   */
  void restamp(UUID userId, Collection<UUID> ids);
}
