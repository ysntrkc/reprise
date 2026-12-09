package com.reprise.session;

import java.time.LocalDate;
import java.util.UUID;

import jakarta.persistence.criteria.Subquery;

import org.springframework.data.jpa.domain.Specification;

/**
 * The history query, one filter per method. Composed by {@code SessionPageReader.specification};
 * {@code SessionRepositoryIT} also drives them directly against the repository.
 *
 * <p>Specifications rather than one {@code @Query}: six optional filters and a keyset predicate
 * measured 31 lines as a single annotated method, against a {@code MethodLength max=30} that is
 * part of the build gate, and a seventh filter would have broken it again. Each method here is also
 * testable on its own, which a chain of {@code (:x IS NULL OR …)} is not.
 */
final class SessionSpecifications {

  private SessionSpecifications() {}

  static Specification<WorkoutSession> ownedBy(UUID userId) {
    return (root, query, cb) -> cb.equal(root.get("userId"), userId);
  }

  static Specification<WorkoutSession> notDeleted() {
    return (root, query, cb) -> cb.isNull(root.get("deletedAt"));
  }

  static Specification<WorkoutSession> performedOnOrAfter(LocalDate from) {
    return from == null
        ? null
        : (root, query, cb) -> cb.greaterThanOrEqualTo(root.get("performedOn"), from);
  }

  static Specification<WorkoutSession> performedOnOrBefore(LocalDate to) {
    return to == null
        ? null
        : (root, query, cb) -> cb.lessThanOrEqualTo(root.get("performedOn"), to);
  }

  static Specification<WorkoutSession> atPlace(UUID placeId) {
    return placeId == null ? null : (root, query, cb) -> cb.equal(root.get("placeId"), placeId);
  }

  static Specification<WorkoutSession> fromRoutine(UUID routineId) {
    return routineId == null
        ? null
        : (root, query, cb) -> cb.equal(root.get("routineId"), routineId);
  }

  static Specification<WorkoutSession> withStatus(SessionStatus status) {
    return status == null ? null : (root, query, cb) -> cb.equal(root.get("status"), status);
  }

  /**
   * Sessions holding at least one live exercise that names this catalogue id.
   *
   * <p>An {@code EXISTS} subquery rather than a join: a session that performed the exercise twice
   * must come back once, and a join would return it twice.
   */
  static Specification<WorkoutSession> containsExercise(UUID exerciseId) {
    if (exerciseId == null) {
      return null;
    }
    return (root, query, cb) -> {
      Subquery<UUID> sub = query.subquery(UUID.class);
      var child = sub.from(SessionExercise.class);
      sub.select(child.get("id"))
          .where(
              cb.equal(child.get("sessionId"), root.get("id")),
              cb.isNull(child.get("deletedAt")),
              cb.equal(child.get("exerciseId"), exerciseId));
      return cb.exists(sub);
    };
  }

  /**
   * The keyset predicate, strictly after the cursor in the page's own order.
   *
   * <p>Both comparisons are {@code <} because the order is {@code DESC} on both columns — the
   * mirror of the routine page reader's {@code >}, which orders ascending. The id half is not
   * decoration: two sessions performed on the same day tie on the first column, and without the
   * tie-break the second page skips or repeats one of them.
   */
  static Specification<WorkoutSession> after(LocalDate afterDate, UUID afterId) {
    if (afterDate == null) {
      return null;
    }
    return (root, query, cb) ->
        cb.or(
            cb.lessThan(root.get("performedOn"), afterDate),
            cb.and(
                cb.equal(root.get("performedOn"), afterDate),
                cb.lessThan(root.get("id"), afterId)));
  }
}
