package com.reprise.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * The sibling of {@code JwtPropertiesTest}, for the other record that holds a credential. {@code
 * bootstrapInviteCode} admits the first administrator of an empty deployment, so it is exactly the
 * value constraint 17 is about — and a record prints every component it has.
 */
class AuthPropertiesTest {

  private static final String BOOTSTRAP_CODE = "the-code-that-opens-an-empty-deployment";

  /**
   * Everything except {@code reset-url}, which each test supplies. The numeric components are
   * primitives carrying {@code @Min(1)}, so an omitted one binds to zero and fails for a reason
   * that has nothing to do with the test.
   */
  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withUserConfiguration(BindAuthProperties.class)
          .withPropertyValues(
              "app.auth.password-reset-ttl=PT30M",
              "app.auth.client-attempts=5",
              "app.auth.client-window=PT15M",
              "app.auth.account-attempts=20",
              "app.auth.account-window=PT15M",
              "app.auth.password-change-attempts=5",
              "app.auth.password-change-window=PT15M",
              "app.auth.refresh-token-retention=P30D",
              "app.auth.reset-token-retention=P7D");

  @EnableConfigurationProperties(AuthProperties.class)
  static class BindAuthProperties {}

  private static AuthProperties properties(String bootstrapInviteCode) {
    return new AuthProperties(
        bootstrapInviteCode,
        Duration.ofMinutes(30),
        "https://app.reprise.io/reset-password",
        5,
        Duration.ofMinutes(15),
        20,
        Duration.ofMinutes(15),
        5,
        Duration.ofMinutes(15),
        Duration.ofDays(30),
        Duration.ofDays(7));
  }

  /**
   * The switch, not the constraints. {@code @Validated} on this record is the only thing that makes
   * either constraint on {@code resetUrl} run: Boot's {@code ConfigurationPropertiesBinder} adds a
   * JSR-303 validator to the bind handler if — and only if — the bindable target carries that
   * annotation, so deleting one line turns both off, the context starts perfectly clean, and a
   * deployment that forgot {@code APP_RESET_URL} mails every user a link to nowhere.
   *
   * <p>Nothing caught that. {@code ProdProfileDefaultsTest} drives the two constraints hard, but it
   * builds a {@code ValidationBindHandler} of its own and so is answering a different question;
   * {@code ApplicationContextIT} only ever binds values that are valid. Measured rather than
   * assumed: with {@code @Validated} removed, those two plus {@code AuthPropertiesTest} and {@code
   * ParseableUrlTest} — 23 tests — were all still green.
   *
   * <p>So this is the one test that binds through Boot's own machinery, and it is deliberately no
   * wider than that. Both constraints are named because they are independent and each covers what
   * the other admits: the pattern rejects a bare path, which parses perfectly well, and the parse
   * rejects an internationalised host, which matches the pattern. Which values are rejected, and
   * why, stays {@code ProdProfileDefaultsTest}'s business.
   */
  @Test
  void should_refuseToStartTheContext_when_theResetUrlBreaksEitherConstraint() {
    // given / when / then: a bare path — the pattern's business, and parseable as a relative URI
    runner
        .withPropertyValues("app.auth.reset-url=/reset-password")
        .run(
            context -> {
              assertThat(context).hasFailed();
              assertThat(context.getStartupFailure())
                  .hasMessageContaining("app.auth")
                  .rootCause()
                  .hasMessageContaining("resetUrl")
                  .hasMessageContaining("must be an absolute http(s) URL");
            });

    // and: an internationalised host — the parse's business, and a match for the pattern
    runner
        .withPropertyValues("app.auth.reset-url=https://çalışma.example/sifre-sifirla")
        .run(
            context -> {
              assertThat(context).hasFailed();
              assertThat(context.getStartupFailure())
                  .hasMessageContaining("app.auth")
                  .rootCause()
                  .hasMessageContaining("resetUrl")
                  .hasMessageContaining("must be a URL a reset link can be built from");
            });
  }

  @Test
  void should_startTheContext_when_theResetUrlIsOneProductionWouldSupply() {
    // given / when / then: the other half, or the test above is satisfied by a context that
    // refuses everything
    runner
        .withPropertyValues("app.auth.reset-url=https://app.reprise.io/reset-password")
        .run(
            context ->
                assertThat(context)
                    .hasNotFailed()
                    .getBean(AuthProperties.class)
                    .extracting(AuthProperties::resetUrl)
                    .isEqualTo("https://app.reprise.io/reset-password"));
  }

  @Test
  void should_printNothingResemblingTheBootstrapCode_when_thePropertiesAreRendered() {
    // given / when
    String rendered = properties(BOOTSTRAP_CODE).toString();

    // then
    assertThat(rendered).doesNotContain(BOOTSTRAP_CODE);
  }

  @Test
  void should_sayTheSameThing_when_noBootstrapCodeIsConfiguredAtAll() {
    // given / when: masked either way. Whether a deployment still has an open bootstrap seat is
    // the one bit this value is worth guessing at, and a rendering that printed "null" for the
    // absent case would answer it to anyone reading a log line.
    String withCode = properties(BOOTSTRAP_CODE).toString();
    String without = properties(null).toString();

    // then
    assertThat(withCode).isEqualTo(without);
  }

  @Test
  void should_stillNameTheSettingsThatAreNotSecret_when_thePropertiesAreRendered() {
    // given / when: the limits and windows are what somebody printing this object came to see
    String rendered = properties(BOOTSTRAP_CODE).toString();

    // then
    assertThat(rendered)
        .contains("AuthProperties")
        .contains("https://app.reprise.io/reset-password")
        .contains("PT30M")
        .contains("PT15M")
        .contains("PT168H");
  }

  @Test
  void should_renderEveryComponentItHas_when_thePropertiesAreRendered() {
    // given / when / then: eleven components and a format string that has to keep up with them.
    // The failure this catches is a component silently vanishing from the rendering, which is
    // the hazard the hand-written renderer introduced.
    RecordRendering.assertRendersEveryComponent(
        properties(BOOTSTRAP_CODE), Set.of("bootstrapInviteCode"));
  }

  @Test
  void should_stillCompareByValue_when_twoInstancesCarryTheSameSettings() {
    // given / when / then
    assertThat(properties(BOOTSTRAP_CODE))
        .isEqualTo(properties(BOOTSTRAP_CODE))
        .hasSameHashCodeAs(properties(BOOTSTRAP_CODE))
        .isNotEqualTo(properties("another code"));
    assertThat(properties(BOOTSTRAP_CODE).bootstrapInviteCode()).isEqualTo(BOOTSTRAP_CODE);
  }
}
