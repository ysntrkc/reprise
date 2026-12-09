package com.reprise.config;

import jakarta.annotation.PostConstruct;

import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import lombok.RequiredArgsConstructor;

/**
 * Refuses to start without an explicit profile. {@code application.yml} sets no default, so an
 * unconfigured deployment would silently run on whatever the base configuration happens to be —
 * reaching production with dev settings is a silent and expensive mistake, so it is made loud and
 * cheap instead.
 *
 * <p>The Lombok constructor doubles as proof that annotation processing is wired: if {@code
 * annotationProcessorPaths} ever drops Lombok, this class stops compiling instead of some later
 * mapper silently mapping nothing.
 */
@Configuration
@RequiredArgsConstructor
class ProfileGuard {

  private final Environment environment;

  @PostConstruct
  void verifyProfileIsActive() {
    if (environment.getActiveProfiles().length == 0) {
      throw new IllegalStateException(
          "No active Spring profile. Set SPRING_PROFILES_ACTIVE to one of: dev, test, prod.");
    }
  }
}
