package com.reprise.config;

import java.util.ArrayList;
import java.util.List;

import jakarta.annotation.PostConstruct;

import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

import lombok.RequiredArgsConstructor;

/**
 * Refuses to start when a boolean setting in the production configuration carries a value that is
 * not recognisably a boolean. A misconfigured relay must stop the container, not surface on the
 * first password-reset mail.
 *
 * <p>The driver is that <em>nothing else checks these</em>. {@code spring.mail.properties.*},
 * {@code spring.jpa.properties.*} and {@code spring.datasource.hikari.data-source-properties.*} are
 * declared as {@code Map<String, String>} / {@code Properties}, so Spring converts nothing and
 * validates nothing: the text is handed to JavaMail, Hibernate and the PostgreSQL driver, each of
 * which applies a rule of its own. {@code MAIL_STARTTLS_REQUIRED=yes} is therefore present,
 * non-blank, and read as <em>false</em> — the hop to the relay silently drops to opportunistic
 * STARTTLS and a single-use reset link goes out in cleartext to anyone who strips the server's
 * advertisement. A presence check passes on that value; so does a check that the variable is set.
 *
 * <p>The rules actually in play here are three, and they are not the same rule:
 *
 * <pre>
 *   PropUtil.getBoolean(Object, boolean)   branches on the DEFAULT the caller passed:
 *       def == false -> value.equalsIgnoreCase("true")     only "true" is true
 *       def == true  -> !value.equalsIgnoreCase("false")   only "false" is false
 *   Boolean.parseBoolean                   Hibernate and pgjdbc: only "true" is true
 *   &#64;ConditionalOnProperty (no havingValue) matches unless the value is literally "false",
 *                                          so springdoc.swagger-ui.enabled=no leaves the API
 *                                          explorer switched ON in production
 * </pre>
 *
 * <p>So {@code PropUtil} is <strong>not</strong> {@code Boolean.parseBoolean}, and which of its two
 * branches applies depends on the default the reading key passes — carrying one branch's rule
 * across to the next key gets it wrong in whichever direction that key points.
 *
 * <p>The check is deliberately <strong>not</strong> {@code Environment.getRequiredProperty(key,
 * Boolean.class)}. Spring's {@code StringToBooleanConverter} has a wider vocabulary than any of the
 * above and returns {@code true} for exactly {@code yes}, {@code on} and {@code 1} — precisely the
 * values JavaMail reads as {@code false}. A guard written that way would assert the hop is
 * protected where it is not, which is worse than no guard.
 *
 * <p>What is required instead sidesteps every vocabulary: the value must be the literal {@code
 * true} or {@code false}, in any case. Those are the only two values on which all of the readers
 * above agree, so the rule is the same for every key regardless of which reader consumes it and
 * regardless of the default that reader passes — the property a set-wide guard needs, and one that
 * survives a dependency upgrade quietly changing a reader underneath us.
 *
 * <p>Every boolean the production configuration declares is covered, not only the two that raised
 * the residual: a bespoke guard for one property would be inconsistent rather than thorough, and
 * the ones bound to a typed {@code boolean} cost nothing to include while removing the need for
 * anyone to re-derive which category a given key falls into. {@code BooleanPropertyGuardTest} reads
 * the set back out of the profiles, so adding a boolean and not guarding it fails the build.
 *
 * <p>{@code prod} only. That is where values arrive from the environment and from the Docker
 * secrets {@code application.yml} imports out of {@code /run/secrets/}; dev and test read committed
 * files, where a mistyped boolean is a code-review problem rather than a deployment one.
 */
@Configuration
@Profile("prod")
@RequiredArgsConstructor
class BooleanPropertyGuard {

  /**
   * Every boolean-valued property the production configuration declares. Held here rather than
   * discovered at startup so the set is reviewable in one place; kept honest by the test, which
   * fails if it drifts from the profiles in either direction.
   */
  static final List<String> GUARDED_PROPERTIES =
      List.of(
          "spring.mail.properties.mail.smtp.starttls.enable",
          "spring.mail.properties.mail.smtp.starttls.required",
          "spring.datasource.hikari.data-source-properties.logServerErrorDetail",
          "spring.jpa.properties.hibernate.order_inserts",
          "spring.jpa.properties.hibernate.order_updates",
          "spring.jpa.open-in-view",
          "spring.flyway.enabled",
          "spring.flyway.baseline-on-migrate",
          "spring.flyway.validate-on-migrate",
          "spring.jackson.datatype.datetime.write-dates-as-timestamps",
          "spring.threads.virtual.enabled",
          "server.compression.enabled",
          "management.endpoint.health.probes.enabled",
          "management.health.mail.enabled",
          "management.otlp.metrics.export.enabled",
          "springdoc.api-docs.enabled",
          "springdoc.swagger-ui.enabled",
          "app.catalog.seed-on-startup",
          "app.catalog.images.enabled",
          "app.features.mcp-write-tools");

  private final Environment environment;

  /**
   * The one predicate, applied to every guarded key. Stricter than any single reader's rule on
   * purpose — that is what makes it independent of which reader consumes the value.
   */
  static boolean isRecognisablyBoolean(String value) {
    return "true".equalsIgnoreCase(value) || "false".equalsIgnoreCase(value);
  }

  @PostConstruct
  void verifyEveryGuardedPropertyIsRecognisablyBoolean() {
    List<String> faults = new ArrayList<>();
    for (String key : GUARDED_PROPERTIES) {
      String value = environment.getProperty(key);
      if (value == null || value.isBlank()) {
        faults.add(key + " is not set");
      } else if (!isRecognisablyBoolean(value)) {
        faults.add(key + " is \"" + value + "\"");
      }
    }
    if (!faults.isEmpty()) {
      throw new IllegalStateException(
          "Boolean settings must be written as true or false: "
              + String.join("; ", faults)
              + ". These values are read by JavaMail, Hibernate, the PostgreSQL driver and Spring,"
              + " and those readers disagree about everything else — \"yes\" means true to one and"
              + " false to another, so mail.smtp.starttls.required=yes would silently downgrade the"
              + " hop to the SMTP relay. Write true or false.");
    }
  }
}
