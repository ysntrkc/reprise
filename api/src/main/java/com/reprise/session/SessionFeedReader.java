package com.reprise.session;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;

import com.reprise.common.util.CursorCodec.InstantPosition;
import com.reprise.sync.SyncEntityType;
import com.reprise.sync.SyncRecord;

/**
 * One page of the session aggregate's change feed: the keyset walk and the payload resolve that
 * {@link SessionSyncHandler#pull} performed inline until the vanished-row guard needed room.
 *
 * <p>Separate from {@link SessionSyncHandler} because that class sat three lines under the
 * three-hundred-line ceiling and holds two jobs — applying a pushed mutation and serving the feed —
 * that share nothing but a repository. The vanished-row guard and the reasoning it needs did not
 * fit, and splitting the smaller job out is what the ceiling is for. {@code RoutineFeedReader} is
 * the same split on the other aggregate, made at the same time so the two handlers stay the
 * analogues their javadoc claims they are; the behaviour that must not drift between them is {@link
 * SyncRecord#ofRow}, which both readers call.
 *
 * <p><b>{@code static}, with the repository and service arriving as parameters</b>, for the same
 * reason {@link SessionDetailAssembler#assemble} and {@code RoutineDetailReader.read} are: it keeps
 * {@link SessionSyncHandler}'s own constructor unchanged, so extracting this collaborator touches
 * no test that builds a handler by hand.
 */
final class SessionFeedReader {

  private SessionFeedReader() {}

  /**
   * This type's changes for one user, ordered by {@code (updated_at, id)} strictly after {@code
   * from}, tombstones included and rows that vanished mid-walk excluded — {@link SyncRecord#ofRow}
   * carries why such a row is dropped from the page rather than allowed to fail it.
   */
  static List<SyncRecord> pull(
      WorkoutSessionRepository repository,
      WorkoutSessionService sessions,
      UUID userId,
      InstantPosition from,
      int limit) {
    InstantPosition after = InstantPosition.orStart(from);
    return repository
        .findChangedForUser(userId, after.updatedAt(), after.id(), Limit.of(limit))
        .stream()
        .map(row -> toRecord(sessions, row))
        .flatMap(Optional::stream)
        .toList();
  }

  private static Optional<SyncRecord> toRecord(WorkoutSessionService sessions, WorkoutSession row) {
    return SyncRecord.ofRow(
        SyncEntityType.WORKOUT_SESSION,
        row.getId(),
        row.getUpdatedAt(),
        row.getDeletedAt(),
        () -> sessions.get(row.getUserId(), row.getId()));
  }
}
