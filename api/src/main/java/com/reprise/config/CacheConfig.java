package com.reprise.config;

import java.time.Duration;

import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.reprise.exercise.ExerciseFilterService;

/**
 * The project's cache manager. It arrives with the first {@code @Cacheable} read path, which is the
 * exercise filter values, rather than earlier as speculative infrastructure.
 *
 * <p>In-process rather than Redis: the deployment is a single instance by design (Requirements
 * §4.1), and a second component to operate would cost more than it buys.
 *
 * <p><b>Only global, non-user-scoped values belong in here.</b> A cache keyed on anything a user
 * can influence would serve one user's rows to another. That is why the manager is given its cache
 * names up front instead of creating them on demand: a name it does not know fails loudly the first
 * time the annotation runs, so a new cache cannot appear without someone editing this file and
 * reading this paragraph. Requirements §4.5 also listed catalogue search among the cacheable reads
 * until this cache was built, and it is deliberately absent — search results are scoped to the
 * caller, so one shared key would leak a user's custom exercises to everyone, and an hour of TTL
 * would hide a user's own new exercise from their own search.
 *
 * <p>The name is read from the feature that owns the cached path rather than declared here, so it
 * has one definition. This file therefore depends on {@code com.reprise.exercise} and not the
 * reverse, which is the direction every other edge out of this package already runs.
 */
@Configuration
@EnableCaching
class CacheConfig {

  /**
   * How stale a filter menu may get. The values change only when the catalogue is imported, and
   * {@code CatalogImportJob} evicts this cache when it finishes — so this is a backstop against an
   * eviction that did not happen rather than the mechanism, and an hour is generous for that.
   */
  private static final Duration TTL = Duration.ofHours(1);

  @Bean
  CaffeineCacheManager cacheManager() {
    CaffeineCacheManager manager = new CaffeineCacheManager(ExerciseFilterService.EXERCISE_FILTERS);
    // recordStats() is what makes the hit and miss meters exist. Caffeine collects nothing by
    // default, so without it the actuator's cache binder registers cache.size alone and says so
    // at WARN on every start. Since the eviction note above treats the TTL as a backstop for an
    // eviction that did not happen, the hit rate is the number that would show that going wrong.
    manager.setCaffeine(Caffeine.newBuilder().expireAfterWrite(TTL).maximumSize(64).recordStats());
    return manager;
  }
}
