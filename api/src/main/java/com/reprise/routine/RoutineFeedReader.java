package com.reprise.routine;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;

import com.reprise.common.util.CursorCodec.InstantPosition;
import com.reprise.sync.SyncEntityType;
import com.reprise.sync.SyncRecord;

/**
 * One page of the routine aggregate's change feed — the direct analogue of {@code
 * SessionFeedReader}, whose own javadoc carries why both walks moved out of their handlers and why
 * they are {@code static} rather than beans.
 */
final class RoutineFeedReader {

  private RoutineFeedReader() {}

  /**
   * This type's changes for one user, ordered by {@code (updated_at, id)} strictly after {@code
   * from}, tombstones included and rows that vanished mid-walk excluded — {@link SyncRecord#ofRow}
   * carries why such a row is dropped rather than allowed to fail the page.
   *
   * <p><b>That drop is unreachable from here today, and the guard stays anyway</b>: {@link
   * RoutineDetailReader#require} resolves through {@code findById} and hits the persistence context
   * the keyset query has already filled, so a routine another device deletes mid-page is served
   * stale from that context rather than thrown, and converges on the next pull. That is an accident
   * of which repository call {@code require} happens to use — {@code SessionFeedReader} reaches the
   * identical window through a derived query and does throw — not a property of the feed, and it
   * would stop holding the moment {@code require}, or {@code PullAssembler.pull}'s single
   * transaction, changed. {@code RoutineSyncVanishedRowIT} pins both halves.
   */
  static List<SyncRecord> pull(
      RoutineRepository repository,
      RoutineService routines,
      UUID userId,
      InstantPosition from,
      int limit) {
    InstantPosition after = InstantPosition.orStart(from);
    return repository
        .findChangedForUser(userId, after.updatedAt(), after.id(), Limit.of(limit))
        .stream()
        .map(row -> toRecord(routines, row))
        .flatMap(Optional::stream)
        .toList();
  }

  private static Optional<SyncRecord> toRecord(RoutineService routines, Routine row) {
    return SyncRecord.ofRow(
        SyncEntityType.ROUTINE,
        row.getId(),
        row.getUpdatedAt(),
        row.getDeletedAt(),
        () -> routines.get(row.getOwnerId(), row.getId()));
  }
}
