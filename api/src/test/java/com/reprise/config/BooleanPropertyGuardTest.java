package com.reprise.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;

import org.eclipse.angus.mail.util.PropUtil;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.FieldSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;

/**
 * A boolean under {@code spring.mail.properties.*} is not converted by Spring at all — it is
 * carried to JavaMail as text and read there by {@code PropUtil}, so {@code
 * MAIL_STARTTLS_REQUIRED=yes} is perfectly present, perfectly non-blank, and means <em>false</em>.
 * That was recorded as a residual and deferred on the grounds that it is the same weakness every
 * boolean in these profiles carries, so a guard for that one property would be inconsistent rather
 * than thorough. This is the guard done once for the set.
 *
 * <p>Every test here activates the {@code prod} profile and loads the real {@code application.yml}
 * + {@code application-prod.yml} through {@link ConfigDataApplicationContextInitializer}, so what
 * is asserted is what production will do rather than a copy of it kept here. Omitting the profile
 * would make the bean drop out on {@code @Profile} and every "must refuse" assertion below would
 * pass with the guard deleted — {@link #should_notRun_when_theProfileIsNotProd()} is what stops
 * that from going unnoticed.
 */
class BooleanPropertyGuardTest {

  /**
   * The values this project's own dependencies disagree about, each of which some reader takes for
   * true and some other reader takes for false. Verified against the jars the build resolves in
   * {@link #should_admitOnlyTheValuesEveryReaderAgreesOn()}.
   */
  static final List<String> AMBIGUOUS =
      List.of("yes", "on", "1", "no", "off", "0", "y", "enabled", "");

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withInitializer(new ConfigDataApplicationContextInitializer())
          .withUserConfiguration(BooleanPropertyGuard.class)
          .withPropertyValues("spring.profiles.active=prod");

  @Test
  void should_start_when_everyGuardedPropertyCarriesTheValueTheProfilesSet() {
    // given / when / then: the guard has to admit the configuration this repository actually
    // ships, or it is only a way of failing. Nothing is overridden here — these are the
    // declarations out of application.yml and application-prod.yml, resolved with no variables
    // set, which is what a deployment that sets none of the optional ones gets.
    runner.run(context -> assertThat(context).hasNotFailed());
  }

  @ParameterizedTest
  @FieldSource("com.reprise.config.BooleanPropertyGuard#GUARDED_PROPERTIES")
  void should_failToStart_when_aGuardedPropertyIsNotRecognisablyBoolean(String property) {
    // given: one property mistyped as "yes" — the exact shape of the residual. Every other
    // property keeps its production value, so the failure can only come from this one.
    // when / then: the container stops at startup rather than surfacing on the first send.
    runner
        .withPropertyValues(property + "=yes")
        .run(
            context ->
                assertThat(context)
                    .hasFailed()
                    .getFailure()
                    .rootCause()
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining(property)
                    .hasMessageContaining("yes"));
  }

  @ParameterizedTest
  @FieldSource("AMBIGUOUS")
  void should_failToStart_when_starttlsRequiredCarriesAValueItsReadersDisagreeAbout(String value) {
    // given: the property the residual was raised about, across the whole ambiguous vocabulary
    // rather than only "yes"
    // when / then
    runner
        .withPropertyValues(STARTTLS_REQUIRED + "=" + value)
        .run(
            context ->
                assertThat(context)
                    .as("value %s", "\"" + value + "\"")
                    .hasFailed()
                    .getFailure()
                    .rootCause()
                    .hasMessageContaining(STARTTLS_REQUIRED));
  }

  @ParameterizedTest
  @ValueSource(strings = {"true", "false", "TRUE", "False"})
  void should_start_when_aGuardedPropertyIsWrittenEitherWayInAnyCase(String value) {
    // given / when / then: case is not the thing being policed — JavaMail, Hibernate, the
    // PostgreSQL driver and Spring all compare these case-insensitively, so refusing "TRUE"
    // would fail a deployment over nothing
    runner
        .withPropertyValues(STARTTLS_REQUIRED + "=" + value)
        .run(context -> assertThat(context).as(value).hasNotFailed());
  }

  @Test
  void should_failToStart_when_aGuardedPropertyIsNotSetAtAll() {
    // given: a declaration deleted from the profile. The guard is a statement that these
    // properties are pinned, so a key going missing is drift and not a licence to skip it —
    // silently skipping is how a guard ends up passing whether or not it guards anything.
    runner
        .withPropertyValues(STARTTLS_REQUIRED + "=")
        .run(
            context ->
                assertThat(context)
                    .hasFailed()
                    .getFailure()
                    .rootCause()
                    .hasMessageContaining(STARTTLS_REQUIRED));
  }

  @Test
  void should_nameEveryOffender_when_severalAreMistypedAtOnce() {
    // given: two mistyped at once. An operator fixing a misconfigured deployment should not
    // have to redeploy once per mistake to discover the next one.
    runner
        .withPropertyValues(STARTTLS_REQUIRED + "=yes", "springdoc.swagger-ui.enabled=no")
        .run(
            context ->
                assertThat(context)
                    .hasFailed()
                    .getFailure()
                    .rootCause()
                    .hasMessageContaining(STARTTLS_REQUIRED)
                    .hasMessageContaining("springdoc.swagger-ui.enabled"));
  }

  @Test
  void should_notRun_when_theProfileIsNotProd() {
    // given / when / then: the control. If @Profile were missing or misspelled this passes
    // anyway — but without it, every "must refuse" test above would pass with the guard's body
    // deleted, because the bean would never be registered to refuse anything.
    new ApplicationContextRunner()
        .withUserConfiguration(BooleanPropertyGuard.class)
        .withPropertyValues("spring.profiles.active=dev", STARTTLS_REQUIRED + "=yes")
        .run(context -> assertThat(context).hasNotFailed());
  }

  @Test
  void should_guardEveryBooleanTheProductionConfigurationDeclares() {
    // given: the boolean-valued declarations read out of the two files that make up the prod
    // configuration, rather than a list kept here. This is what keeps the guard's own constant
    // honest: adding a boolean to either profile and not guarding it fails the build, which is
    // the whole difference between "do it once for the set" and "do it once for two keys".
    Set<String> declared = new LinkedHashSet<>();
    declared.addAll(booleanKeysDeclaredIn("application"));
    declared.addAll(booleanKeysDeclaredIn("application-prod"));

    // when / then
    assertThat(declared).isNotEmpty();
    assertThat(BooleanPropertyGuard.GUARDED_PROPERTIES)
        .as("every boolean in the prod configuration must be guarded")
        .containsAll(declared);
    assertThat(declared)
        .as("the guard must not name a property the configuration no longer declares")
        .containsAll(BooleanPropertyGuard.GUARDED_PROPERTIES);
  }

  @Test
  void should_admitOnlyTheValuesEveryReaderAgreesOn() {
    // given: the reason the predicate is "true or false" and not Spring's converter. Three
    // vocabularies are in play in this application and they are not the same rule:
    //
    //   PropUtil.getBoolean(Object, boolean) branches on the DEFAULT the caller passed —
    //     def == false -> value.equalsIgnoreCase("true")     (only "true" is true)
    //     def == true  -> !value.equalsIgnoreCase("false")   (only "false" is false)
    //   so it is NOT Boolean.parseBoolean, and which branch applies depends on the key.
    //
    //   Spring's StringToBooleanConverter is wider than either and returns TRUE for exactly the
    //   values SMTPTransport reads as false, which is why a guard written as
    //   getRequiredProperty(key, Boolean.class) would assert the hop is protected precisely
    //   where it is not.
    //
    // when / then: on every value the guard admits, all three agree; on every value it refuses,
    // at least two disagree. That equivalence is the guard's justification, so it is asserted
    // rather than described.
    for (String value : List.of("true", "false", "TRUE", "False")) {
      assertThat(readings(value)).as("readers must agree on %s", value).hasSize(1);
      assertThat(BooleanPropertyGuard.isRecognisablyBoolean(value)).isTrue();
    }
    for (String value : AMBIGUOUS) {
      assertThat(BooleanPropertyGuard.isRecognisablyBoolean(value)).as(value).isFalse();
    }
    // the dangerous three, called out by name: JavaMail says false, Spring says true
    for (String value : List.of("yes", "on", "1")) {
      assertThat(javaMail(value, false)).as("JavaMail reads %s", value).isFalse();
      assertThat(springConverter(value)).as("Spring reads %s", value).isEqualTo("true");
    }
  }

  private static final String STARTTLS_REQUIRED =
      "spring.mail.properties.mail.smtp.starttls.required";

  /** The distinct answers this application's readers give for one value. */
  private static Set<Boolean> readings(String value) {
    return new LinkedHashSet<>(List.of(javaMail(value, false), javaMail(value, true)));
  }

  private static boolean javaMail(String value, boolean def) {
    Properties p = new Properties();
    p.setProperty("k", value);
    return PropUtil.getBooleanProperty(p, "k", def);
  }

  private static String springConverter(String value) {
    try {
      return String.valueOf(
          new MockEnvironment().withProperty("k", value).getProperty("k", Boolean.class));
    } catch (RuntimeException e) {
      return "THROWS";
    }
  }

  /**
   * Every key in a profile whose declared text is a boolean — the literal, or a placeholder whose
   * fallback is one. A key whose value only becomes boolean once a variable is set cannot be
   * recognised here and is not expected to be.
   */
  private static List<String> booleanKeysDeclaredIn(String profile) {
    try {
      List<PropertySource<?>> sources =
          new YamlPropertySourceLoader().load(profile, new ClassPathResource(profile + ".yml"));
      EnumerablePropertySource<?> source = (EnumerablePropertySource<?>) sources.getFirst();
      List<String> keys = new ArrayList<>();
      for (String key : source.getPropertyNames()) {
        String declared = String.valueOf(source.getProperty(key));
        if (BooleanPropertyGuard.isRecognisablyBoolean(declared)
            || declared.matches("\\$\\{[^:}]+:(?i:true|false)}")) {
          keys.add(key);
        }
      }
      return keys;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
