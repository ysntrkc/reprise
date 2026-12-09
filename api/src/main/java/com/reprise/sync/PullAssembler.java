package com.reprise.sync;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.common.dto.CursorRequest;
import com.reprise.common.util.CursorCodec;
import com.reprise.common.util.CursorCodec.InstantPosition;
import com.reprise.sync.dto.response.ChangeResponse;
import com.reprise.sync.dto.response.DeletionResponse;
import com.reprise.sync.dto.response.PullResponse;

import lombok.RequiredArgsConstructor;
import tools.jackson.databind.ObjectMapper;

/**
 * Fans a pull out across every registered handler, merges the results into one ordered page, and
 * decides where the next cursor sits.
 *
 * <p>{@link #LAG} is the reason this class exists rather than the controller calling handlers
 * directly. {@code updated_at} is stamped by JPA auditing at flush, not at commit, so a transaction
 * that flushes at t=10 and commits at t=15 writes a row a client which pulled at t=14 would never
 * see again — it sits permanently behind a watermark the client has already passed. Rewinding the
 * returned cursor to {@code min(last row's updated_at, serverTime − LAG)} re-serves anything that
 * committed late instead of skipping it. Re-delivery is free: a client keyed on {@code (id,
 * version)} treats a row it already holds as a no-op, and must anyway, because a dropped connection
 * mid-response produces the same duplicate.
 *
 * <p>The horizon wins only when it is <em>older</em> than the last row, or exactly equal to it —
 * comparing rather than rewinding unconditionally matters for a client catching up on months of
 * history: a page that ended an hour ago would otherwise have its cursor yanked forward to five
 * seconds ago, skipping everything between. When the horizon does win, its tie-break id is the
 * all-zero UUID, the lowest possible value: the next pull resumes strictly after {@code (horizon,
 * zeroId)}, and since every real id compares greater than that sentinel, every row actually stamped
 * at the horizon instant is still strictly after it and comes back. The equal case belongs on this
 * side for that reason: a row stamped exactly on the horizon would otherwise supply its own id as
 * the tie-break, and every sibling sharing that instant with a lower id would be cut by the keyset
 * predicate. The rewind can only ever cause re-delivery, never a skip.
 *
 * <p>The clock is read once, <em>before</em> the fan-out. The lag's guarantee is that a row stamped
 * at U has certainly committed by U + LAG, and it only holds against the instant the handlers'
 * queries actually ran: a reading taken after them would leave an effective margin of LAG minus
 * however long the fan-out took, and a row committing inside that difference would be skipped for
 * good. The same single reading is what the response reports as {@code serverTime}.
 *
 * <p>An empty page never returns null. Null is this codebase's "end of list", and a client that
 * stored it and fell back to {@code serverTime} would step over exactly the transactions still in
 * flight that the lag exists to protect — the one case where nothing is visible yet and something
 * is nonetheless coming. A caller that arrived without a position is no exception, and is in fact
 * the caller least able to afford it: {@code ?full=true} discards whatever cursor was sent, so a
 * client already too far behind to sync incrementally would come away holding "end of list".
 *
 * <p>What comes back instead is {@code max(from, horizon)} — the later of the caller's own position
 * and {@code (serverTime − LAG, zeroId)} — which is the horizon whenever the caller has no position
 * at all. The horizon cannot skip a row here: an empty page means nothing was withheld from it, and
 * the lag's guarantee is precisely that nothing stamped at or before {@code serverTime − LAG} can
 * still be uncommitted. Taking the later of the two rather than the horizon unconditionally is what
 * keeps a cursor from another device, or one minted against a clock that has since gone backwards,
 * from moving a caller's watermark backwards. Echoing the caller's position back unchanged, the
 * previous rule, was safe but never converged: an ancient cursor stayed ancient through every empty
 * page it collected, and the client re-asked the same useless question forever.
 */
@Component
@RequiredArgsConstructor
public class PullAssembler {

  /** Comfortably longer than any transaction this application runs. */
  static final Duration LAG = Duration.ofSeconds(5);

  /** The feed's own order, applied to two cursor positions rather than to two rows. */
  private static final Comparator<InstantPosition> POSITION_ORDER =
      Comparator.comparing(InstantPosition::updatedAt).thenComparing(InstantPosition::id);

  private final SyncHandlerFactory handlers;
  private final Clock clock;
  private final ObjectMapper objectMapper;

  /**
   * {@code full} is the reload a client whose cursor predates the tombstone horizon has no
   * alternative to (spec §4.4): it starts from no position at all, so every live row the user owns
   * is walked again, paged exactly as an incremental pull is.
   *
   * <p>It ignores the supplied cursor rather than validating it — the cursor is not decoded on this
   * path, so a client whose stored cursor is unreadable, or is a version-1 one from a much older
   * build, can still reload. Refusing that request with a 400 would leave the one client that most
   * needs the route unable to call it.
   *
   * <p>The consequence is that {@code nextCursor} on a full pull never echoes the incoming cursor
   * back. With no position there is nothing to echo: a non-empty page reports its own last row (or
   * the lag horizon), and an empty page reports the horizon, the same answer a first-ever pull
   * gets. Returning a cursor the caller explicitly asked to ignore would instead tell the client
   * its discarded watermark is still good.
   *
   * <p><b>Continuing a full pull: send the returned {@code nextCursor} back with {@code full}
   * flipped to {@code false}.</b> The cursor is ignored on <em>every</em> page of a full pull, not
   * only the first, so re-sending {@code full=true} with it restarts the walk from the beginning
   * and a client following {@code hasMore} that way never terminates. Flipping {@code full} off is
   * not a compromise: page one has already replaced the client's local state wholesale, so from
   * page two onward there is nothing left that a full reload would do differently.
   *
   * <p><b>{@code readableTypes} is what the caller can mirror, and it filters the fan-out.</b> A
   * handler for a type outside the set is never asked, and the set is reported back inverted in
   * {@code omittedTypes}. It exists because the feed carries one merged cursor over every type:
   * without it, a client too old to read a single type has no per-type position to leave that type
   * behind at, so it must either mirror the row wrongly, drop it for good, or stall the whole feed
   * on it. All three have been live in this application.
   *
   * <p><b>The filter and the cursor interact, and the client owes a {@code full} pull for it.</b>
   * {@code nextCursor} is computed from the rows this page actually served, so a filtered page
   * advances the caller's watermark <em>past</em> the rows it withheld. Those rows are then behind
   * the cursor permanently: no incremental pull revisits a position it has passed. A client whose
   * readable set grows — the deploy after a new type ships — must therefore make its first pull
   * under the new set a {@code full=true} one, or the new type's history stays invisible while its
   * future arrives normally, which looks exactly like a partial sync and is one.
   *
   * <p><b>{@code readOnly}, and one transaction for the whole fan-out.</b> Each aggregate handler
   * resolves the payload of every live row it returns through its service's {@code get}, itself
   * {@code @Transactional(readOnly = true)}; with no transaction here every one of those opened its
   * own — a twenty-row page measured at twenty, each taking a connection out of the pool of its own
   * — and {@code SyncService.status} already carries the annotation for the same reason. It is not
   * a snapshot: PostgreSQL runs READ COMMITTED and nothing here asks for more, so each statement
   * still sees whatever committed before it ran, and a row deleted by another device mid-page can
   * still be missing by the time its payload is resolved. What it buys is one connection and one
   * boundary rather than one per row. {@code SyncPullTransactionIT} counts it.
   */
  @Transactional(readOnly = true)
  public PullResponse pull(
      UUID userId, String cursor, int limit, boolean full, Set<SyncEntityType> readableTypes) {
    int effectiveLimit = new CursorRequest(cursor, limit).limit();
    InstantPosition from = full ? null : decodeCursor(cursor);

    // Read before the fan-out, not after. The lag's guarantee is that a row stamped at U has
    // certainly committed by U + LAG; a reading taken after the queries ran would place the
    // horizon relative to an instant *newer* than the snapshot those queries saw, leaving an
    // effective margin of LAG minus however long the fan-out took.
    Instant serverTime = clock.instant();

    List<SyncHandler> queried = queriedHandlers(readableTypes);
    List<SyncRecord> page = mergedPage(userId, from, effectiveLimit, queried);
    boolean hasMore = page.size() > effectiveLimit;
    List<SyncRecord> pageOf = hasMore ? page.subList(0, effectiveLimit) : page;

    return new PullResponse(
        pageOf.stream().filter(r -> !r.tombstone()).map(this::toChange).toList(),
        pageOf.stream().filter(SyncRecord::tombstone).map(PullAssembler::toDeletion).toList(),
        queried.isEmpty() ? unmoved(from) : nextCursor(pageOf, from, serverTime),
        hasMore,
        serverTime,
        omittedTypes(readableTypes));
  }

  /**
   * Every handler is asked for one row more than the page can hold. That extra row is the single
   * signal {@code hasMore} rests on — the same over-fetch {@code CursorPage.ofEncoded} uses for
   * every other list endpoint in this codebase, so a merged multi-handler page answers "is there
   * more" exactly rather than through two heuristics that can disagree (a handler filling its own
   * request does not by itself mean this page was truncated, and a page being truncated does not
   * require any single handler to have filled its own request). Each handler already returns its
   * own slice ordered by {@code (updated_at, id)}, so asking each for {@code limit + 1} and merging
   * is sufficient: no row that belongs in the true global top {@code limit} can be sitting past
   * position {@code limit} in any one handler's own ordered slice.
   */
  /**
   * The handlers this caller can read, resolved once because two decisions depend on it: which
   * queries to run, and — when the answer is none of them — whether the cursor may move at all.
   *
   * <p>Skipped before the query, not filtered after it: a type the caller cannot read costs it
   * nothing to have withheld, and the over-fetch that {@code hasMore} rests on stays a bound on the
   * rows that can actually be served.
   */
  private List<SyncHandler> queriedHandlers(Set<SyncEntityType> readableTypes) {
    return handlers.all().stream().filter(h -> readableTypes.contains(h.type())).toList();
  }

  /**
   * The caller's own position, unmoved, for a request that asked no handler anything.
   *
   * <p>The empty-page rule above answers with the lag horizon, and the class javadoc argues at
   * length for why: an empty page means nothing was withheld, so the horizon cannot skip a row, and
   * it is the only way an ancient cursor ever converges. Both halves of that argument assume the
   * handlers were <em>asked</em>. When none were, the page is empty because nothing was served, not
   * because nothing exists — and advancing the watermark past rows the server is holding is the
   * failure this whole parameter exists to remove, reappearing in a new shape. The client's own
   * repair cannot catch it either: that keys on its readable set growing, and a caller whose every
   * named type is unknown here has a set that never changes.
   *
   * <p>Not converging is correct in this one case. There is nothing to converge toward, and a
   * caller in this state has to change what it asks for before any position means anything. With no
   * cursor at all the answer is the epoch — {@code nextCursor} is never null, and the only honest
   * non-null position for a device that has been served nothing is one that sits before every row.
   */
  private static String unmoved(InstantPosition from) {
    return CursorCodec.encode(InstantPosition.orStart(from));
  }

  private List<SyncRecord> mergedPage(
      UUID userId, InstantPosition from, int effectiveLimit, List<SyncHandler> queried) {
    int fetchLimit = effectiveLimit + 1;
    List<SyncRecord> merged = new ArrayList<>();
    for (SyncHandler handler : queried) {
      merged.addAll(handler.pull(userId, from, fetchLimit));
    }
    merged.sort(Comparator.comparing(SyncRecord::updatedAt).thenComparing(SyncRecord::entityId));
    return merged;
  }

  /**
   * The types this server serves that the caller did not ask for.
   *
   * <p>Derived from the registered handlers rather than from {@link SyncEntityType}, and the
   * difference is the point: a type in the enum with no handler here is not something the caller is
   * missing out on, and naming it would send a client looking for a newer bundle that would not
   * help it. {@code handlers.all()} comes out of an {@code EnumMap}, so the order is the enum's own
   * and the same page always reports the same list.
   */
  private List<SyncEntityType> omittedTypes(Set<SyncEntityType> readableTypes) {
    return handlers.all().stream()
        .map(SyncHandler::type)
        .filter(type -> !readableTypes.contains(type))
        .toList();
  }

  private static InstantPosition decodeCursor(String cursor) {
    return cursor == null || cursor.isBlank() ? null : CursorCodec.decodeInstant(cursor);
  }

  private String nextCursor(List<SyncRecord> page, InstantPosition from, Instant serverTime) {
    InstantPosition horizon =
        new InstantPosition(serverTime.minus(LAG), InstantPosition.START.id());
    if (page.isEmpty()) {
      // Never null, and never the caller's own position echoed back unchanged. See the class
      // javadoc for why an empty page can be answered with the horizon safely, and why doing so
      // is the only way an ancient cursor ever stops being ancient.
      return CursorCodec.encode(later(from, horizon));
    }
    SyncRecord last = page.get(page.size() - 1);
    // Not-before rather than after: a row stamped exactly on the horizon belongs to the horizon
    // branch too, or it loses the zero-id tie-break and cuts its own lower-id siblings.
    return !last.updatedAt().isBefore(horizon.updatedAt())
        ? CursorCodec.encode(horizon)
        : CursorCodec.encode(new InstantPosition(last.updatedAt(), last.entityId()));
  }

  /**
   * The later of the two positions in the feed's own {@code (updated_at, id)} order, with a null
   * {@code from} — no position at all — reading as the earliest there is.
   *
   * <p>The horizon is the later one for every cursor this class has ever issued, since each was
   * derived from a {@code serverTime} no newer than this one. The comparison is what keeps that a
   * consequence rather than an assumption: a cursor minted against a clock that has since gone
   * backwards, or one carried over from another device, must not move the caller's watermark
   * <em>back</em> and re-serve pages it has already read on every poll from here on.
   */
  private static InstantPosition later(InstantPosition from, InstantPosition horizon) {
    if (from == null) {
      return horizon;
    }
    return POSITION_ORDER.compare(from, horizon) >= 0 ? from : horizon;
  }

  /**
   * The payload's own fields, plus the type the handler already knew. Converting through a map is
   * what makes the type a sibling rather than a wrapper; see {@code ChangeResponse}'s javadoc for
   * why that distinction is load-bearing rather than cosmetic.
   */
  @SuppressWarnings("unchecked")
  private ChangeResponse toChange(SyncRecord record) {
    Map<String, Object> fields = objectMapper.convertValue(record.payload(), Map.class);
    return new ChangeResponse(record.entityType(), fields);
  }

  private static DeletionResponse toDeletion(SyncRecord record) {
    return new DeletionResponse(record.entityType(), record.entityId(), record.deletedAt());
  }
}
