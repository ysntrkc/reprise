package com.reprise.exercise;

import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.exercise.dto.response.ExerciseFiltersResponse;

import lombok.RequiredArgsConstructor;

/**
 * The catalogue's filter values: the one read path in this feature that is global to every caller,
 * and therefore the only one that may be cached.
 *
 * <p>Its own class rather than two more methods on {@code ExerciseCatalogService}, for reasons that
 * all point the same way. The catalogue importer lives in {@code com.reprise.exercise.catalog} and
 * has to call {@link #evictFilters()} when it finishes; it cannot name a package-private class in
 * the parent package, which is why {@code ExerciseCatalogSource} and {@code CatalogRecord} are
 * public too. And this is the one part of the feature whose reason to change is the cache — what is
 * in it, how long it lives, who empties it — rather than what an exercise is.
 *
 * <p>Public, unlike every other service here, for that cross-package caller alone. The methods are
 * public for the usual reason: Spring computes no transaction attribute and applies no caching
 * advice to a non-public method, so both annotations below would silently do nothing.
 */
@Service
@RequiredArgsConstructor
public class ExerciseFilterService {

  /**
   * The one place this cache is named. {@code CacheConfig} registers it by reading this constant,
   * so the registry and the annotations cannot drift apart into two literals — a drift that would
   * not fail, it would just evict a cache nobody reads.
   */
  public static final String EXERCISE_FILTERS = "exercise-filters";

  private final ExerciseRepository exerciseRepository;

  /**
   * Global to every caller and taking no argument from one, which is what makes a single cached
   * copy safe to hand to all of them. Reached through the proxy from {@code ExerciseController}; a
   * call from inside this class would bypass the cache silently.
   *
   * <p>One transaction over the three queries, so the three lists describe one state of the table
   * rather than three.
   */
  @Cacheable(EXERCISE_FILTERS)
  @Transactional(readOnly = true)
  public ExerciseFiltersResponse filters() {
    return new ExerciseFiltersResponse(
        exerciseRepository.findCatalogueEquipment(),
        exerciseRepository.findCatalogueMuscles(),
        exerciseRepository.findCatalogueCategories());
  }

  /**
   * To be called from outside when an import finishes: the catalogue's values are exactly what an
   * import may have changed. Never from another method of this class — that call would not go
   * through the proxy and the eviction would not happen.
   *
   * <p>{@code CatalogImportJob} is that caller, and the only one: an import is the only thing that
   * changes what the catalogue offers. The expiry in {@code CacheConfig} is now a backstop under it
   * rather than the sole means of refreshing the menu.
   */
  @CacheEvict(value = EXERCISE_FILTERS, allEntries = true)
  public void evictFilters() {
    // The annotation is the whole method.
  }
}
