package com.reprise.config;

import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.customizers.PropertyCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.reprise.symptom.SymptomEntryPayload;
import com.reprise.symptom.SymptomIssuePayload;

import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;

/** Describes controller routes and the typed payloads carried inside free-form sync messages. */
@Configuration
class OpenApiConfig {

  @Bean
  OpenAPI repriseOpenApi() {
    return new OpenAPI()
        .info(
            new Info()
                .title("Reprise API")
                .version("v1")
                .description("Offline-first workout logging. Not a medical device."));
  }

  /**
   * Publishes the symptom payload records as named schemas. Sync carries them inside a free-form
   * {@code JsonNode}, so no route references them, and springdoc's {@code
   * remove-broken-reference-definitions} pass drops every unreferenced schema from the document.
   * Components set on the {@link #repriseOpenApi} bean are removed by that pass; a customizer runs
   * after it, which is why the registration lives here.
   */
  @Bean
  OpenApiCustomizer symptomPayloadSchemas() {
    return openApi -> {
      if (openApi.getComponents() == null) {
        openApi.setComponents(new Components());
      }
      Components components = openApi.getComponents();
      ModelConverters converters = ModelConverters.getInstance();
      converters.readAll(SymptomEntryPayload.class).forEach(components::addSchemas);
      converters.readAll(SymptomIssuePayload.class).forEach(components::addSchemas);
    };
  }

  /**
   * Publishes {@code @Positive} as {@code exclusiveMinimum: 0}; see {@link OpenApiNumericBounds}.
   */
  @Bean
  PropertyCustomizer positiveBodyProperties() {
    return OpenApiNumericBounds::positive;
  }

  /** Covers {@code List<@Positive ...>} items, which the property hook cannot see. */
  @Bean
  OpenApiCustomizer positiveCollectionItems() {
    return OpenApiNumericBounds::apply;
  }
}
