package com.reprise;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.reprise.common.util.UuidV7;
import com.reprise.fixture.TestDataFixture;

/**
 * Base class for every integration test. One PostgreSQL container is shared by the whole suite:
 * starting one per class would dominate the runtime.
 *
 * <p>Deliberately <em>not</em> annotated with {@code @Testcontainers}, and the field is
 * deliberately not a {@code @Container}. That extension stops a static container in {@code
 * afterAll}, but Spring reuses its cached application context across test classes, so the second
 * class to run would keep a DataSource pointing at a container that no longer exists and fail with
 * "Connection refused". Letting Spring Boot own the lifecycle through {@link ServiceConnection}
 * keeps the container alive for exactly as long as the context that describes it.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(AbstractIntegrationTest.PerTestClassClientAddress.class)
public abstract class AbstractIntegrationTest {

  @ServiceConnection
  static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18-alpine");

  private static final Map<String, Integer> CLIENT_SLOTS = new ConcurrentHashMap<>();
  private static final AtomicInteger NEXT_SLOT = new AtomicInteger();

  /**
   * Which test class is running, read by the default request below. Deliberately a plain field and
   * not a {@code ThreadLocal}: a {@code ThreadLocal} is empty on every thread except the one that
   * ran the {@code @BeforeEach}, and nothing promises a request is built on it. A plain field is
   * correct because the suite runs one test class at a time; {@code volatile} so a request built on
   * another thread reads the write rather than a stale value.
   */
  private static volatile Class<?> currentTestClass;

  /**
   * Every MockMvc request in this suite is stamped with an address belonging to the running test
   * class, whether or not it asks. This is that stamping, and it is structural on purpose — see
   * {@link #asClient(int)} for the trap it removes, which cost this branch two rounds of debugging
   * while remembering to stamp was left to whoever wrote the next test.
   *
   * <p>Wired through {@code @Import} on this class rather than a nested {@code @TestConfiguration}
   * of each test: Boot's {@code ImportsContextCustomizerFactory} resolves {@code @Import} through
   * {@code TestContextAnnotationUtils}, which walks the class hierarchy, so declaring it here
   * reaches every subclass. The key it derives is this class either way, so all the contexts that
   * would have been cached together still are.
   *
   * <p>The address has to be resolved when the request is built and not when the bean is: {@code
   * MockMvc} is one singleton in a context several test classes share, so a default fixed at build
   * time would hand all of them whichever class happened to load the context. {@code
   * DefaultClientAddressPeerIT} is the assertion that says so.
   */
  @TestConfiguration(proxyBeanMethods = false)
  static class PerTestClassClientAddress {

    @Bean
    MockMvcBuilderCustomizer stampTheRunningTestClassAddress() {
      return builder ->
          builder.defaultRequest(
              get("/")
                  .with(
                      request -> {
                        Class<?> running = currentTestClass;
                        if (running != null) {
                          request.setRemoteAddr(addressOf(running, 0));
                        }
                        return request;
                      }));
    }
  }

  @BeforeEach
  final void nameTheRunningTestClass() {
    // Superclass @BeforeEach methods run before the subclass's, so the address is in place before
    // any fixture a test class sets up can send a request.
    currentTestClass = getClass();
  }

  @Autowired private JdbcTemplate jdbc;

  /**
   * A user, a session and the exercises and sets beneath it, built directly against the database —
   * for a test that needs the tree already in place rather than composing it through the write path
   * under test. {@link TestDataFixture} is constructed fresh per test so nothing it built for one
   * test can be reused, mutated or shared by another.
   */
  protected TestDataFixture fixture;

  @BeforeEach
  final void initFixture() {
    fixture = new TestDataFixture(jdbc);
  }

  /**
   * Names a <em>second</em> caller within one test class. The first — caller 0 — is already the
   * default on every request, so a test needs this only to prove that one address being throttled
   * leaves another untouched.
   *
   * <p>The endpoints counted per client address are four, and the list is exhaustive as of this
   * writing: {@code /api/v1/auth/login}, {@code /api/v1/auth/register}, {@code
   * /api/v1/auth/password/forgot} and {@code /api/v1/auth/password/reset}. {@code PUT
   * /api/v1/users/me/password} is counted too, but per authenticated user id rather than per
   * address, so neither this method nor the default does anything for it — a test that needs
   * headroom there gives each case an account of its own instead.
   *
   * <p>{@code AuthRateLimiter} is a singleton in a context the test framework caches and shares
   * across test classes, its window is fifteen minutes of a real {@code Clock.systemUTC()} — longer
   * than any suite run — and nothing resets it between classes. So every class that logged in from
   * MockMvc's default {@code 127.0.0.1} was spending from one shared budget of five: the fourth
   * such class to be written turned some unrelated test into an order-dependent 429 that nobody
   * asked for, in whichever class happened to run last. That is what the default address removes,
   * in both directions — a class can neither be starved by its predecessors nor starve its
   * successors. It cost this branch two rounds of debugging while it was opt-in: {@code
   * AuthRegistrationIT} once sent thirteen unstamped registrations and turned seven of its own
   * tests into 429s the first time the full suite ran.
   *
   * <p>Addresses are handed out sequentially per class rather than hashed from the class name, so
   * two classes cannot silently collide. They are inside {@code 10/8} so nobody mistakes one for a
   * real address.
   *
   * <p><strong>There is a second shared budget neither this nor the default can isolate.</strong>
   * The limiter also counts per <em>submitted</em> email address — {@code
   * app.auth.account-attempts}, twenty per fifteen minutes — and that key comes out of the request
   * body, where a post-processor cannot reach it. A class that sends more than twenty requests
   * carrying one address, across all its tests together, will meet a 429 in whichever test happens
   * to run last. Either keep the total under the budget or give each test an address of its own;
   * overriding the property instead buys a context of its own, which is a real cost. {@code
   * AccountRateLimitIT} pays it deliberately.
   *
   * @param caller distinguishes several callers within one class
   */
  protected final RequestPostProcessor asClient(int caller) {
    String address = clientAddress(caller);
    return request -> {
      request.setRemoteAddr(address);
      return request;
    };
  }

  /** The address {@link #asClient(int)} stamps, for assertions that need to name it. */
  protected final String clientAddress(int caller) {
    return addressOf(getClass(), caller);
  }

  /**
   * The same address, named by test class rather than by {@code this} — which is what the default
   * request above needs, being asked for an address while no test instance is in scope.
   */
  private static String addressOf(Class<?> testClass, int caller) {
    int slot =
        CLIENT_SLOTS.computeIfAbsent(testClass.getName(), name -> NEXT_SLOT.getAndIncrement());
    return "10.%d.%d.%d".formatted(slot / 256 % 256, slot % 256, caller & 0xFF);
  }

  /**
   * An {@code @example.com} address that cannot collide with a literal used by another test class,
   * or with itself across two calls. {@code users.email} is unique, and a fixed literal is a
   * collision waiting for a non-{@code @Transactional} test class whose rows outlive the test — the
   * shared Testcontainers instance this class documents above keeps every row any such class writes
   * for the rest of the run. {@code local} is kept as a readable prefix only; the id after it is
   * what actually guarantees uniqueness.
   */
  protected final String uniqueEmail(String local) {
    return local + "-" + UuidV7.generate() + "@example.com";
  }
}
