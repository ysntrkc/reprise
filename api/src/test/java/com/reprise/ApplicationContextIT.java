package com.reprise;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

/**
 * The whole foundation in one assertion: every configuration class, every migration and the
 * security chain have to agree before this context exists at all. It is the test that turns the
 * green units into an application that starts.
 */
class ApplicationContextIT extends AbstractIntegrationTest {

  @Autowired private ApplicationContext context;
  @Autowired private DataSource dataSource;

  @Test
  void should_loadContext_when_startedUnderTestProfile() {
    // given / when / then
    assertThat(context).isNotNull();
    assertThat(dataSource).isNotNull();
  }

  @Test
  void should_exposeAClockBean_when_contextIsLoaded() {
    // given / when / then: services depend on this rather than Instant.now()
    assertThat(context.getBean(Clock.class)).isNotNull();
  }

  @Test
  void should_passTheProfileGuard_when_theTestProfileIsActive() {
    // given / when / then: the guard is a real bean in this context, not only in its unit test
    assertThat(context.getEnvironment().getActiveProfiles()).containsExactly("test");
  }
}
