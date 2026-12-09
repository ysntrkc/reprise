package com.reprise.exercise.catalog;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import com.reprise.exercise.CatalogueImageNames;

import lombok.RequiredArgsConstructor;

/**
 * Keeps the image volume in step with the catalogue: fetches every live free-exercise-db image that
 * is not on disk yet, one at a time, and never fails its caller (spec §3, §7).
 *
 * <p>Triggers coalesce rather than queue or overlap: a trigger during a run marks the run to go
 * round once more. The startup refill and the empty-catalogue seed's post-import trigger overlap on
 * a fresh database, and dropping the second would leave most images unfetched until Sunday.
 */
@Service
@RequiredArgsConstructor
public class ExerciseImageMirror {

  private static final Logger LOG = LoggerFactory.getLogger(ExerciseImageMirror.class);
  static final String PART_SUFFIX = ".part";

  private final ExerciseImageProperties properties;
  private final CatalogueImageNames catalogueImageNames;
  private final ExerciseImageFetcher fetcher;
  private final AtomicBoolean running = new AtomicBoolean();
  private final AtomicBoolean pending = new AtomicBoolean();
  private final AtomicReference<Result> last = new AtomicReference<>();

  /** What one run did; {@code stopped} means a local I/O error cut it short. */
  public record Result(
      int fetched, int skipped, int failed, int rejected, long bytes, boolean stopped) {}

  /** Refills missing files once at startup, off the startup thread (spec §3). */
  @Async
  @EventListener(ApplicationReadyEvent.class)
  public void refillOnStartup() {
    refresh();
  }

  /**
   * Fills in missing images. Returns when this call's work is done or handed to the current run.
   */
  public void refresh() {
    if (!properties.enabled()) {
      LOG.debug("Exercise image mirror disabled");
      return;
    }
    pending.set(true);
    while (pending.get() && running.compareAndSet(false, true)) {
      try {
        pending.set(false);
        last.set(runOnce());
      } catch (RuntimeException e) {
        LOG.error("Exercise image mirror run failed: {}", e.getMessage(), e);
      } finally {
        running.set(false);
      }
    }
  }

  public Optional<Result> lastResult() {
    return Optional.ofNullable(last.get());
  }

  private Result runOnce() {
    Path dir = properties.dir();
    if (!prepare(dir)) {
      return new Result(0, 0, 0, 0, 0, true);
    }
    Tally tally = new Tally();
    for (String name : catalogueImageNames.liveImagePaths()) {
      if (Thread.currentThread().isInterrupted()) {
        tally.stopped = true;
        LOG.warn("Exercise image run interrupted, stopping before {}", name);
        break;
      }
      if (!mirrorOne(dir, name, tally)) {
        break;
      }
    }
    Result result = tally.result();
    LOG.info(
        "Exercise images: {} fetched, {} already present, {} failed, {} rejected, {} bytes{}",
        result.fetched(),
        result.skipped(),
        result.failed(),
        result.rejected(),
        result.bytes(),
        result.stopped() ? ", stopped by a local I/O error" : "");
    return result;
  }

  /**
   * Creates the volume directory and clears torn downloads; false when the directory is unusable.
   */
  private boolean prepare(Path dir) {
    try {
      Files.createDirectories(dir);
    } catch (IOException e) {
      LOG.error("Exercise image directory {} is unusable, run abandoned", dir, e);
      return false;
    }
    try (Stream<Path> files = Files.walk(dir, 2)) {
      files.filter(p -> p.getFileName().toString().endsWith(PART_SUFFIX)).forEach(this::deletePart);
    } catch (IOException | UncheckedIOException e) {
      LOG.warn("Could not sweep leftover {} files under {}", PART_SUFFIX, dir, e);
    }
    return true;
  }

  private void deletePart(Path part) {
    try {
      Files.deleteIfExists(part);
    } catch (IOException e) {
      LOG.warn("Could not delete leftover {}", part, e);
    }
  }

  /** Mirrors one name into the tally; false when the run must stop. */
  private boolean mirrorOne(Path dir, String name, Tally tally) {
    Optional<Path> resolved = ImageNames.resolve(dir, name);
    if (resolved.isEmpty() || isSymlinked(resolved.get())) {
      LOG.warn("Exercise image name rejected: {}", name);
      tally.rejected++;
      return true;
    }
    Path target = resolved.get();
    if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
      tally.skipped++;
      return true;
    }
    return download(name, target, tally);
  }

  /** Fetches into a {@code .part} file and moves it into place; false when the run must stop. */
  private boolean download(String name, Path target, Tally tally) {
    Path part = target.resolveSibling(target.getFileName() + PART_SUFFIX);
    try {
      Files.createDirectories(target.getParent());
      tally.bytes += fetcher.fetch(name, part);
      Files.move(part, target, StandardCopyOption.ATOMIC_MOVE);
      tally.fetched++;
      return true;
    } catch (ImageFetchException e) {
      deleteQuietly(part);
      tally.failed++;
      LOG.warn("Exercise image {} skipped: {}", name, e.getMessage());
      return true;
    } catch (IOException e) {
      deleteQuietly(part);
      tally.stopped = true;
      LOG.error(
          "Exercise image {} could not be written, run stopped after {} fetched, {} already present,"
              + " {} failed",
          name,
          tally.fetched,
          tally.skipped,
          tally.failed,
          e);
      return false;
    }
  }

  private static boolean isSymlinked(Path target) {
    return Files.isSymbolicLink(target.getParent()) || Files.isSymbolicLink(target);
  }

  private static void deleteQuietly(Path part) {
    try {
      Files.deleteIfExists(part);
    } catch (IOException e) {
      LOG.warn("Could not delete {}", part, e);
    }
  }

  /** One run's running counts; confined to the run's thread. */
  private static final class Tally {
    int fetched;
    int skipped;
    int failed;
    int rejected;
    long bytes;
    boolean stopped;

    Result result() {
      return new Result(fetched, skipped, failed, rejected, bytes, stopped);
    }
  }
}
