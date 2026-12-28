package com.reprise.sync;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import com.reprise.exception.ResourceNotFoundException;

/**
 * One row on its way down. A live row carries its {@code payload} and a null {@code deletedAt}; a
 * tombstone carries a {@code deletedAt} and a null payload, because a client that must remove its
 * local copy needs the id and nothing else.
 */
public record SyncRecord(
    SyncEntityType entityType,
    UUID entityId,
    Instant updatedAt,
    Instant deletedAt,
    Object payload) {

  public boolean tombstone() {
    return deletedAt != null;
  }

  /**
   * One keyset row turned into a record — or nothing at all, when the row vanished underneath the
   * walk that was building the page.
   *
   * <p>A pull reads every live row twice: once in the handler's keyset query, which is where {@code
   * deletedAt} here comes from, and once more through the aggregate's own {@code get} to resolve
   * the payload. Those are two statements, PostgreSQL runs READ COMMITTED, and {@code
   * PullAssembler.pull} being {@code @Transactional(readOnly = true)} does not make them one
   * reading — its own javadoc says so and {@code SyncPullTransactionIT} pins it. A second device
   * that soft-deletes the row in between leaves the payload read with nothing to find, and it
   * answers the only way it can: {@code ResourceNotFoundException}. Uncaught, that exception is not
   * scoped to its row. It leaves {@code PullAssembler.pull} and fails the whole page, which at
   * {@code ?full=true&limit=200} is two hundred rows lost to one delete.
   *
   * <p><b>The row is dropped from this page rather than reported as a tombstone here and now.</b>
   * Synthesising the tombstone would deliver the deletion one poll sooner, and costs: a re-read to
   * obtain {@code deletedAt} at all; a second race of its own, since that re-read can find the row
   * purged and needs this same fallback anyway; a stale {@code updatedAt} that must deliberately
   * <em>not</em> be refreshed from it, or the page's cursor jumps to an instant past rows no
   * handler has served yet; and the risk of turning a {@code ResourceNotFoundException} that meant
   * something else into an instruction to delete a live local row. Dropping needs none of that, and
   * it is not a compromise: the feed it produces is the one the client would have seen had the
   * delete committed a moment later, after the payload read instead of before it. That interleaving
   * is ordinary, every client already handles it, and this one is now indistinguishable from it.
   *
   * <p><b>Nothing is lost, including when the vanished row was the last of the page</b> — the case
   * to check, because that is the row the cursor is derived from. {@code PullAssembler.nextCursor}
   * answers a non-empty page with the earlier of its last surviving row and the lag horizon, and an
   * empty page with the later of the caller's own position and that horizon; so the cursor it
   * returns is never later than {@code max(caller's position, serverTime − LAG)}. The soft delete
   * stamps a new {@code updated_at} later than both: later than the horizon because it committed
   * after {@code serverTime} was read and {@code LAG} is the margin by which a stamp can precede
   * its own commit, and later than the caller's position because it is later than the stamp that
   * put this row past that position in the first place. The next pull's keyset predicate therefore
   * re-selects the row and delivers it as the tombstone it has become.
   *
   * <p>The cost is a page one row shorter, and — if the row that went was the over-fetched {@code
   * limit + 1} — one {@code hasMore} reading {@code false} while there was in fact more. A client
   * that believes it polls again from a cursor that is still correct, so the rest arrives late
   * rather than not at all.
   *
   * <p>{@code ExerciseSyncHandler}, {@code PlaceSyncHandler} and {@code BodyMeasurementSyncHandler}
   * do not call this and do not need to: each maps its payload from the row already in hand, with
   * no second read to race against.
   */
  public static Optional<SyncRecord> ofRow(
      SyncEntityType entityType,
      UUID entityId,
      Instant updatedAt,
      Instant deletedAt,
      Supplier<Object> payload) {
    if (deletedAt != null) {
      return Optional.of(new SyncRecord(entityType, entityId, updatedAt, deletedAt, null));
    }
    try {
      return Optional.of(new SyncRecord(entityType, entityId, updatedAt, null, payload.get()));
    } catch (ResourceNotFoundException vanished) {
      return Optional.empty();
    }
  }
}
