package com.reprise.routine;

import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.exception.ResourceNotFoundException;
import com.reprise.routine.dto.response.RoutineDetailResponse;

import lombok.RequiredArgsConstructor;

/**
 * Delegates to {@link RoutineDetailReader#read}, which resolves ownership, filters tombstones and
 * loads the live entry list. The ownership rule lives in exactly one place — {@link
 * RoutineDetailReader} — used by both {@link RoutineService#get} and this port, rather than being
 * restated behind it where it could drift from the one every routine route uses.
 *
 * <p><b>{@code noRollbackFor}, on a method that writes nothing</b> — the identical guard and the
 * identical reasoning {@code WorkoutSessionService#get} carries for its own {@code
 * ResourceNotFoundException}. Both callers of this port — {@code SessionFromRoutineDrafter#draft}
 * and {@code SessionRoutineLinkResolver#resolve} — read the routine before either writes anything,
 * so there is never partial work here for a rollback to undo. Without this, a caller that
 * participates in an already-open transaction (both do — this port carries no propagation of its
 * own) would find that transaction marked rollback-only the moment this method throws, regardless
 * of what the outer method's own {@code noRollbackFor} says: a participating transaction that
 * throws marks the shared one rollback-only, and a caller catching the exception is not enough on
 * its own to undo that. {@code SessionRoutineLinkResolver} depends on this: it catches {@link
 * ResourceNotFoundException} here and raises a {@link
 * com.reprise.exception.FieldViolationException} instead, and without this annotation the commit at
 * {@code WorkoutSessionService#create}'s own boundary would still throw {@code
 * UnexpectedRollbackException} — a 500 in place of the 400 the resolver exists to produce.
 *
 * <p>Not {@link RoutineService} itself. When this port was written no cycle existed — {@code
 * RoutineService} depended on nothing outside this package. Sub-project 2c then gave {@code
 * RoutineService} a dependency on {@code SessionReader} and gave {@code SessionFromRoutineDrafter}
 * — the collaborator {@code WorkoutSessionService}, {@code SessionReader}'s implementation,
 * delegates {@code draftFromRoutine} to — a dependency on this port, so both edges now exist, two
 * hops apart on the session side rather than one. Routing this port through {@code RoutineService}
 * would still close them into a cycle — {@code RoutineService} → {@code SessionReader} → {@code
 * SessionFromRoutineDrafter} → {@code RoutineTemplate} → {@code RoutineService} — that Spring Boot
 * 3.5 refuses to start with: {@code spring.main.allow-circular-references} is not set anywhere in
 * this project. Depending on {@link RoutineDetailReader} instead keeps this port one dependency
 * level shallower than {@code RoutineService}, so that cycle can never form.
 */
@Component
@RequiredArgsConstructor
class RoutineTemplateAdapter implements RoutineTemplate {

  private final RoutineRepository routineRepository;
  private final RoutineExerciseRepository routineExerciseRepository;
  private final RoutineMapper routineMapper;

  @Override
  @Transactional(readOnly = true, noRollbackFor = ResourceNotFoundException.class)
  public RoutineDetailResponse forOwner(UUID userId, UUID routineId) {
    return RoutineDetailReader.read(
        routineRepository, routineExerciseRepository, routineMapper, userId, routineId);
  }
}
