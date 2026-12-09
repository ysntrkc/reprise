package com.reprise.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.reprise.AbstractIntegrationTest;

/**
 * The one test in the suite that runs a real servlet container, because the question it asks cannot
 * be asked of MockMvc: MockMvc dispatches straight to the {@code DispatcherServlet}, so neither
 * Tomcat's {@code RemoteIpValve} nor Spring's {@code ForwardedHeaderFilter} is in the path and
 * {@code getRemoteAddr()} is simply whatever the test set.
 *
 * <p>The strategy under test is read out of {@code application-prod.yml} rather than declared here.
 * That is the whole point: the limiter's per-address window is only worth anything if the address
 * production derives is the caller's, and this file is the only thing standing between that setting
 * and a silent downgrade. A test that pinned its own value would keep passing while production
 * changed underneath it.
 *
 * <p>It takes both tests below to pin that value, and neither on its own is enough. The first
 * dresses one caller up behind six different spoofed prefixes, which {@code framework} would read
 * as six callers — so it rejects {@code framework}. Every request in it shares one peer and one
 * suffix, though, so {@code none} — which ignores the header and keys everything on the peer —
 * lands all six in a single bucket and answers exactly the same statuses. The second test is the
 * one that rejects {@code none}: two callers, one peer, and a budget each.
 *
 * <p>Why the value must be {@code native} and not {@code framework}: Spring's filter takes the
 * <em>first</em> {@code X-Forwarded-For} entry, so it is spoof-proof only while the proxy replaces
 * the header. Caddy does replace it — but only with {@code trusted_proxies} unset, only since 2.5,
 * and the deployment pins the floating {@code caddy:2-alpine} tag. Tomcat's valve walks the header
 * right-to-left instead, discarding entries that match {@code server.tomcat.remoteip.internal-
 * proxies} and stopping at the first that does not, which lands on the caller under a proxy that
 * replaces and under one that appends alike.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
class ForwardedClientIpIT extends AbstractIntegrationTest {

  /** Not RFC1918, so the valve stops at it rather than treating it as another proxy hop. */
  private static final String CALLER = "203.0.113.10";

  /**
   * Two more of the same, for the second test. Addresses of their own because the limiter is a
   * singleton in a context this class shares between its tests, its window outlives the run, and
   * nothing resets it — the same reason {@code AbstractIntegrationTest#asClient} exists.
   */
  private static final String ONE_CALLER = "203.0.113.20";

  private static final String ANOTHER_CALLER = "203.0.113.21";

  private static final String BODY = loginAs("nobody@example.com");

  /**
   * A second submitted address for the second test. The account counter is twenty per fifteen
   * minutes and is keyed on what the body carries, so seven more attempts under {@code
   * nobody@example.com} would be spending the first test's budget rather than its own.
   */
  private static final String OTHER_BODY = loginAs("no-one@example.com");

  @Autowired private TestRestTemplate restTemplate;

  @DynamicPropertySource
  static void useWhateverProductionUses(DynamicPropertyRegistry registry) {
    registry.add("server.forward-headers-strategy", ForwardedClientIpIT::productionStrategy);
  }

  @Test
  void should_countEveryAttemptAgainstOneCaller_when_theForwardedHeaderIsPrefixedWithJunk() {
    // given: an attacker who knows the app is behind a proxy and prepends a different address to
    // X-Forwarded-For on every request. Under a strategy that reads the header left-to-right each
    // of these is a brand-new client with a brand-new budget, and the limit buys nothing at all.

    // when: six attempts, six different spoofed prefixes, one real caller
    List<HttpStatus> statuses =
        List.of(
            attempt("198.51.100.1"),
            attempt("198.51.100.2"),
            attempt("198.51.100.3"),
            attempt("198.51.100.4"),
            attempt("198.51.100.5"),
            attempt("198.51.100.6"));

    // then: the prefix is ignored and all six land in the caller's single window
    assertThat(statuses.subList(0, 5))
        .as("the first five are ordinary rejected credentials")
        .containsOnly(HttpStatus.UNAUTHORIZED);
    assertThat(statuses.get(5))
        .as("the sixth is over the limit, however the header was dressed up")
        .isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
  }

  @Test
  void should_countTwoForwardedCallersApart_when_theyReachTheApplicationThroughOneProxy() {
    // given: two ordinary callers behind the same reverse proxy. Every request below leaves the
    // same socket — TestRestTemplate's own — so the peer address is identical for all seven and
    // the only thing telling the two apart is the forwarded header. Under `none` the peer IS the
    // key, both callers share one window of five, and the last request here is the seventh
    // against it.

    // when: the first caller spends its whole window
    for (int attempt = 0; attempt < 5; attempt++) {
      assertThat(attemptFrom(ONE_CALLER))
          .as("attempt %d of the first caller's five", attempt + 1)
          .isEqualTo(HttpStatus.UNAUTHORIZED);
    }
    assertThat(attemptFrom(ONE_CALLER))
        .as("the first caller's sixth")
        .isEqualTo(HttpStatus.TOO_MANY_REQUESTS);

    // then: the second caller has not spent anything and is served
    assertThat(attemptFrom(ANOTHER_CALLER))
        .as("a second caller behind the same proxy must not inherit the first caller's window")
        .isEqualTo(HttpStatus.UNAUTHORIZED);
  }

  private HttpStatus attempt(String spoofed) {
    return post(spoofed + ", " + CALLER, BODY);
  }

  private HttpStatus attemptFrom(String caller) {
    return post(caller, OTHER_BODY);
  }

  private HttpStatus post(String forwardedFor, String body) {
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.APPLICATION_JSON);
    headers.add("X-Forwarded-For", forwardedFor);
    return HttpStatus.valueOf(
        restTemplate
            .exchange(
                "/api/v1/auth/login",
                HttpMethod.POST,
                new HttpEntity<>(body, headers),
                String.class)
            .getStatusCode()
            .value());
  }

  private static String loginAs(String email) {
    return "{\"email\":\"" + email + "\",\"password\":\"wrong-password\"}";
  }

  private static String productionStrategy() {
    try {
      List<PropertySource<?>> sources =
          new YamlPropertySourceLoader()
              .load("application-prod", new ClassPathResource("application-prod.yml"));
      return String.valueOf(sources.getFirst().getProperty("server.forward-headers-strategy"));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
