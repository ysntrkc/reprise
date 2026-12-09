package com.reprise.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.MapPropertySource;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;

/**
 * Pins how {@code app.cors.allowed-origins} becomes origins, through the conversion service the
 * application context uses: an empty value registers no mapping at all, and whitespace around each
 * comma is trimmed.
 */
class WebConfigTest {

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withInitializer(
              context ->
                  context
                      .getBeanFactory()
                      .setConversionService(ApplicationConversionService.getSharedInstance()))
          .withUserConfiguration(WebConfig.class);

  @Test
  void should_registerNoMapping_when_noOriginIsConfigured() {
    // Given / When / Then
    runner
        .withPropertyValues("app.cors.allowed-origins=")
        .run(context -> assertThat(mappings(context.getBean(WebConfig.class))).isEmpty());
  }

  @Test
  void should_trimEachOrigin_when_originsAreCommaSeparated() {
    // Given / When / Then
    runner
        .withPropertyValues("app.cors.allowed-origins=https://a.example, https://b.example")
        .run(
            context ->
                assertThat(
                        mappings(context.getBean(WebConfig.class))
                            .get("/api/**")
                            .getAllowedOrigins())
                    .containsExactly("https://a.example", "https://b.example"));
  }

  @Test
  void should_registerNoMapping_when_theValueIsOnlyWhitespace() {
    // Given / When / Then
    withRawValue("   ")
        .run(context -> assertThat(mappings(context.getBean(WebConfig.class))).isEmpty());
  }

  @Test
  void should_dropTheEmptyEntry_when_theListEndsInAComma() {
    // Given / When / Then
    withRawValue("https://a.example, https://b.example,")
        .run(
            context ->
                assertThat(
                        mappings(context.getBean(WebConfig.class))
                            .get("/api/**")
                            .getAllowedOrigins())
                    .containsExactly("https://a.example", "https://b.example"));
  }

  /**
   * {@code withPropertyValues} trims the value, so whitespace reaches the binding only this way.
   */
  private ApplicationContextRunner withRawValue(String value) {
    return runner.withInitializer(
        context ->
            context
                .getEnvironment()
                .getPropertySources()
                .addFirst(new MapPropertySource("raw", Map.of("app.cors.allowed-origins", value))));
  }

  private static Map<String, CorsConfiguration> mappings(WebConfig config) {
    ExposedCorsRegistry registry = new ExposedCorsRegistry();
    config.addCorsMappings(registry);
    return registry.configurations();
  }

  /** {@link CorsRegistry#getCorsConfigurations} is protected; a subclass is how a test reads it. */
  private static final class ExposedCorsRegistry extends CorsRegistry {
    Map<String, CorsConfiguration> configurations() {
      return getCorsConfigurations();
    }
  }
}
