package com.reprise.config;

import java.util.Arrays;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** CORS for the PWA. No origins configured means no cross-origin access at all. */
@Configuration
class WebConfig implements WebMvcConfigurer {

  private final String[] allowedOrigins;

  WebConfig(@Value("${app.cors.allowed-origins}") String[] allowedOrigins) {
    // Conversion trims each entry but keeps an empty one: "   " would be [""], an /api/** mapping
    // that refuses every cross-origin request, and a trailing comma would add "".
    this.allowedOrigins =
        Arrays.stream(allowedOrigins).filter(origin -> !origin.isBlank()).toArray(String[]::new);
  }

  @Override
  public void addCorsMappings(CorsRegistry registry) {
    if (allowedOrigins.length == 0) {
      return;
    }
    // No allowCredentials: the bearer token travels in a header the client sets itself,
    // never in a cookie, so credentialed CORS would only widen exposure for nothing.
    registry
        .addMapping("/api/**")
        .allowedOrigins(allowedOrigins)
        .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE")
        .allowedHeaders("*")
        .exposedHeaders("Location", "X-Request-Id");
  }
}
