package com.reprise.sync.dto.response;

import java.time.Instant;
import java.util.List;

import com.reprise.sync.SyncEntityType;

/**
 * One merged page of the change feed, fanned out across every handler and folded back into a single
 * {@code (updated_at, id)} order. {@code changes} carries live rows' payloads; {@code deletions}
 * carries tombstones separately, since a client applies the two differently.
 *
 * <p>{@code nextCursor} is deliberately not always the last row's own position — see {@code
 * PullAssembler}'s javadoc for the safety lag that can rewind it. It is never null, on an empty
 * page included, for the reason recorded there.
 *
 * <p>A {@code ?full=true} pull fills {@code deletions} too. Spec §4.4 describes that route as
 * returning "every live row the user owns", which reads as changes only; the feed does not
 * special-case tombstones on any path, and sending them costs a client nothing — a deletion it has
 * already applied, or one for a row it never held, is a no-op either way, and withholding them
 * would deny a client reloading while a second device deletes rows the only trace of those
 * deletions it is going to get.
 *
 * <p>{@code omittedTypes} names the types this server serves that the caller's {@code types}
 * parameter did not ask for. It is the half of type negotiation that keeps filtering honest: a
 * server that simply withholds what a client cannot read turns a loud, self-announcing stall into a
 * table that is silently and permanently empty, which is strictly the worse failure. Empty for
 * every caller that named no types, and for every caller current with this server.
 *
 * <p><b>A client whose readable set grows must re-read the feed from the beginning.</b> The cursor
 * is one global {@code (updated_at, id)} position over the merged feed, so it advances past the
 * rows a filter withheld; those rows then sit behind the client's own watermark and no incremental
 * pull will ever offer them again. {@code ?full=true} is the only way back, and the client owes
 * itself exactly one on the first pull after it learns a new type.
 *
 * <p>Each element of {@code changes} is a {@link ChangeResponse}: the row's own fields with its
 * {@code entityType} declared as a sibling key rather than a wrapper, so a client can classify a
 * row without guessing its type from payload shape. See {@code ChangeResponse}'s javadoc for why
 * flat is load-bearing.
 */
public record PullResponse(
    List<ChangeResponse> changes,
    List<DeletionResponse> deletions,
    String nextCursor,
    boolean hasMore,
    Instant serverTime,
    List<SyncEntityType> omittedTypes) {}
