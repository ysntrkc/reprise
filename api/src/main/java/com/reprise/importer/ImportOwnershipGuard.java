package com.reprise.importer;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import org.springframework.stereotype.Component;

import com.reprise.exception.ForbiddenOperationException;
import com.reprise.session.SessionOwnership;
import com.reprise.session.dto.response.SessionExportRow;

import lombok.RequiredArgsConstructor;

/**
 * Refuses a confirm that carries anybody else's id, at every level a session has.
 *
 * <p>The whole payload fails on one foreign id, before anything is written and inside the caller's
 * transaction. A partial apply would leave the user with a half-imported file and no way to tell
 * which half, and a check made after the first write would already have written it.
 *
 * <p><b>All three levels, not just the root.</b> A payload can carry the caller's own session id
 * and a stranger's {@code session_exercise_id} under it; checking only the session would let that
 * through.
 *
 * <p>An id that names no row is allowed: clients mint their own UUIDv7 ids offline, so an unknown
 * id is a row that does not exist yet. {@link SessionOwnership} answers the narrower question -- of
 * the ids that do name a row, which are someone else's.
 */
@Component
@RequiredArgsConstructor
class ImportOwnershipGuard {

  private final SessionOwnership ownership;

  void require(UUID userId, List<SessionExportRow> rows) {
    refuse("session", ownership.foreignSessionIds(userId, ids(rows, SessionExportRow::sessionId)));
    refuse(
        "session exercise",
        ownership.foreignSessionExerciseIds(
            userId, ids(rows, SessionExportRow::sessionExerciseId)));
    refuse("set", ownership.foreignSetIds(userId, ids(rows, SessionExportRow::setId)));
  }

  private static void refuse(String level, Set<UUID> foreign) {
    if (!foreign.isEmpty()) {
      throw new ForbiddenOperationException(
          "the file carries a " + level + " that belongs to another account");
    }
  }

  private static Collection<UUID> ids(
      List<SessionExportRow> rows, Function<SessionExportRow, UUID> id) {
    return rows.stream()
        .map(id)
        .filter(Objects::nonNull)
        .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
  }
}
