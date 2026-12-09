package com.reprise.session;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;

import com.reprise.common.dto.CursorPage;
import com.reprise.common.dto.CursorRequest;
import com.reprise.common.util.CursorCodec;
import com.reprise.common.util.CursorCodec.Position;
import com.reprise.session.dto.response.WorkoutSessionSummary;

/**
 * One page of a caller's session history, and the live exercise count it carries.
 *
 * <p>Separate from {@link WorkoutSessionService} for the reason {@link SessionFieldWriter} and
 * {@link SessionPayloadRules} are: the service class sits under Checkstyle's {@code FileLength
 * max=300} with three more tasks still to extend it, so the history read — the query, the cursor
 * and the count a page is built from — belongs to its own collaborator, the same shape {@link
 * com.reprise.routine.RoutinePageReader} already established for routines.
 *
 * <p><b>The method is {@code static}, and the repositories and mapper arrive as parameters</b>, for
 * the identical reason {@code RoutinePageReader.list} does: it keeps {@code
 * WorkoutSessionService}'s own constructor unchanged, so adding this collaborator touches no test
 * file that builds a {@code WorkoutSessionService} by hand.
 */
final class SessionPageReader {

  /**
   * {@code idx_sessions_user_performed} covers only the leading {@code user_id, performed_on DESC};
   * it carries no {@code id} column. The {@code id DESC} tie-break is not indexed — {@link
   * SessionSpecifications#after} supplies it in the predicate instead, and both comparisons there
   * are {@code <} because both columns sort descending here.
   */
  private static final Sort HISTORY_ORDER =
      Sort.by(Sort.Order.desc("performedOn"), Sort.Order.desc("id"));

  private SessionPageReader() {}

  /**
   * One page of the caller's sessions, newest first.
   *
   * <p>The page is cut from the entities and mapped afterwards, as {@code RoutinePageReader.list}
   * does: the cursor's sort key is a column of the entity ({@code performedOn}, tie-broken by
   * {@code id}), and a summary carries no such column to look it back up from.
   *
   * <p>The exercise count of the whole page is gathered in one query, after the over-fetched row
   * has been dropped — counting per session would be an N+1 over the page, and counting before the
   * cut would ask about a row the client never sees.
   */
  static CursorPage<WorkoutSessionSummary> list(
      WorkoutSessionRepository workoutSessionRepository,
      SessionExerciseRepository sessionExerciseRepository,
      SessionMapper sessionMapper,
      UUID userId,
      SessionSearchCriteria criteria) {
    int limit = new CursorRequest(criteria.cursor(), criteria.limit()).limit();
    List<WorkoutSession> fetched =
        workoutSessionRepository
            .findAll(specification(userId, criteria), PageRequest.of(0, limit + 1, HISTORY_ORDER))
            .getContent();
    CursorPage<WorkoutSession> page =
        CursorPage.of(
            fetched, limit, session -> new Position(session.getPerformedOn(), session.getId()));
    Map<UUID, Integer> counts = liveExerciseCounts(sessionExerciseRepository, page.items());
    return page.map(
        session -> sessionMapper.toSummary(session, counts.getOrDefault(session.getId(), 0)));
  }

  /**
   * Every optional filter, composed with the owner scope, the tombstone filter and the keyset
   * predicate. Each method on {@link SessionSpecifications} answers {@code null} for an absent
   * filter rather than an always-true predicate, and the nulls are dropped here.
   *
   * <p>Dropped here rather than left to {@code Specification.allOf(...)}: it used to ignore a
   * {@code null} member, and as of the Spring Data JPA that ships with Boot 4 it throws {@code
   * IllegalArgumentException("Other specification must not be null")} on the first one. So an
   * unfiltered list is a 500 on every unfiltered listing — which is to say on the common case,
   * since eight of these nine are absent whenever the caller passes no filters at all.
   */
  private static Specification<WorkoutSession> specification(
      UUID userId, SessionSearchCriteria criteria) {
    Position cursorPosition =
        criteria.cursor() == null ? null : CursorCodec.decode(criteria.cursor());
    return Specification.allOf(
        Stream.of(
                SessionSpecifications.ownedBy(userId),
                SessionSpecifications.notDeleted(),
                SessionSpecifications.performedOnOrAfter(criteria.from()),
                SessionSpecifications.performedOnOrBefore(criteria.to()),
                SessionSpecifications.atPlace(criteria.placeId()),
                SessionSpecifications.fromRoutine(criteria.routineId()),
                SessionSpecifications.withStatus(criteria.status()),
                SessionSpecifications.containsExercise(criteria.exerciseId()),
                SessionSpecifications.after(
                    cursorPosition == null ? null : cursorPosition.date(),
                    cursorPosition == null ? null : cursorPosition.id()))
            .filter(Objects::nonNull)
            .toList());
  }

  /**
   * How many live exercises each session on the page still has, in one query for all of them. A
   * session with none is absent from the map rather than holding zero, so every caller reads it
   * through a default — the same shape {@code RoutinePageReader.liveChildCounts} uses for a
   * routine's own children.
   *
   * <p>The empty page returns early to save a round trip, for no stronger reason than that: Spring
   * Data's derived {@code …In(…)} converts an empty collection to a bound {@code NULL} rather than
   * rewriting the clause, so {@code session_id IN (NULL)} would match zero rows either way — the
   * same reasoning {@link SessionExerciseRepository#findBySessionIdInAndDeletedAtIsNull}'s own
   * javadoc gives.
   */
  private static Map<UUID, Integer> liveExerciseCounts(
      SessionExerciseRepository sessionExerciseRepository, List<WorkoutSession> page) {
    if (page.isEmpty()) {
      return Map.of();
    }
    Map<UUID, Integer> counts = new HashMap<>();
    for (SessionExercise child :
        sessionExerciseRepository.findBySessionIdInAndDeletedAtIsNull(
            page.stream().map(WorkoutSession::getId).toList())) {
      counts.merge(child.getSessionId(), 1, Integer::sum);
    }
    return counts;
  }
}
