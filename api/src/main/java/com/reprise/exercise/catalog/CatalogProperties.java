package com.reprise.exercise.catalog;

import java.net.URI;

import jakarta.validation.constraints.NotNull;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Where the feed lives.
 *
 * <p>The refresh cron is deliberately absent: {@code @Scheduled} resolves an annotation attribute
 * through the context's embedded value resolver, which knows about the environment and nothing
 * about a bound record. It stays in {@code application.yml} as {@code app.catalog.refresh-cron},
 * exactly as {@code app.auth.token-cleanup-cron} does. A key under this prefix that no component
 * matches is ignored rather than rejected, so its presence there costs this record nothing.
 *
 * <p>{@code URI} rather than {@code String}: this binder resolves placeholders leniently, so an
 * unset {@code ${…}} arrives as its own literal text and would pass {@code @NotBlank} — the same
 * trap {@code AuthProperties.resetUrl} documents. It is not a valid URI, so the conversion fails at
 * bind time and Spring's failure analyzer names the property and the file it came from.
 *
 * <p>Package-private: nothing outside this package reads it, and the
 * {@code @ConfigurationPropertiesScan} on {@code RepriseApplication} registers it either way.
 *
 * @param wgerUrl paged wger exerciseinfo endpoint; bound as a URI for the same reason as url
 * @param seedOnStartup whether {@code CatalogImportJob.seedIfEmpty} imports when it finds the
 *     catalogue empty. A bound property rather than a {@code @ConditionalOnProperty} on that
 *     listener, which would compile there and condition nothing — see it for why. Set to {@code
 *     false} by the test profile: an asynchronous import at startup would race every integration
 *     test's own fixtures.
 */
@Validated
@ConfigurationProperties(prefix = "app.catalog")
record CatalogProperties(@NotNull URI url, @NotNull URI wgerUrl, boolean seedOnStartup) {}
