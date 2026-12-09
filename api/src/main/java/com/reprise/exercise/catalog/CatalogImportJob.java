package com.reprise.exercise.catalog;

import static java.util.stream.Collectors.toSet;

import java.util.Comparator;
import java.util.List;
import java.util.OptionalInt;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.reprise.exercise.CatalogImportService;
import com.reprise.exercise.CatalogImportService.Counts;
import com.reprise.exercise.ExerciseFilterService;
import com.reprise.exercise.ExerciseSource;

import lombok.RequiredArgsConstructor;

/**
 * Refreshes each exercise catalogue source weekly, and once at startup if that source is empty.
 *
 * <p>Mirrored rather than proxied (Key Decision 8): the imported rows are shared across users, so
 * local rows keep search fast and the catalogue available offline, without a feed request on the
 * user path.
 *
 * <p>This class decides <em>what</em> to do with a feed; {@link CatalogImportService} does it, in a
 * transaction per chunk. The split is not tidiness — see that class for the silent no-op it exists
 * to avoid.
 *
 * @implNote {@code public} methods on a package-private class, following {@code
 *     AuthTokenCleanupJob}: {@code @Scheduled} would drive a non-public method, but a
 *     package-private one invites a later {@code @Transactional} that would be silently ignored,
 *     and the transaction boundary this job depends on is load-bearing.
 */
@Component
@RequiredArgsConstructor
class CatalogImportJob {

  private static final Logger LOG = LoggerFactory.getLogger(CatalogImportJob.class);

  /**
   * Rows per transaction. The feed is around 870 entries, so this is two chunks — enough to keep a
   * single write transaction off the whole table on a deployment that is serving users while this
   * runs, without turning an 870-row import into 870 transactions.
   */
  private static final int BATCH = 500;

  private final List<ExerciseCatalogSource> sources;
  private final CatalogImportService catalogImportService;
  private final ExerciseFilterService exerciseFilterService;
  private final CatalogProperties properties;
  private final ExerciseImageMirror imageMirror;

  /**
   * The scheduled entry point, weekly at 04:00 UTC.
   *
   * <p>Each source is isolated, because a scheduled method that throws is the outage Requirements
   * §5 forbids: an import failure must leave the existing catalogue serving, and it does — nothing
   * is deleted until a feed has been read, so a failed run leaves last week's rows exactly where
   * they are.
   *
   * <p><b>{@code RuntimeException} and not the HTTP client's own type.</b> {@link
   * ExerciseCatalogSource} declares no failure contract, deliberately, and catching {@code
   * RestClientException} would tie this class to the one implementation that throws it — the seam
   * would be defeated and any other source's failure would propagate as an outage.
   *
   * <p>The failure message and not the stack: a feed URL is not a secret, but a cause chain from an
   * HTTP client carries a good deal more than one line of it.
   *
   * <p>The zone is pinned rather than left to the host. An unpinned {@code zone} does not
   * substitute the JVM default; it leaves the trigger with no zone at all and {@code nextExecution}
   * falls back to the trigger context's clock, which in production is {@code
   * Clock.systemDefaultZone()}. Sunday 04:00 on a container running {@code Europe/Istanbul} is
   * Sunday 01:00 UTC, and on a zone the other side of the line it is a different day of the week
   * altogether. {@code ScheduledJobsIT} asks from two non-UTC ambient zones, so deleting the
   * attribute reds it.
   */
  @Scheduled(cron = "${app.catalog.refresh-cron}", zone = "UTC")
  public void sweep() {
    importCatalogue();
  }

  /**
   * The other entry point: fills an empty catalogue at startup, so a fresh deployment does not
   * serve nothing until the first Sunday — which reads as a broken application rather than as a job
   * that has not run yet.
   *
   * <p>Through per-source isolation, so it inherits the same catch. An empty catalogue is
   * recoverable and a container that will not start is not, so a feed that is unreachable at
   * startup costs a WARN and nothing else.
   *
   * <p>{@code @Async} keeps the fetch off the thread publishing the event. A stalled feed otherwise
   * spends {@code CatalogConfig}'s thirty-second read timeout there before startup goes any
   * further.
   *
   * <p><b>The flag is read here rather than declared as {@code @ConditionalOnProperty}.</b> That
   * annotation's {@code @Target} includes {@code METHOD}, so it compiles on this one — but what it
   * conditions is a bean's registration, and a listener method that is not a {@code @Bean} factory
   * is never put to the condition at all. It would sit above this method looking load-bearing while
   * the seed went on racing every integration test's fixtures.
   *
   * <p>The flag is read before the count, so a deployment that has switched the seed off issues no
   * query for it.
   */
  @Async
  @EventListener(ApplicationReadyEvent.class)
  public void seedIfEmpty() {
    if (!properties.seedOnStartup()) {
      return;
    }
    List<ExerciseCatalogSource> empty = inOrder().filter(this::catalogueIsEmpty).toList();
    if (empty.isEmpty()) {
      return;
    }
    Pass pass = Pass.NOTHING;
    try {
      pass = importAll(empty.stream());
    } finally {
      exerciseFilterService.evictFilters();
    }
    refreshImagesAfter(pass);
  }

  /**
   * Whether the catalogue has no live rows, and {@code false} if the database will not say.
   *
   * <p>Each count is read before import, so the import catch does not reach it. {@code @Async}
   * keeps it off the thread that publishes the event — where a listener that throws fails {@code
   * SpringApplication.run} outright — but that annotation is there for latency, and a container
   * that will not start is too expensive to rest on it.
   *
   * <p>{@code false} rather than a rethrow: a count that could not be read is not evidence the
   * catalogue is empty, and the weekly refresh arrives either way.
   */
  private boolean catalogueIsEmpty(ExerciseCatalogSource source) {
    try {
      return catalogImportService.countLiveCatalogueRows(source.source()) == 0;
    } catch (RuntimeException e) {
      LOG.warn(
          "Could not read catalogue {} at startup, leaving the import to the weekly refresh: {}",
          source.source(),
          e.getMessage());
      return false;
    }
  }

  /**
   * Reads the feed and reconciles the catalogue with it, returning the number of rows written.
   *
   * <p>Not {@code @Transactional}, and that absence is load-bearing: a transaction here would join
   * every chunk into one, and a failure at the end of a long feed would roll back everything before
   * it. The chunks are meant to survive each other.
   *
   * @return inserted plus updated; the source and all four counts go to the log
   */
  public int importCatalogue() {
    Pass pass = Pass.NOTHING;
    try {
      pass = importAll(inOrder());
    } finally {
      // Earlier chunks may have committed when a later source or chunk fails.
      exerciseFilterService.evictFilters();
    }
    refreshImagesAfter(pass);
    return pass.written();
  }

  /** What one pass over the sources wrote, and whether free-exercise-db imported in it. */
  private record Pass(int written, boolean freeImported) {
    static final Pass NOTHING = new Pass(0, false);
  }

  private Pass importAll(Stream<ExerciseCatalogSource> sources) {
    int written = 0;
    boolean freeImported = false;
    for (ExerciseCatalogSource source : sources.toList()) {
      OptionalInt result = importIsolated(source);
      written += result.orElse(0);
      freeImported |= result.isPresent() && source.source() == ExerciseSource.FREE_EXERCISE_DB;
    }
    return new Pass(written, freeImported);
  }

  /** Empty when the source failed, so a failure and a zero-row import stay distinguishable. */
  private OptionalInt importIsolated(ExerciseCatalogSource source) {
    try {
      return OptionalInt.of(importSource(source));
    } catch (RuntimeException e) {
      LOG.warn(
          "Catalogue import ({}) failed, serving the existing rows: {}",
          source.source(),
          e.getMessage());
      return OptionalInt.empty();
    }
  }

  /**
   * Images follow a successful free-exercise-db import only, and only after every source has
   * imported and the filters are evicted: the mirror can take a long time on a fresh volume and
   * nothing else should wait for it. It never fails the import.
   */
  private void refreshImagesAfter(Pass pass) {
    if (!pass.freeImported()) {
      return;
    }
    try {
      imageMirror.refresh();
    } catch (RuntimeException e) {
      LOG.warn("Exercise image refresh failed: {}", e.getMessage());
    }
  }

  /** One source: fetch, validate the complete feed, write chunks, then retire its missing rows. */
  int importSource(ExerciseCatalogSource source) {
    ExerciseSource tag = source.source();
    List<CatalogEntry> feed = source.fetch();
    // Validate before the first write: a repeated id across chunks must never win by position.
    CatalogImportService.requireUsableIds(feed);
    int inserted = 0;
    int updated = 0;
    int skipped = 0;
    for (int from = 0; from < feed.size(); from += BATCH) {
      Counts chunk =
          catalogImportService.upsert(tag, feed.subList(from, endOfChunk(from, feed.size())));
      inserted += chunk.inserted();
      updated += chunk.updated();
      skipped += chunk.skipped();
    }
    int tombstoned = retireWhatTheFeedDropped(tag, feed);
    // Logged even when all counts are zero, to distinguish an unchanged feed from a stopped cron.
    LOG.info(
        "Catalogue import ({}): {} inserted, {} updated, {} tombstoned, {} skipped as duplicate",
        tag,
        inserted,
        updated,
        tombstoned,
        skipped);
    return inserted + updated;
  }

  private Stream<ExerciseCatalogSource> inOrder() {
    return sources.stream().sorted(Comparator.comparing(ExerciseCatalogSource::source));
  }

  /**
   * The tombstone pass, and the one feed it refuses to run for.
   *
   * <p><b>An empty feed retires nothing.</b> Upstream returning no entries is not upstream saying
   * "retire everything": it is indistinguishable from a fetch that succeeded at the HTTP level and
   * returned nothing useful — a repository restructure, a moved file behind a 200, an empty array
   * from a CDN edge. Run the pass on it and every catalogue row is tombstoned, which is precisely
   * the outcome Requirements §5 forbids for a failed import, reached by a route that reports
   * success and logs three tidy counts on the way out.
   *
   * <p>The asymmetry is what decides it rather than any judgement about how likely an empty feed
   * is. A row wrongly retained costs a stale entry in a filter menu until next Sunday. A catalogue
   * wrongly tombstoned costs every routine and session that references one, for a week, and the
   * recovery is a manual re-import nobody is watching for.
   *
   * <p><b>Zero is the bright line, deliberately, and not a percentage.</b> A "refuse if the feed
   * shrank by more than N" rule needs a threshold that could only be justified against data on real
   * feed churn, which nobody has; it would also start refusing the legitimate retirements this job
   * exists to make. Empty is categorically different from small, so only empty is refused.
   *
   * <p>WARN rather than INFO, and it names what it spared: without this line the refusal reads
   * exactly like a week in which upstream changed nothing.
   */
  private int retireWhatTheFeedDropped(ExerciseSource source, List<CatalogEntry> feed) {
    if (feed.isEmpty()) {
      LOG.warn(
          "Catalogue feed ({}) was empty; retired nothing, left {} live catalogue row(s) in place",
          source,
          catalogImportService.countLiveCatalogueRows(source));
      return 0;
    }
    return catalogImportService.retireMissing(
        source, feed.stream().map(CatalogEntry::externalId).collect(toSet()));
  }

  private static int endOfChunk(int from, int size) {
    return Math.min(from + BATCH, size);
  }
}
