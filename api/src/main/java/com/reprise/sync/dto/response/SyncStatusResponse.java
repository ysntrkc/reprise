package com.reprise.sync.dto.response;

import java.time.Instant;

/**
 * Three facts about the server a client cannot establish for itself.
 *
 * <p>{@code serverTime} is how far the device's own clock has drifted, so a UI can date things
 * honestly.
 *
 * <p>{@code latestChangeAt} is the newest {@code updated_at} the caller owns, across every synced
 * type — a cheap check before a full request. It is <em>not</em> lagged, while {@code nextCursor}
 * on a pull is pinned no later than {@code serverTime − PullAssembler.LAG}. A client that tests
 * {@code latestChangeAt > storedCursor} will therefore keep seeing "something to pull" for up to
 * LAG seconds after it has in fact pulled everything, and will re-poll that many times. The
 * condition clears itself once the horizon passes the change, so this costs empty pulls, never
 * correctness.
 *
 * <p>{@code tombstoneHorizon} is the <b>oldest tombstone still present</b> for the caller — the
 * minimum, across the synced types, of each type's oldest surviving {@code deleted_at}. It is a
 * reading of the table and nothing more.
 *
 * <p>It is <b>not a purge boundary</b>. Nothing deletes tombstones today: the application's only
 * scheduled jobs are {@code AuthTokenCleanupJob} and {@code CatalogImportJob}, and neither touches
 * one, so in practice every tombstone ever written is still there and this field simply reports the
 * caller's first-ever deletion. Nor is it the input to the incremental-versus-full decision that
 * spec §4.6 assigns it. That decision needs the newest point at which tombstones could already have
 * been lost — a maximum across types — and a minimum answers a strictly weaker question, going
 * unsafe only once <em>every</em> type has lost history. <b>A client must not use this field to
 * choose between an incremental pull and {@code ?full=true} until tombstone retention actually
 * exists</b>; until then no tombstone is lost, so an incremental pull cannot miss a deletion, and
 * the choice does not arise. When retention lands, the metric it needs is defined then, against the
 * job that creates the risk.
 *
 * <p>{@code latestChangeAt} and {@code tombstoneHorizon} are both nullable: a user with no rows has
 * no newest change, and a user who has deleted nothing has no horizon. They serialise as absent
 * rather than as {@code null} — {@code spring.jackson.default-property-inclusion} is {@code
 * non_null}. {@code serverTime} is never null.
 */
public record SyncStatusResponse(
    Instant serverTime, Instant latestChangeAt, Instant tombstoneHorizon) {}
