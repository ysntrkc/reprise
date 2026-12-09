package com.reprise.exercise.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

import com.reprise.AbstractIntegrationTest;

/**
 * That the seed actually runs at startup, which is the one thing about it that cannot be
 * established by calling it: {@code CatalogSeedTest} drives {@code seedIfEmpty} directly, so
 * deleting {@code @EventListener} leaves that class green and leaves production serving an empty
 * catalogue until Sunday. The same silence {@code ScheduledJobsIT} exists to break for
 * {@code @Scheduled}.
 *
 * <p><b>Its own application context.</b> Inline properties are part of the context cache key, so
 * turning the seed on here turns it on nowhere else: no other test class can race this one, and the
 * shared context every other class uses still starts with the seed off.
 *
 * <p><b>The feed is a bean and never the network</b> (specification §2.5) — but a {@code @Primary}
 * bean rather than the {@code @MockitoBean} {@code CatalogImportJobIT} uses, because {@code
 * ApplicationReadyEvent} fires while the context is still being created. A mock is unstubbed until
 * {@code @BeforeEach}, by which time the seed has already read whatever the unstubbed mock
 * returned. Every real source in this context (free-exercise-db and wger) is pointed at a closed
 * port, because the seed imports each empty source and a live fetch finishing after this class
 * would race the next class's truncate.
 *
 * <p>{@code app.catalog.url} is pointed at a closed port for the same reason: if the override ever
 * stopped taking effect, this must fail on a refused connection rather than fetch four megabytes
 * from GitHub.
 */
@Import(CatalogSeedIT.AnEmptyCatalogueAndAFeedToFillIt.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestPropertySource(
    properties = {
      "app.catalog.seed-on-startup=true",
      "app.catalog.url=http://127.0.0.1:1/exercises.json",
      "app.catalog.wger-url=http://127.0.0.1:1/wger"
    })
class CatalogSeedIT extends AbstractIntegrationTest {

  /**
   * Counted down by the feed, so the wait below ends when the seed reads it rather than on time.
   */
  private static final CountDownLatch FEED_WAS_READ = new CountDownLatch(1);

  /** Whichever thread the seed ran on, recorded where the seed reaches rather than inferred. */
  private static final AtomicReference<Thread> IMPORTING_THREAD = new AtomicReference<>();

  private static final Duration TIMEOUT = Duration.ofSeconds(10);

  private static final List<CatalogEntry> FEED =
      List.of(
          FreeExerciseDbClient.toEntry(
              new CatalogRecord(
                  "Barbell_Squat",
                  "Barbell Squat",
                  "push",
                  "beginner",
                  "compound",
                  "barbell",
                  "strength",
                  List.of("quadriceps"),
                  List.of("glutes"),
                  List.of("Stand with the bar across your shoulders."),
                  List.of("Barbell_Squat/0.jpg"))));

  @TestConfiguration(proxyBeanMethods = false)
  static class AnEmptyCatalogueAndAFeedToFillIt {

    /**
     * The feed the seed reads, and an empty catalogue for it to read into.
     *
     * <p>Both are done here because both must be in place before {@code ApplicationReadyEvent}, and
     * a {@code @Bean} method runs during refresh, which is earlier. Live catalogue rows left behind
     * by whichever class ran before this one would otherwise send the seed down its "already has
     * rows" branch and time the latch out — a failure that would depend on nothing but suite order.
     *
     * <p>{@code @DependsOnDatabaseInitialization} states what the truncate needs: Flyway must have
     * run first, which is only in question when this class is the first in the suite to load a
     * context. Boot 3.5 already orders every {@code JdbcOperations} bean that way, so the
     * annotation states the requirement rather than creating it.
     */
    @Bean
    @Primary
    @DependsOnDatabaseInitialization
    ExerciseCatalogSource seedFeed(JdbcTemplate jdbc) {
      jdbc.execute("TRUNCATE TABLE exercises CASCADE");
      return new ExerciseCatalogSource() {
        @Override
        public com.reprise.exercise.ExerciseSource source() {
          return com.reprise.exercise.ExerciseSource.FREE_EXERCISE_DB;
        }

        @Override
        public List<CatalogEntry> fetch() {
          IMPORTING_THREAD.set(Thread.currentThread());
          FEED_WAS_READ.countDown();
          return FEED;
        }
      };
    }
  }

  @Autowired private JdbcTemplate jdbc;

  /**
   * The seeded row must not outlive this class: {@code ExerciseSearchIT} reads this table.
   *
   * <p>Once, after both tests, and not between them. The seed runs exactly once — at startup — so a
   * truncate after each test would leave whichever test JUnit ordered second reading an empty table
   * with nothing left to re-fill it. {@code PER_CLASS} is what lets {@code @AfterAll} use the
   * injected {@code JdbcTemplate}.
   */
  @AfterAll
  void emptyTheCatalogue() {
    jdbc.execute("TRUNCATE TABLE exercises CASCADE");
  }

  @Test
  void should_fillTheCatalogueFromTheFeed_when_theContextBecomesReady()
      throws InterruptedException {
    // given: a context that started with an empty catalogue and the seed switched on. Nothing in
    // this method triggers the import — it ran while the context was coming up.

    // when
    awaitTheSeed();

    // then: the rows land. The write itself is CatalogImportJobIT's subject; what is new here is
    // that a startup with no catalogue produces one without anybody asking.
    await()
        .atMost(TIMEOUT)
        .untilAsserted(() -> assertThat(catalogueNames()).containsExactly("Barbell Squat"));
  }

  @Test
  void should_importOffTheThreadThatPublishesTheEvent_when_theSeedRuns()
      throws InterruptedException {
    // given: without @Async the listener runs on the thread that publishes ApplicationReadyEvent,
    // which is this one — the context is built during test-instance creation, on the thread that
    // then runs the test methods. So an unreachable feed would spend CatalogConfig's thirty-second
    // read timeout inside SpringApplication.run.
    awaitTheSeed();

    // when / then
    assertThat(IMPORTING_THREAD.get()).isNotSameAs(Thread.currentThread());
  }

  /**
   * Waits for the seed to reach the feed. Awaited rather than slept on, and awaited in every test
   * because the latch does not care which of them runs first.
   */
  private void awaitTheSeed() throws InterruptedException {
    assertThat(FEED_WAS_READ.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS))
        .as("ApplicationReadyEvent must reach seedIfEmpty and get as far as the feed")
        .isTrue();
  }

  private List<String> catalogueNames() {
    return jdbc.queryForList(
        "SELECT name FROM exercises WHERE owner_id IS NULL AND deleted_at IS NULL", String.class);
  }
}
