package com.reprise.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * The guard only earns its place if it actually refuses. Both directions are asserted: no profile
 * must stop startup with an actionable message, and any profile must let it through.
 */
class ProfileGuardTest {

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner().withUserConfiguration(ProfileGuard.class);

  /**
   * The assertion reaches for the root cause rather than the startup failure's own message: Spring
   * 6 dropped the "nested exception is ..." suffix from {@code NestedRuntimeException}, so the
   * wrapping {@code BeanCreationException} reads only "Invocation of init method failed" and a
   * message assertion on it would pass for any init failure at all.
   */
  @Test
  void should_failToStart_when_noProfileIsActive() {
    // given / when / then
    runner.run(
        context ->
            assertThat(context)
                .hasFailed()
                .getFailure()
                .rootCause()
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SPRING_PROFILES_ACTIVE"));
  }

  @Test
  void should_start_when_aProfileIsActive() {
    // given / when / then
    runner
        .withPropertyValues("spring.profiles.active=dev")
        .run(context -> assertThat(context).hasNotFailed());
  }
}
