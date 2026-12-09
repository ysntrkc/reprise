package com.reprise.exercise.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.reprise.exercise.CatalogueImageNames;

class ExerciseImageMirrorTest {

  @TempDir Path dir;

  private final CatalogueImageNames service = mock(CatalogueImageNames.class);
  private final FakeFetcher fetcher = new FakeFetcher();

  @BeforeEach
  void names() {
    when(service.liveImagePaths()).thenReturn(List.of("A/0.jpg", "B/0.jpg"));
  }

  private ExerciseImageMirror mirror(boolean enabled) {
    return new ExerciseImageMirror(
        new ExerciseImageProperties(
            enabled, URI.create("https://img.test/exercises/"), dir, 2_097_152),
        service,
        fetcher);
  }

  private String read(String name) throws IOException {
    return Files.readString(dir.resolve(name));
  }

  private long partFiles() throws IOException {
    try (var walk = Files.walk(dir)) {
      return walk.filter(p -> p.getFileName().toString().endsWith(".part")).count();
    }
  }

  @Test
  void should_fetchMissingFiles_when_run() throws Exception {
    // Given two live names and nothing on disk
    ExerciseImageMirror mirror = mirror(true);

    // When the mirror refreshes
    mirror.refresh();

    // Then both files hold the fake's bytes and the tally says so
    assertThat(read("A/0.jpg")).isEqualTo("jpg:A/0.jpg");
    assertThat(read("B/0.jpg")).isEqualTo("jpg:B/0.jpg");
    assertThat(mirror.lastResult())
        .contains(
            new ExerciseImageMirror.Result(
                2, 0, 0, 0, "jpg:A/0.jpg".length() + "jpg:B/0.jpg".length(), false));
  }

  @Test
  void should_skipExistingFiles_when_runAgain() {
    // Given a mirror that has already fetched both
    ExerciseImageMirror mirror = mirror(true);
    mirror.refresh();
    fetcher.requested.clear();

    // When it runs again
    mirror.refresh();

    // Then nothing is fetched and both are counted as skipped
    assertThat(fetcher.requested).isEmpty();
    assertThat(mirror.lastResult().orElseThrow().skipped()).isEqualTo(2);
    assertThat(mirror.lastResult().orElseThrow().fetched()).isZero();
  }

  @Test
  void should_countAndContinue_when_oneFetchFails() throws Exception {
    // Given the first name fails remotely
    fetcher.remoteFailure.add("A/0.jpg");
    ExerciseImageMirror mirror = mirror(true);

    // When the mirror refreshes
    mirror.refresh();

    // Then the second is still fetched, the failure is counted and no .part is left
    ExerciseImageMirror.Result result = mirror.lastResult().orElseThrow();
    assertThat(result.failed()).isEqualTo(1);
    assertThat(result.fetched()).isEqualTo(1);
    assertThat(result.stopped()).isFalse();
    assertThat(Files.exists(dir.resolve("A/0.jpg"))).isFalse();
    assertThat(read("B/0.jpg")).isEqualTo("jpg:B/0.jpg");
    assertThat(partFiles()).isZero();
  }

  @Test
  void should_stopTheRun_when_localWriteFails() throws Exception {
    // Given the first name fails with a local I/O error
    fetcher.localFailure.add("A/0.jpg");
    ExerciseImageMirror mirror = mirror(true);

    // When the mirror refreshes
    mirror.refresh();

    // Then the second is never requested, the run says it stopped and no .part is left
    assertThat(fetcher.requested).containsExactly("A/0.jpg");
    assertThat(mirror.lastResult().orElseThrow().stopped()).isTrue();
    assertThat(partFiles()).isZero();
  }

  @Test
  void should_stopTheRun_when_theThreadIsInterrupted() {
    // Given the thread is interrupted while the first file is being fetched
    fetcher.interruptAfter.add("A/0.jpg");
    ExerciseImageMirror mirror = mirror(true);

    try {
      // When the mirror refreshes
      mirror.refresh();

      // Then the finished file counts, the second is never requested and the run says it stopped
      assertThat(fetcher.requested).containsExactly("A/0.jpg");
      ExerciseImageMirror.Result result = mirror.lastResult().orElseThrow();
      assertThat(result.fetched()).isEqualTo(1);
      assertThat(result.failed()).isZero();
      assertThat(result.stopped()).isTrue();
    } finally {
      Thread.interrupted();
    }
  }

  @Test
  void should_rejectAndNeverFetch_when_nameIsNotAllowed() {
    // Given a live name that tries to climb out of the volume
    when(service.liveImagePaths()).thenReturn(List.of("../evil/0.jpg"));
    ExerciseImageMirror mirror = mirror(true);

    // When the mirror refreshes
    mirror.refresh();

    // Then it is rejected and the fetcher never saw it
    assertThat(mirror.lastResult().orElseThrow().rejected()).isEqualTo(1);
    assertThat(fetcher.requested).isEmpty();
  }

  @Test
  void should_refuseTarget_when_parentIsSymlink(@TempDir Path elsewhere) throws Exception {
    // Given dir/Evil is a symlink to another directory
    Files.createSymbolicLink(dir.resolve("Evil"), elsewhere);
    when(service.liveImagePaths()).thenReturn(List.of("Evil/0.jpg"));
    ExerciseImageMirror mirror = mirror(true);

    // When the mirror refreshes
    mirror.refresh();

    // Then the name is rejected and nothing was written through the link
    assertThat(mirror.lastResult().orElseThrow().rejected()).isEqualTo(1);
    assertThat(fetcher.requested).isEmpty();
    try (var list = Files.list(elsewhere)) {
      assertThat(list).isEmpty();
    }
  }

  @Test
  void should_deleteLeftoverPartFiles_when_runStarts() throws Exception {
    // Given a .part file an earlier crashed run left behind, for a name this run will not fetch
    when(service.liveImagePaths()).thenReturn(List.of("A/0.jpg"));
    Files.createDirectories(dir.resolve("Old"));
    Files.writeString(dir.resolve("Old/0.jpg.part"), "torn");
    ExerciseImageMirror mirror = mirror(true);

    // When the mirror refreshes
    mirror.refresh();

    // Then the sweep removed the leftover and the real file holds the fake's bytes
    assertThat(Files.exists(dir.resolve("Old/0.jpg.part"))).isFalse();
    assertThat(read("A/0.jpg")).isEqualTo("jpg:A/0.jpg");
  }

  @Test
  void should_rejectTarget_when_targetIsSymlink(@TempDir Path elsewhere) throws Exception {
    // Given dir/A/0.jpg already exists as a symlink to a file elsewhere
    Path outside = elsewhere.resolve("secret.jpg");
    Files.writeString(outside, "untouched");
    Files.createDirectories(dir.resolve("A"));
    Files.createSymbolicLink(dir.resolve("A/0.jpg"), outside);
    when(service.liveImagePaths()).thenReturn(List.of("A/0.jpg"));
    ExerciseImageMirror mirror = mirror(true);

    // When the mirror refreshes
    mirror.refresh();

    // Then it is rejected rather than skipped, and the linked file is untouched
    ExerciseImageMirror.Result result = mirror.lastResult().orElseThrow();
    assertThat(result.rejected()).isEqualTo(1);
    assertThat(result.skipped()).isZero();
    assertThat(fetcher.requested).isEmpty();
    assertThat(Files.readString(outside)).isEqualTo("untouched");
  }

  @Test
  void should_stopWithoutFetching_when_dirCannotBeCreated(@TempDir Path elsewhere)
      throws Exception {
    // Given a volume directory whose parent is a regular file
    Path file = elsewhere.resolve("regular");
    Files.writeString(file, "x");
    ExerciseImageMirror mirror =
        new ExerciseImageMirror(
            new ExerciseImageProperties(
                true, URI.create("https://img.test/exercises/"), file.resolve("exercises"), 1024),
            service,
            fetcher);

    // When the mirror refreshes
    mirror.refresh();

    // Then the run reports it stopped and the fetcher was never called
    assertThat(mirror.lastResult().orElseThrow().stopped()).isTrue();
    assertThat(fetcher.requested).isEmpty();
  }

  @Test
  void should_notThrow_when_namesCannotBeRead() {
    // Given the catalogue cannot be read
    when(service.liveImagePaths()).thenThrow(new IllegalStateException("db down"));
    ExerciseImageMirror mirror = mirror(true);

    // When the mirror refreshes / Then the caller sees no exception and the result is unchanged
    mirror.refresh();
    assertThat(mirror.lastResult()).isEmpty();
  }

  @Test
  void should_runThePendingTrigger_when_aRunThrows() throws Exception {
    // Given a first run whose name lookup blocks on a latch and then throws
    CountDownLatch entered = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    AtomicInteger asked = new AtomicInteger();
    when(service.liveImagePaths())
        .thenAnswer(
            invocation -> {
              if (asked.incrementAndGet() == 1) {
                entered.countDown();
                release.await(5, TimeUnit.SECONDS);
                throw new IllegalStateException("db down");
              }
              return List.of("A/0.jpg");
            });
    ExerciseImageMirror mirror = mirror(true);
    Thread first = new Thread(mirror::refresh);

    assertTimeoutPreemptively(
        Duration.ofSeconds(5),
        () -> {
          first.start();
          assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();

          // When a second trigger arrives during the failing run
          mirror.refresh();
          release.countDown();
          first.join();
        });

    // Then the run went round again despite the failure, and fetched
    verify(service, times(2)).liveImagePaths();
    assertThat(read("A/0.jpg")).isEqualTo("jpg:A/0.jpg");
  }

  @Test
  void should_doNothing_when_disabled() {
    // Given a disabled mirror
    ExerciseImageMirror mirror = mirror(false);

    // When it is asked to refresh
    mirror.refresh();

    // Then the service was never asked for names and there is no result
    verify(service, never()).liveImagePaths();
    assertThat(mirror.lastResult()).isEmpty();
  }

  @Test
  void should_runAgain_when_triggeredDuringARun() {
    // Given a fetch that blocks on its first call
    fetcher.blockFirst = new CountDownLatch(1);
    ExerciseImageMirror mirror = mirror(true);
    Thread first = new Thread(mirror::refresh);

    assertTimeoutPreemptively(
        Duration.ofSeconds(5),
        () -> {
          first.start();
          assertThat(fetcher.entered.await(5, TimeUnit.SECONDS)).isTrue();

          // When a second trigger arrives mid-run
          mirror.refresh();

          // Then it returned at once; releasing the run lets it go round again
          fetcher.blockFirst.countDown();
          first.join();
        });

    // And the names were asked for twice, with never two fetches at the same moment
    verify(service, times(2)).liveImagePaths();
    assertThat(fetcher.maxConcurrent.get()).isEqualTo(1);
  }

  @Test
  void should_writeViaPartFileAndAtomicMove_when_fetching() {
    // Given a fetcher that records what it was handed
    ExerciseImageMirror mirror = mirror(true);

    // When the mirror fetches
    mirror.refresh();

    // Then the target it wrote to ended in .part and the final file was absent meanwhile
    assertThat(fetcher.targets)
        .hasSize(2)
        .allMatch(p -> p.getFileName().toString().endsWith(".part"));
    assertThat(fetcher.finalPresentWhileWriting).containsOnly(false);
  }

  /** Writes {@code "jpg:" + name}; can fail or block per name. */
  private static final class FakeFetcher implements ExerciseImageFetcher {
    final List<String> requested = new CopyOnWriteArrayList<>();
    final List<Path> targets = new CopyOnWriteArrayList<>();
    final List<Boolean> finalPresentWhileWriting = new CopyOnWriteArrayList<>();
    final Set<String> remoteFailure = new HashSet<>();
    final Set<String> localFailure = new HashSet<>();
    final Set<String> interruptAfter = new HashSet<>();
    final AtomicInteger concurrent = new AtomicInteger();
    final AtomicInteger maxConcurrent = new AtomicInteger();
    final CountDownLatch entered = new CountDownLatch(1);
    volatile CountDownLatch blockFirst;

    @Override
    public long fetch(String name, Path target) throws IOException {
      requested.add(name);
      targets.add(target);
      String finalName = target.getFileName().toString().replaceAll("\\.part$", "");
      finalPresentWhileWriting.add(Files.exists(target.resolveSibling(finalName)));
      int now = concurrent.incrementAndGet();
      maxConcurrent.accumulateAndGet(now, Math::max);
      try {
        entered.countDown();
        CountDownLatch latch = blockFirst;
        if (latch != null && requested.size() == 1) {
          try {
            latch.await(5, TimeUnit.SECONDS);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
        }
        if (remoteFailure.contains(name)) {
          Files.writeString(target, "half");
          throw new ImageFetchException("remote refused " + name);
        }
        if (localFailure.contains(name)) {
          Files.writeString(target, "half");
          throw new IOException("disk full");
        }
        byte[] bytes = ("jpg:" + name).getBytes(StandardCharsets.UTF_8);
        Files.write(target, bytes);
        if (interruptAfter.contains(name)) {
          Thread.currentThread().interrupt();
        }
        return bytes.length;
      } finally {
        concurrent.decrementAndGet();
      }
    }
  }
}
