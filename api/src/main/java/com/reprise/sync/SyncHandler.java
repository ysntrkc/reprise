package com.reprise.sync;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.reprise.common.util.CursorCodec.InstantPosition;

/**
 * The port {@code com.reprise.sync} publishes and each aggregate implements inside its own package.
 *
 * <p>This direction is deliberate. {@code SessionWriter} and {@code RoutineService}'s write methods
 * are package-private, and sub-project 2c's {@code SessionReader} javadoc records why widening a
 * writer is a mistake worth not repeating. A handler that lives in {@code com.reprise.session}
 * calls those writers exactly as they are; a {@code SyncService} that wrote rows itself would have
 * to make both public as a side effect of an unrelated feature.
 *
 * <p>It also keeps the {@code session}/{@code routine} cycle at two participants: {@code sync}
 * depends on this interface and on no aggregate, and no aggregate learns about another through it.
 */
public interface SyncHandler {

  SyncEntityType type();

  /**
   * Apply one mutation, in its own transaction, owning validation and the version check because
   * those rules already live in this handler's package. Returns a conflict rather than throwing:
   * the caller must record it and carry on.
   */
  MutationOutcome apply(UUID userId, Mutation mutation);

  /**
   * The next page of this type's changes for one user, ordered by {@code (updated_at, id)} strictly
   * after {@code from}, tombstones included. {@code from} is null on a client's first ever pull.
   */
  List<SyncRecord> pull(UUID userId, InstantPosition from, int limit);

  /**
   * The oldest tombstone still present in this handler's tables for one user, feeding the horizon
   * {@code GET /sync/status} reports. Defined against the table rather than against a retention
   * schedule, so the answer stays true whether or not a cleanup job ever runs.
   */
  Optional<Instant> oldestTombstone(UUID userId);

  /**
   * The newest {@code updated_at} in this handler's tables for one user, feeding the {@code
   * latestChangeAt} {@code GET /sync/status} reports; empty when the user has no rows of this type.
   *
   * <p>On the port for the same reason {@link #oldestTombstone} is: only the package that owns a
   * table can query it, and the answer the client wants is the maximum across all three. It is not
   * derivable from {@link #pull} — that walk is ordered <em>ascending</em>, so a one-row page
   * returns the oldest visible row, not the newest.
   *
   * <p>Counts tombstones, over exactly the row set {@link #pull} would serve. A deletion is a
   * change a client still has to fetch, so a feed whose only recent event was a delete must not
   * report that there is nothing to pull.
   */
  Optional<Instant> latestChange(UUID userId);
}
