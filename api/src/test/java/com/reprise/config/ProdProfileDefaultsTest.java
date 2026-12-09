package com.reprise.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import org.eclipse.angus.mail.util.PropUtil;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.PropertySourcesPlaceholdersResolver;
import org.springframework.boot.context.properties.bind.validation.ValidationBindHandler;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import com.reprise.security.AuthProperties;

/**
 * Every setting in the base profile has a development default so that a checkout runs. A setting
 * that must be supplied in production therefore has to be re-declared in {@code
 * application-prod.yml} as a bare {@code ${VAR}} — and, crucially, <em>something has to notice</em>
 * when that variable is unset. Those are two different questions and only the second one matters.
 *
 * <p>An earlier version of this file asked the first: it matched the text of the yml value and
 * concluded "so a deployment that forgets it fails to start". That was wrong for {@code
 * app.auth.reset-url}, and the test passed anyway — it never bound anything, so it would have
 * passed with the validation deleted too. Each test here now drives the mechanism that actually
 * reads the value in production, with the variable genuinely absent.
 *
 * <p>The declarations are read out of the profile rather than pinned here, for the reason {@code
 * ForwardedClientIpIT} gives: the point is what production will do, and a test with its own copy of
 * the value keeps passing while the profile changes underneath it. The prod profile is never
 * activated by the suite — it needs a database and a relay that do not exist here.
 *
 * <p>Every test here is about a variable being <em>unset</em>. A variable that is set to something
 * that is not a boolean at all is the neighbouring question, and it belongs to {@link
 * BooleanPropertyGuard}: {@code MAIL_STARTTLS_REQUIRED=yes} satisfies each assertion below and is
 * still read as {@code false}.
 */
class ProdProfileDefaultsTest {

  @Test
  void should_refuseToBind_when_theResetUrlVariableIsUnset() {
    // given: the production declaration, resolved the way the configuration-properties binder
    // resolves it with nothing set. That resolver is lenient by construction
    // (ignoreUnresolvablePlaceholders = true), so what arrives is the placeholder's own text —
    // which is blank to nobody and satisfies @NotBlank perfectly well.
    String value = asProductionBindsIt(declaredIn("application-prod", "app.auth.reset-url"));
    assertThat(value).as("the prod profile must declare it without a fallback").contains("${");

    // when / then: rejected at bind time, so the deployment fails to start instead of mailing
    // every user a link to nowhere. This is the only value in the profile that needed a guard
    // written for it — the others are read through strict resolvers. The pattern is what rejects
    // the placeholder, and it has to be: ${APP_RESET_URL} parses as a perfectly good relative
    // URI, so the parseability constraint beside it passes on the very value this test is about.
    // (The reverse holds too — see should_refuseToBind_when_theResetUrlCannotBeParsedAsAUri.)
    //
    // The binder's own message names the prefix; the validation failure underneath it names the
    // field, the rejected value and what to do about it. That is what Spring's failure analyzer
    // renders at startup, as "Property: app.auth.reset-url / Value: ${APP_RESET_URL} / Origin:
    // application-prod.yml / Reason: ...".
    //
    // The remedy is asserted as a phrase and not as the bare variable name, because the rejected
    // value here IS "${APP_RESET_URL}" and gets echoed into the message: an assertion on
    // "APP_RESET_URL" alone was satisfied by the echo, so it passed with the constraint's message
    // reduced to "must be an absolute http(s) URL" — pinning nothing of what it claimed to pin.
    // These three phrases are each unforgeable by the value: one is the field name, one is the
    // value wrapped in the placeholder syntax, and one is wording only the constraint supplies.
    assertThatThrownBy(() -> bindAuthProperties(value))
        .hasMessageContaining("app.auth")
        .rootCause()
        .hasMessageContaining("resetUrl")
        .hasMessageContaining("${APP_RESET_URL}")
        .hasMessageContaining("check that APP_RESET_URL is set");
  }

  @Test
  void should_bind_when_theResetUrlIsARealUrl() {
    // given / when / then: the guard has to admit the value production actually supplies, or it
    // is only a way of failing
    assertThatCode(() -> bindAuthProperties("https://app.reprise.io/reset-password"))
        .doesNotThrowAnyException();
    assertThatCode(() -> bindAuthProperties(developmentDefault())).doesNotThrowAnyException();
  }

  @Test
  void should_bind_when_theResetUrlSchemeIsUpperCase() {
    // given / when / then: RFC 3986 §3.1 makes the scheme case-insensitive and §6.2.2.1 says
    // producers should lower-case it — should, not must, so "HTTPS://" is a legitimate value
    // somebody may well paste out of a browser or a runbook. Refusing it fails the deployment
    // at startup with a message about an absolute http(s) URL, next to a value that is one.
    assertThatCode(() -> bindAuthProperties("HTTPS://APP.REPRISE.IO/reset-password"))
        .doesNotThrowAnyException();
    assertThatCode(() -> bindAuthProperties("Http://localhost:5173/reset-password"))
        .doesNotThrowAnyException();
  }

  @Test
  void should_refuseToBind_when_theResetUrlCannotBeParsedAsAUri() {
    // given: values the ^https?://\S+$ guard admits and UriComponentsBuilder.fromUriString
    // refuses. The first is an internationalised host, which is an entirely ordinary thing for
    // this project's locale to be handed.
    //
    // Since the link is built rather than concatenated, that parse happens on every
    // /auth/password/forgot — and only on the branch that runs when the address HAS an account,
    // because requestReset is findByEmail(...).ifPresent(this::issueToken). So the endpoint
    // answers 500 to a member and 204 to a stranger: the membership oracle its own javadoc says
    // it exists to deny, with recovery silently dead at the same time and a context that
    // started perfectly clean. Presence and shape are not enough — what the runtime demands is
    // that the value can be parsed, so that is what has to be checked here.
    List<String> guardPasses =
        List.of(
            "https://çalışma.example/sifre-sifirla",
            "https://host/reset%zz",
            "https://exa|mple.com/x",
            "http://foo^bar/x",
            "https://a\\b/x",
            "https://host:notaport/x",
            "https://[::1/x");

    // when / then: at bind time, so the deployment fails to start and Spring's failure analyzer
    // names the property, the value and the file it came from
    for (String value : guardPasses) {
      assertThatThrownBy(() -> bindAuthProperties(value))
          .as(value)
          .hasMessageContaining("app.auth")
          .rootCause()
          .hasMessageContaining("resetUrl");
    }
  }

  @Test
  void should_bind_when_theResetUrlIsOneTheLinkBuilderCanUse() {
    // given / when / then: the shapes production may legitimately carry, so the new guard is not
    // simply a stricter way of failing. Each is run through the very pipeline
    // PasswordResetService.resetLink runs.
    for (String value :
        List.of(
            "https://app.reprise.io/reset-password",
            "https://app.reprise.io/reset-password?lang=en",
            "https://app.reprise.io/reset-password?next=%2Fhome",
            "https://app.reprise.io/#/reset-password",
            "HTTPS://APP.REPRISE.IO/reset-password",
            developmentDefault())) {
      assertThatCode(() -> bindAuthProperties(value)).as(value).doesNotThrowAnyException();
    }
  }

  @Test
  void should_stillRefuse_when_theResetUrlIsNotAnAbsoluteHttpUrl() {
    // given / when / then: the case-insensitive flag widens the scheme and nothing else — the
    // placeholder the test above turns on is still rejected, and so is a bare path
    assertThatThrownBy(() -> bindAuthProperties("${APP_RESET_URL}")).isNotNull();
    assertThatThrownBy(() -> bindAuthProperties("/reset-password")).isNotNull();
    assertThatThrownBy(() -> bindAuthProperties("ftp://app.reprise.io/reset")).isNotNull();
  }

  @Test
  void should_refuseToResolve_when_theMailHostVariableIsUnset() {
    // given: MailSenderPropertiesConfiguration is @ConditionalOnProperty("spring.mail.host"),
    // which goes through Environment.getProperty — strict, unlike the binder above
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("spring.mail.host", declaredIn("application-prod", "spring.mail.host"));

    // when / then
    assertThatThrownBy(() -> environment.getProperty("spring.mail.host"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("MAIL_HOST");
  }

  @Test
  void should_requireStartTls_when_theStarttlsVariablesAreUnset() {
    // given: the production declarations, resolved the way the configuration-properties binder
    // resolves them with nothing set. spring.mail.* is bound through @ConfigurationProperties,
    // so this is the lenient resolver again and a bare ${VAR} would arrive as its own text —
    // and that text goes straight into the Properties JavaMail reads.
    Properties mail = new Properties();
    mail.setProperty(STARTTLS_ENABLE, productionValueOf(STARTTLS_ENABLE));
    mail.setProperty(STARTTLS_REQUIRED, productionValueOf(STARTTLS_REQUIRED));

    // when / then: read by the class that will read it in production. Presence validation is
    // no use here — an unresolved placeholder is present, is not blank, and means "no": the
    // default in both of these calls is false, so anything that is not the word "true" leaves
    // the hop to the relay upgradeable-but-not-required, and an attacker who strips the
    // server's STARTTLS advertisement collects a single-use reset link in cleartext.
    assertThat(PropUtil.getBooleanProperty(mail, STARTTLS_REQUIRED, false))
        .as("mail.smtp.starttls.required, as JavaMail reads it with nothing configured")
        .isTrue();
    assertThat(PropUtil.getBooleanProperty(mail, STARTTLS_ENABLE, false)).isTrue();
  }

  @Test
  void should_fallBackToTheAuthenticatedAccount_when_theFromVariableIsUnset() {
    // given: SimpleMailMessage sets only to, subject and text -- SmtpEmailSender never calls
    // setFrom. JavaMail therefore fills the header itself, from mail.from, and with that
    // property absent it falls back to a local address like ubuntu@<container-id>, a domain
    // Gmail is not authoritative for and will refuse to relay. The failure is silent by
    // construction: send() is @Async precisely so an SMTP failure cannot become an HTTP
    // response, so a rejected password-reset mail surfaces only as someone never receiving one.
    //
    // The declaration falls back to the authenticated account rather than refusing to start,
    // because that address is the one value the relay is guaranteed to accept -- a deployment
    // that sets MAIL_USERNAME and leaves MAIL_FROM alone is configured, not half-configured.
    MockEnvironment environment =
        new MockEnvironment().withProperty("MAIL_USERNAME", "reprise@example.com");

    // when
    String from = environment.resolvePlaceholders(declaredIn("application-prod", key(MAIL_FROM)));

    // then
    assertThat(from).isEqualTo("reprise@example.com");
  }

  @Test
  void should_preferTheFromVariable_when_bothAreSet() {
    // given / when / then: an operator who names a From explicitly means it -- a Gmail alias, or
    // a no-reply address on a relay that permits one. The fallback exists to supply a sane
    // value, not to override a chosen one.
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("MAIL_USERNAME", "reprise@example.com")
            .withProperty("MAIL_FROM", "no-reply@example.com");

    assertThat(environment.resolvePlaceholders(declaredIn("application-prod", key(MAIL_FROM))))
        .isEqualTo("no-reply@example.com");
  }

  @Test
  void should_resolveToNothing_when_neitherFromNorUsernameIsSet() {
    // given / when / then: the one thing this must never do is hand JavaMail an unresolved
    // placeholder. spring.mail.properties.* is a Map<String, String> that Spring neither
    // converts nor validates, so the literal text "${MAIL_FROM}" would be accepted here and
    // then rejected by the relay as a malformed address -- silently, for the reason above.
    // Resolving to empty instead leaves JavaMail on its own fallback, which is no worse than
    // having no declaration at all.
    assertThat(asProductionBindsIt(declaredIn("application-prod", key(MAIL_FROM))))
        .doesNotContain("${")
        .isEmpty();
  }

  @Test
  void should_allowStartTlsToBeTurnedDown_when_theRelayCannotOfferIt() {
    // given: a deployment whose relay is on localhost and offers no TLS — the case the previous
    // `enable`-only setting existed for. Failing closed by default is only defensible if there
    // is a documented way to open it, or the next person edits the profile.
    MockEnvironment environment =
        new MockEnvironment().withProperty("MAIL_STARTTLS_REQUIRED", "false");
    Properties mail = new Properties();
    mail.setProperty(
        STARTTLS_REQUIRED,
        environment.resolvePlaceholders(declaredIn("application-prod", key(STARTTLS_REQUIRED))));

    // when / then
    assertThat(PropUtil.getBooleanProperty(mail, STARTTLS_REQUIRED, false)).isFalse();
  }

  @Test
  void should_refuseToResolve_when_theCorsOriginsVariableIsUnset() {
    // given: WebConfig reads this with @Value, whose resolution is strict and recurses into the
    // resolved value — so the unset variable is caught rather than passed through. Asserted
    // because that is a property of how the value is read, not of the yml: binding it leniently
    // instead would silently allow an origin called "${CORS_ALLOWED_ORIGINS}" and lock the real
    // frontend out.
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty(
                "app.cors.allowed-origins",
                declaredIn("application-prod", "app.cors.allowed-origins"));

    // when / then
    assertThatThrownBy(() -> environment.resolveRequiredPlaceholders("${app.cors.allowed-origins}"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("CORS_ALLOWED_ORIGINS");
  }

  @Test
  void should_keepTheDevelopmentDefault_when_theSettingIsOnlyForRunningLocally() {
    // given / when / then: the guards above are only meaningful because the base profile does
    // default these — it is the inheritance that is dangerous, not the defaults themselves
    assertThat(declaredIn("application", "app.auth.reset-url"))
        .isEqualTo("${APP_RESET_URL:" + developmentDefault() + "}");
  }

  /** The JavaMail key, as {@code SMTPTransport} spells it when it reads the property. */
  private static final String STARTTLS_ENABLE = "mail.smtp.starttls.enable";

  private static final String STARTTLS_REQUIRED = "mail.smtp.starttls.required";

  /** The JavaMail key {@code MimeMessage.saveChanges} consults when no From has been set. */
  private static final String MAIL_FROM = "mail.from";

  /** Where Spring's {@code MailProperties} passes an arbitrary JavaMail key through. */
  private static String key(String javaMailKey) {
    return "spring.mail.properties." + javaMailKey;
  }

  private static String productionValueOf(String javaMailKey) {
    return asProductionBindsIt(declaredIn("application-prod", key(javaMailKey)));
  }

  private static String developmentDefault() {
    return "http://localhost:5173/reset-password";
  }

  /** Binds {@link AuthProperties} exactly as the application context does, validation included. */
  private static AuthProperties bindAuthProperties(String resetUrl) {
    LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
    validator.afterPropertiesSet();
    MapConfigurationPropertySource source =
        new MapConfigurationPropertySource(
            Map.of(
                "app.auth.password-reset-ttl", "PT30M",
                "app.auth.reset-url", resetUrl,
                "app.auth.client-attempts", "5",
                "app.auth.client-window", "PT15M",
                "app.auth.account-attempts", "20",
                "app.auth.account-window", "PT15M",
                "app.auth.password-change-attempts", "5",
                "app.auth.password-change-window", "PT15M",
                "app.auth.refresh-token-retention", "P30D",
                "app.auth.reset-token-retention", "P7D"));
    return new Binder(source)
        .bind("app.auth", Bindable.of(AuthProperties.class), new ValidationBindHandler(validator))
        .get();
  }

  /**
   * What the binder makes of a declaration when the environment holds nothing at all — the same
   * resolver class {@code Binder.get(Environment)} installs, given no property sources. A bare
   * {@code ${VAR}} comes back as its own text; a {@code ${VAR:fallback}} comes back as the
   * fallback, which is how a re-introduced default is caught here rather than in production.
   */
  private static String asProductionBindsIt(String declared) {
    return String.valueOf(
        new PropertySourcesPlaceholdersResolver(new MutablePropertySources())
            .resolvePlaceholders(declared));
  }

  private static String declaredIn(String profile, String key) {
    try {
      List<PropertySource<?>> sources =
          new YamlPropertySourceLoader().load(profile, new ClassPathResource(profile + ".yml"));
      Object value = sources.getFirst().getProperty(key);
      assertThat(value).as("%s is not declared in %s.yml", key, profile).isNotNull();
      return String.valueOf(value);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
