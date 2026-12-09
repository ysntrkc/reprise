package com.reprise.exercise.catalog;

import java.net.http.HttpClient;
import java.time.Duration;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * The {@link RestClient} {@link FreeExerciseDbClient} fetches with, and the timeouts that keep a
 * slow feed from holding a scheduled thread indefinitely: neither the JDK's HTTP client nor Spring
 * imposes one by default, so without these a stalled connection would keep the weekly refresh
 * running until the next one was due.
 *
 * <p>Its own client, not an application-wide one. If a shared {@code RestClient} ever appears,
 * reusing it here means re-checking these two numbers first — a catalogue refresh nobody is waiting
 * for can afford thirty seconds; a request a user is waiting behind cannot.
 */
@Configuration
class CatalogConfig {

  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
  private static final Duration READ_TIMEOUT = Duration.ofSeconds(30);

  @Bean
  RestClient catalogRestClient(RestClient.Builder builder) {
    JdkClientHttpRequestFactory requestFactory =
        new JdkClientHttpRequestFactory(
            HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build());
    requestFactory.setReadTimeout(READ_TIMEOUT);
    return builder.requestFactory(requestFactory).build();
  }
}
