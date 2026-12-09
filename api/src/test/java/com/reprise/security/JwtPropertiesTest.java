package com.reprise.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * Constraint 17 says no credential reaches a log, a body or a {@code toString()}. A record's
 * generated {@code toString()} prints every component, and this one holds the HMAC key every access
 * token in the system is signed with — so anything that ever prints the bound properties prints the
 * key. Nothing does today; this is what keeps that from being a fact about the current call graph.
 */
class JwtPropertiesTest {

  private static final String SECRET = "a-secret-that-would-forge-every-token";

  private static JwtProperties properties() {
    return new JwtProperties(
        Duration.ofMinutes(15), Duration.ofDays(30), "https://api.reprise.io", SECRET);
  }

  @Test
  void should_printNothingResemblingTheKey_when_thePropertiesAreRendered() {
    // given / when
    String rendered = properties().toString();

    // then: asserted on the whole string rather than on a field, because the failure mode is a
    // value appearing somewhere nobody was looking
    assertThat(rendered).doesNotContain(SECRET);
  }

  @Test
  void should_stillNameTheSettingsThatAreNotSecret_when_thePropertiesAreRendered() {
    // given / when: a redaction that redacted everything would make the object useless to read
    // and would be quietly deleted by the next person who needed to see a TTL
    String rendered = properties().toString();

    // then
    assertThat(rendered)
        .contains("JwtProperties")
        .contains("PT15M")
        .contains("PT720H")
        .contains("https://api.reprise.io");
  }

  @Test
  void should_renderEveryComponentItHas_when_thePropertiesAreRendered() {
    // given / when / then: replacing the generated renderer trades a leak for a maintenance
    // hazard — a component added later is simply absent from the format string and nothing
    // notices. Safe direction, so this is readability rather than security, but a guard beats
    // the javadoc line that used to be all there was.
    RecordRendering.assertRendersEveryComponent(properties(), Set.of("secret"));
  }

  @Test
  void should_stillCompareByValue_when_twoInstancesCarryTheSameSettings() {
    // given / when / then: equals and hashCode are what the binder's caching and every test
    // fixture rely on, and overriding toString on a record must not disturb them
    assertThat(properties()).isEqualTo(properties()).hasSameHashCodeAs(properties());
    assertThat(properties().secret()).isEqualTo(SECRET);
  }
}
