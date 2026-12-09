package com.reprise.exercise.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.reprise.AbstractIntegrationTest;
import com.reprise.common.util.UuidV7;

/**
 * An enabled mirror is a bean, runs at startup, and fetches through the fetcher bean and never the
 * network. The catalogue is empty at startup (the seed is off in the test profile), so the startup
 * run has nothing to fetch; the routing to the fetcher is proven by a seeded live row and an
 * explicit refresh.
 */
@TestPropertySource(properties = "app.catalog.images.enabled=true")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ExerciseImageWiringIT extends AbstractIntegrationTest {

  private static final String NAME = "Barbell_Squat/0.jpg";

  @TempDir static Path imageDir;

  @DynamicPropertySource
  static void imageDirectory(DynamicPropertyRegistry registry) {
    registry.add("app.catalog.images.dir", () -> imageDir.toString());
  }

  @MockitoBean private ExerciseImageFetcher fetcher;

  @Autowired private ExerciseImageMirror mirror;
  @Autowired private ExerciseImageProperties properties;
  @Autowired private JdbcTemplate jdbc;

  @BeforeEach
  void emptyTheSystemBefore() {
    emptyTheSystem();
  }

  @AfterEach
  void emptyTheSystemAfter() {
    emptyTheSystem();
  }

  private void emptyTheSystem() {
    jdbc.execute("TRUNCATE TABLE users CASCADE");
    jdbc.execute("DELETE FROM exercises");
  }

  private void insertLiveFreeExercise(String imagePath) {
    UUID id = UuidV7.generate();
    String name = "Exercise " + id;
    Timestamp stamp = Timestamp.from(Instant.parse("2026-01-01T00:00:00Z"));
    jdbc.update(
        "INSERT INTO exercises (id, external_id, name, name_normalized, source, image_paths, "
            + "version, created_at, updated_at) "
            + "VALUES (?, ?, ?, ?, 'FREE_EXERCISE_DB', ?::text[], 0, ?, ?)",
        id,
        "ext-" + id,
        name,
        name.toLowerCase(),
        "{" + imagePath + "}",
        stamp,
        stamp);
  }

  @Test
  @Order(3)
  void should_bindTheConfiguredProperties_when_theContextStarts() {
    assertThat(properties.enabled()).isTrue();
    assertThat(properties.dir()).isEqualTo(imageDir);
  }

  /** First on purpose: only the startup listener can have produced a result before it runs. */
  @Test
  @Order(1)
  void should_runTheMirrorAtStartup_when_enabled() throws InterruptedException {
    long deadline = System.nanoTime() + 5_000_000_000L;
    while (mirror.lastResult().isEmpty() && System.nanoTime() < deadline) {
      Thread.sleep(50);
    }

    assertThat(mirror.lastResult()).isPresent();
    assertThat(mirror.lastResult().get().stopped()).isFalse();
  }

  @Test
  @Order(2)
  void should_fetchThroughTheFetcherBean_when_aLiveRowNamesAnImage() throws Exception {
    // Given a live free-exercise-db row with an image and a fetcher that writes bytes
    insertLiveFreeExercise(NAME);
    given(fetcher.fetch(eq(NAME), any()))
        .willAnswer(
            call -> {
              Path part = call.getArgument(1);
              Files.write(part, new byte[] {1, 2, 3});
              return 3L;
            });

    // When the mirror refreshes (a run already in flight picks the row up on its next round)
    mirror.refresh();

    // Then the mocked fetcher was asked for that name and the file landed in the image directory
    verify(fetcher, timeout(5000)).fetch(eq(NAME), any());
    long deadline = System.nanoTime() + 5_000_000_000L;
    while (!Files.exists(imageDir.resolve(NAME)) && System.nanoTime() < deadline) {
      Thread.sleep(50);
    }
    assertThat(imageDir.resolve(NAME)).exists();
  }
}
