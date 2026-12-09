package com.reprise.security;

import java.time.Duration;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * {@code bootstrapInviteCode} is intentionally nullable: a deployment that already has an
 * administrator does not need one, and the service refuses it as soon as any account exists.
 *
 * <p>{@code resetUrl} is not: it is the address of the page a recovery email sends people to, and a
 * deployment that cannot supply one has no working recovery. It lives here rather than on a
 * {@code @Value} field so that every {@code app.auth} setting is bound in one place and reaches its
 * service through the constructor.
 *
 * <p>The pattern is case-insensitive because RFC 3986 §3.1 makes the scheme so: §6.2.2.1 says a
 * producer <em>should</em> lower-case it, not that it must, and {@code HTTPS://} is exactly the
 * shape a value pasted out of a runbook takes. Case-sensitively it refused a legitimate address
 * with a message complaining that it was not an absolute http(s) URL. The flag widens the scheme
 * and nothing else — the placeholder below is still rejected, and so is a bare path.
 *
 * <p>The two constraints on it are the part that matters, and {@code @NotBlank} alone would not do:
 * this binder resolves placeholders <em>leniently</em> — {@code
 * PropertySourcesPlaceholdersResolver} is built with {@code ignoreUnresolvablePlaceholders = true}
 * — so an unset {@code APP_RESET_URL} arrives as the literal text {@code ${APP_RESET_URL}}, which
 * is not blank and would sail through. That is the same trap {@code JwtService} guards against for
 * {@code JWT_SECRET}, and it bites harder here: a deployment that forgot the variable would start
 * clean, answer 204, and mail every user a link to nowhere. Requiring an absolute http(s) URL
 * rejects the placeholder at bind time, and Spring's failure analyzer then names the property, the
 * value and the file and line it came from.
 *
 * <p>{@link ParseableUrl} is the second, and it covers what the first cannot. An earlier version of
 * this paragraph argued that a pattern sufficed because "nothing downstream ever parses this value,
 * it is simply pasted into an email". That stopped being true the moment the reset link began to be
 * <em>built</em> rather than concatenated: the parse now happens per request, on the branch that
 * runs only for an address that has an account, so a value this pattern admits and {@code
 * UriComponentsBuilder} refuses turns the endpoint into a membership oracle. Both constraints are
 * needed and neither implies the other — the pattern rejects the placeholder, which parses fine;
 * the parse rejects an internationalised host, which matches the pattern.
 *
 * <p>{@code clientAttempts}/{@code clientWindow} bound the requests one client address may spend;
 * {@code accountAttempts}/{@code accountWindow} bound the requests one submitted email address may
 * have spent against it, from anywhere. The second is deliberately the more generous of the two —
 * see {@code AuthRateLimiter.checkAccount} for why a tight per-account budget would be a
 * denial-of-service switch rather than a second brute-force limit. {@code
 * passwordChangeAttempts}/{@code passwordChangeWindow} bound {@code PUT /users/me/password}, which
 * is keyed on the authenticated caller's id rather than on either of those. Every attempts value is
 * a primitive with no default, so a deployment that removes one from {@code application.yml} fails
 * {@code @Min(1)} at bind time rather than starting with a limit of zero.
 *
 * <p>{@code refreshTokenRetention}/{@code resetTokenRetention} are how long {@code
 * AuthTokenCleanupJob} keeps a token row <em>after</em> it expires. They are retention promises
 * rather than cleanup conveniences — the refresh window is how long reuse of a stolen generation
 * stays detectable — so the two repository methods carry the argument for each value and this is
 * only where they are bound.
 *
 * <p>One {@code app.auth} key is deliberately <em>not</em> here: {@code
 * app.auth.token-cleanup-cron}. {@code @Scheduled} takes its expression from an annotation
 * attribute, resolved by the context's embedded value resolver, which knows about the environment
 * and nothing about a bound record — so a component here could not feed it and would be a value
 * nothing reads. That resolver is the strict one, so an unset key fails startup by itself and needs
 * none of the guarding the lenient binder above does.
 *
 * <p>Not comparable to {@code spring.mail.host} next to it in the same profile: that one is read
 * through {@code @ConditionalOnProperty}, i.e. {@code Environment.getProperty}, which resolves
 * strictly and throws on its own. Only values bound through {@code @ConfigurationProperties} need
 * this.
 */
@Validated
@ConfigurationProperties(prefix = "app.auth")
public record AuthProperties(
    String bootstrapInviteCode,
    @NotNull Duration passwordResetTtl,
    @NotBlank
        @Pattern(
            regexp = "^https?://\\S+$",
            flags = Pattern.Flag.CASE_INSENSITIVE,
            message = "must be an absolute http(s) URL — check that APP_RESET_URL is set")
        @ParseableUrl(
            message =
                "must be a URL a reset link can be built from — check APP_RESET_URL for an"
                    + " internationalised host, a stray character or a bad percent-escape")
        String resetUrl,
    @Min(1) int clientAttempts,
    @NotNull Duration clientWindow,
    @Min(1) int accountAttempts,
    @NotNull Duration accountWindow,
    @Min(1) int passwordChangeAttempts,
    @NotNull Duration passwordChangeWindow,
    @NotNull Duration refreshTokenRetention,
    @NotNull Duration resetTokenRetention) {

  /**
   * Written out for the reason {@code JwtProperties} gives: a record prints every component it has,
   * and {@code bootstrapInviteCode} admits the first administrator of an empty deployment
   * (constraint 17). Everything else here is a limit or a window and is printed as it is.
   *
   * <p>Masked whether or not one is configured, so the rendering does not answer "does this
   * deployment still have an open bootstrap seat?" — the one thing the value is worth guessing at.
   *
   * <p>A component added to this record must be added here too, or it will not appear at all. That
   * hazard is the price of the redaction and it is guarded rather than merely disclosed: {@code
   * AuthPropertiesTest} walks {@code getRecordComponents()} and fails on any name this string does
   * not mention.
   */
  @Override
  public String toString() {
    return ("AuthProperties[bootstrapInviteCode=****, passwordResetTtl=%s, resetUrl=%s,"
            + " clientAttempts=%d, clientWindow=%s, accountAttempts=%d, accountWindow=%s,"
            + " passwordChangeAttempts=%d, passwordChangeWindow=%s, refreshTokenRetention=%s,"
            + " resetTokenRetention=%s]")
        .formatted(
            passwordResetTtl,
            resetUrl,
            clientAttempts,
            clientWindow,
            accountAttempts,
            accountWindow,
            passwordChangeAttempts,
            passwordChangeWindow,
            refreshTokenRetention,
            resetTokenRetention);
  }
}
