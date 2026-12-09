package com.reprise.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

/**
 * The {@code dev} profile must not log the values bound into a statement.
 *
 * <p>Requirements 4.4 forbids email addresses at any level and constraint 17 forbids a password
 * hash; neither carries a profile qualifier, and the requirement's {@code dev} allowance covers
 * <em>SQL at DEBUG</em> — the statement, not the values bound into it. {@code
 * org.hibernate.orm.jdbc.bind} at TRACE prints both: the address on every {@code findByEmail}, the
 * bcrypt hash on every registration and password change. It was removed from the profile; this is
 * what stops it coming back.
 *
 * <p>The register named the gap this closes: the removal was reasoned about at length in
 * `application-dev.yml` and in the environment document, and enforced by nothing, so anyone could
 * re-add the line and no test would fail. Prose is not a guard — this branch spent seven clusters
 * learning that.
 *
 * <p>Asserted against the profile resource rather than a running context, because a running context
 * would only show the level that {@code dev} happens to resolve to; the claim being made is about
 * what the file declares.
 */
class DevProfileLoggingTest {

  /**
   * Both spellings, because YAML nests {@code logging.level} keys and either form is legal — a
   * guard that checked only the flattened one would be defeated by re-adding the line in the nested
   * shape it was actually written in.
   */
  @ParameterizedTest
  @ValueSource(
      strings = {
        "logging.level.org.hibernate.orm.jdbc.bind",
        "logging.level.org.hibernate.orm.jdbc.bind.",
      })
  void should_bindNoStatementParameters_when_theDevProfileIsRead(String key) {
    // given / when / then
    assertThat(declaredIn("application-dev", key))
        .as(
            """
            %s is declared in application-dev.yml. It logs every bound parameter — the email \
            address on every findByEmail, the bcrypt hash on every registration — which \
            Requirements 4.4 and constraint 17 forbid without a profile qualifier. Ask for it per \
            session instead: -Dspring-boot.run.jvmArguments=-Dlogging.level.org.hibernate.orm\
            .jdbc.bind=TRACE""",
            key)
        .isNull();
  }

  /**
   * The statement itself stays visible. Without this the test above is satisfied by a profile that
   * logs nothing at all, which would pass while making the profile useless — the failure mode of a
   * guard that only knows what it forbids.
   */
  @Test
  void should_stillShowTheStatement_when_theDevProfileIsRead() {
    // given / when / then
    assertThat(declaredIn("application-dev", "spring.jpa.show-sql"))
        .as("dev stops being a usable profile if the statement is hidden too")
        .isEqualTo("true");
  }

  private static String declaredIn(String profile, String key) {
    try {
      List<PropertySource<?>> sources =
          new YamlPropertySourceLoader().load(profile, new ClassPathResource(profile + ".yml"));
      Object value = sources.getFirst().getProperty(key);
      return value == null ? null : String.valueOf(value);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
