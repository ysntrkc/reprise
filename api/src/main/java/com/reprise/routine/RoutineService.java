package com.reprise.routine;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.common.dto.CursorPage;
import com.reprise.common.util.UuidV7;
import com.reprise.exception.BusinessRuleException;
import com.reprise.exception.FieldViolationException;
import com.reprise.exception.PerSetTargetsUnsupportedException;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.exception.VersionConflictException;
import com.reprise.place.PlaceLinkResolver;
import com.reprise.routine.dto.request.CreateRoutineRequest;
import com.reprise.routine.dto.request.DraftRoutineRequest;
import com.reprise.routine.dto.request.PatchRoutineRequest;
import com.reprise.routine.dto.request.ReplaceRoutineRequest;
import com.reprise.routine.dto.request.RoutineExerciseFields;
import com.reprise.routine.dto.response.RoutineDetailResponse;
import com.reprise.routine.dto.response.RoutineSummaryResponse;
import com.reprise.session.SessionReader;
import com.reprise.session.dto.response.WorkoutSessionResponse;

import lombok.RequiredArgsConstructor;

/**
 * The routine aggregate's only writer, and its reader.
 *
 * <p>The class is package-private and its methods are public, as in {@code ExerciseCatalogService}:
 * Spring computes no transaction attribute for a non-public method, so a package-private one would
 * carry {@code @Transactional} annotations that silently do nothing.
 */
@Service
@RequiredArgsConstructor
class RoutineService {

  private static final DraftRoutineRequest EMPTY_DRAFT_REQUEST =
      new DraftRoutineRequest(null, null, null);

  private final RoutineRepository routineRepository;
  private final RoutineExerciseRepository routineExerciseRepository;
  private final RoutineExerciseResolver routineExerciseResolver;
  private final RoutineExerciseReconciler routineExerciseReconciler;
  private final RoutineMapper routineMapper;
  private final EntityManager entityManager;
  private final Clock clock;
  private final SessionReader sessionReader;
  private final RoutineReplaceWriter routineReplaceWriter;
  private final PlaceLinkResolver placeLinkResolver;

  /**
   * A routine and its whole exercise list, in one transaction. The checks, seeding and dense order
   * run in {@link RoutineEntryChecks#denseChecked}, which carries the step order and why it is that
   * order.
   *
   * <p>The parent is flushed and the children are not. The flush is what puts a re-used primary key
   * inside this method, where it can become the documented 409; the children need no such
   * translation, so their insert can wait for the commit. Their response fields are read from the
   * instances built here, none of which the flush would change.
   */
  // noRollbackFor: requireIdentified/requireDistinctIds/requireVisible all throw before any write
  // — RoutineSyncHandler#create depends on that: a caught-and-recovered FieldViolationException
  // still marks a REQUIRES_NEW transaction rollback-only unless named here, so the commit at
  // MutationApplier's return would throw UnexpectedRollbackException regardless of what the
  // handler returns. BusinessRuleException is named too though nothing in this method throws it
  // today — RoutineSyncHandler#apply already catches it alongside FieldViolationException, for
  // symmetry with SessionSyncHandler, so the first routine business rule this method grows must
  // not silently reintroduce the defect this noRollbackFor exists to close.
  @Transactional(noRollbackFor = {BusinessRuleException.class, FieldViolationException.class})
  public RoutineDetailResponse create(UUID userId, CreateRoutineRequest request, UUID mutationId) {
    List<RoutineExerciseFields> dense =
        RoutineEntryChecks.denseChecked(routineExerciseResolver, userId, request.exercises());
    Routine routine =
        RoutineFieldWriter.insert(
            routineRepository, userId, request, placeLinkResolver, mutationId);
    List<RoutineExercise> children = RoutineExerciseReconciler.children(routine.getId(), dense);
    routineExerciseRepository.saveAll(children);
    return routineMapper.toDetail(routine, children);
  }

  /**
   * A routine composed from one of the caller's sessions. The session is read through {@link
   * SessionReader} — public since sub-project 2c, which made this its first cross-package consumer
   * — so the 404 for an absent, tombstoned or another user's session is the session aggregate's own
   * answer rather than a second copy of the rule living here.
   *
   * <p>Derivation: {@link RoutineDraftFactory}. The write reuses {@link #create}'s own path, so a
   * composed routine passes exactly the rules a hand-written one does — including exercise
   * visibility: unlike {@code SessionFromRoutineDrafter}, this path does not skip it. The check
   * runs unconditionally, precisely as it does for a hand-written routine, so an entry whose
   * exercise has since been soft-deleted is refused the same 400 either way — {@code
   * ExerciseRepository#findVisibleIds} filters {@code deletedAt IS NULL}, and the caller's own
   * session can still name an exercise they deleted after logging it. Running the check anyway
   * costs one query and keeps this path from being the one place a routine can acquire an unchecked
   * reference.
   */
  @Transactional(noRollbackFor = {BusinessRuleException.class, FieldViolationException.class})
  public RoutineDetailResponse draftFromSession(
      UUID userId, UUID sessionId, DraftRoutineRequest request, boolean preview) {
    WorkoutSessionResponse session = sessionReader.get(userId, sessionId);
    DraftRoutineRequest effective = request == null ? EMPTY_DRAFT_REQUEST : request;
    UUID routineId = effective.id() == null ? UuidV7.generate() : effective.id();
    CreateRoutineRequest composed = RoutineDraftFactory.compose(session, effective, routineId);
    return preview ? previewCreate(userId, composed) : create(userId, composed, null);
  }

  /** The create path's checks, seeding and dense order, mapped from rows that are never saved. */
  private RoutineDetailResponse previewCreate(UUID userId, CreateRoutineRequest request) {
    List<RoutineExerciseFields> dense =
        RoutineEntryChecks.denseChecked(routineExerciseResolver, userId, request.exercises());
    Routine routine = RoutineFieldWriter.unsaved(userId, request, placeLinkResolver);
    return routineMapper.toDetail(
        routine, RoutineExerciseReconciler.children(routine.getId(), dense));
  }

  /**
   * A routine and its whole exercise list, replaced outright.
   *
   * <p>The routine is resolved and its version checked before the payload is looked at. A caller
   * who may not touch this routine has to be refused the same way whatever they sent, or the
   * refusal differs by payload and thereby confirms the routine exists; and a stale {@code
   * If-Match} means re-reading anyway, so judging the payload it arrived with buys nothing.
   *
   * <p>Everything past the version check — the exercise rules, the forced version increment, the
   * {@code updated_at} touch — is {@link RoutineReplaceWriter#replace}'s, whose own javadoc carries
   * the reasoning this method used to. {@code mutationId} is the sync push's own id for the write;
   * REST passes {@code null}.
   */
  // noRollbackFor: requireVersion/requireIdentified/requireDistinctIds/requireVisible all throw
  // before any write, same argument as WorkoutSessionService#replace — RoutineSyncHandler needs
  // each of these to survive as this method's own return rather than as an
  // UnexpectedRollbackException at MutationApplier's commit. BusinessRuleException is named for
  // the same forward-safety reason create's own noRollbackFor names it.
  @Transactional(
      noRollbackFor = {
        VersionConflictException.class,
        BusinessRuleException.class,
        FieldViolationException.class,
        PerSetTargetsUnsupportedException.class
      })
  public RoutineDetailResponse replace(
      UUID userId, UUID routineId, int ifMatch, ReplaceRoutineRequest request, UUID mutationId) {
    Routine routine = require(userId, routineId);
    RoutineFieldWriter.requireVersion(routine, ifMatch);
    return routineReplaceWriter.replace(userId, routineId, routine, request, mutationId);
  }

  /**
   * Some of a routine's own fields, and nothing else. Which ones is {@link
   * RoutineFieldWriter#apply(Routine, PatchRoutineRequest, PlaceLinkResolver)}'s rule; the exercise
   * list is out of reach because {@link PatchRoutineRequest} has no such field.
   *
   * <p><b>No forced increment, unlike replace</b>, whose whole effect can live in the children and
   * leave {@code routines} clean. A patch cannot reach a child, so a row Hibernate finds clean is a
   * row nothing changed, and spending a version for it would 409 the client's next write on behalf
   * of a request that did nothing. Deltas measured in {@code RoutinePatchIT}: <b>+1 when a field
   * changes, 0 when none does.</b>
   */
  @Transactional
  public RoutineDetailResponse patch(
      UUID userId, UUID routineId, int ifMatch, PatchRoutineRequest request) {
    Routine routine = require(userId, routineId);
    RoutineFieldWriter.requireVersion(routine, ifMatch);
    Integer versionBefore = routine.getVersion();
    RoutineFieldWriter.apply(routine, request, placeLinkResolver);
    Routine flushed = routineRepository.saveAndFlush(routine);
    if (request.clientUpdatedAt() != null) {
      routineRepository.recordClientStamp(flushed, versionBefore, null);
    }
    return routineMapper.toDetail(
        flushed,
        routineExerciseRepository.findByRoutineIdAndDeletedAtIsNullOrderByOrderIndexAsc(routineId));
  }

  /**
   * A new routine, copied from the source, owned by the same caller. The source is resolved through
   * {@link #require}, the same gate {@code get} uses, so duplicating a stranger's routine is a 404
   * rather than a 403 that would confirm it exists.
   *
   * <p><b>Not read as a single-instant snapshot.</b> The source's own fields and its live children
   * are two separate reads, unlocked, at whatever isolation the connection defaults to — this
   * codebase sets none, so {@code READ COMMITTED}. A {@code replace} committing between the two
   * reads could leave the copy holding the source's old name beside its new child list, a
   * combination no version of the source ever actually held. Low-probability, and unlike this
   * branch's other writes it is named here rather than guarded against, because {@code duplicate}
   * takes no lock of its own to guard with.
   *
   * <p>A concurrent {@code delete} between the same two reads is stranger, and no less real: {@link
   * #require} resolves the source while still live, and if the delete's tombstone commits before
   * the child read, {@code findByRoutineIdAndDeletedAtIsNullOrderByOrderIndexAsc} finds nothing:
   * every row the delete just tombstoned is excluded, so the result is a copy with the source's
   * name, no exercises, and an {@code originRoutineId} naming a routine already gone.
   *
   * <p><b>No exercise-visibility check runs here, deliberately.</b> {@code create} and {@code
   * replace} call {@link RoutineExerciseResolver#requireVisible} because their entries name
   * exercise ids the client chose freely; every id copied here already lives inside the caller's
   * own routine and already passed that gate once, when the source itself was written. An id
   * soft-deleted since then still copies the same reference the source carries — not a new hole.
   *
   * <p>No {@code If-Match}: this creates a row rather than modifying one. <b>The copy's version
   * starts at 0</b>, as any newly inserted row's does, and <b>the source's version does not move at
   * all</b> — duplicate reads the source but never writes it. Both measured in {@code
   * RoutineDuplicateIT}.
   */
  @Transactional
  public RoutineDetailResponse duplicate(UUID userId, UUID routineId) {
    Routine source = require(userId, routineId);
    List<RoutineExercise> sourceChildren =
        routineExerciseRepository.findByRoutineIdAndDeletedAtIsNullOrderByOrderIndexAsc(routineId);
    Routine copy =
        routineRepository.saveAndFlush(
            RoutineFieldWriter.copyOf(userId, source, placeLinkResolver));
    List<RoutineExercise> children =
        RoutineExerciseReconciler.copyChildren(copy.getId(), sourceChildren);
    routineExerciseRepository.saveAll(children);
    return routineMapper.toDetail(copy, children);
  }

  /**
   * The routine and every live exercise it still has, tombstoned together at one instant. Archiving
   * does neither: {@code is_archived} hides a routine the client keeps, {@code deleted_at} is
   * BR-08's tombstone and makes it a 404 everywhere.
   *
   * <p><b>The lock comes first, before any child row is read or written</b>, and it is explicit so
   * that the order does not depend on which {@code UPDATE} a flush happens to emit first. {@code
   * replace} takes an exclusive lock on this same row before its child SQL, in a different mode —
   * {@code PESSIMISTIC_FORCE_INCREMENT}, because its effect can live entirely in the children;
   * {@code PESSIMISTIC_WRITE} here, because a tombstone already dirties the row. A delete taking
   * the two rows the other way round makes a concurrent replace and delete of one routine a
   * deadlock, which PostgreSQL breaks with {@code 40P01} and the advice's catch-all reports as a
   * 500.
   *
   * <p>The tombstone is a real field change, so the version delta is Hibernate's own <b>+1</b>.
   */
  // noRollbackFor: requireVersion throws before any write, same argument as
  // WorkoutSessionService#delete — RoutineSyncHandler needs a stale If-Match to survive as this
  // method's own VersionConflictException rather than as an UnexpectedRollbackException at
  // MutationApplier's commit. BusinessRuleException is named for the same forward-safety reason
  // create's own noRollbackFor names it, though nothing in this method throws it today.
  @Transactional(noRollbackFor = {VersionConflictException.class, BusinessRuleException.class})
  public void delete(UUID userId, UUID routineId, int ifMatch) {
    Routine routine = require(userId, routineId);
    RoutineFieldWriter.requireVersion(routine, ifMatch);
    entityManager.lock(routine, LockModeType.PESSIMISTIC_WRITE);
    Instant deletedAt = clock.instant();
    routine.setDeletedAt(deletedAt);
    routineRepository.saveAndFlush(routine);
    routineExerciseReconciler.tombstoneAll(routineId, deletedAt);
  }

  /**
   * One routine of the caller's own, with the exercises it still has. {@code noRollbackFor} for the
   * reason {@code WorkoutSessionService.get} records in full — a participating transaction that
   * throws marks the change feed's shared one rollback-only, which no {@code catch} can undo — kept
   * symmetrical with that one even though {@code RoutineFeedReader.pull} explains why this side
   * cannot currently reach the throw.
   */
  @Transactional(readOnly = true, noRollbackFor = ResourceNotFoundException.class)
  public RoutineDetailResponse get(UUID userId, UUID routineId) {
    return assembleLive(require(userId, routineId));
  }

  RoutineDetailResponse assembleLive(Routine routine) {
    return RoutineDetailReader.readLive(routineExerciseRepository, routineMapper, routine);
  }

  /**
   * {@link #get}'s own assembly, without {@link #require}'s "not tombstoned" filter — for {@code
   * RoutineSyncHandler} to build the server's copy of a row it has already resolved as the caller's
   * own and tombstoned. Spec §3.4: an edit against a deleted row is a conflict the user resolves by
   * seeing what was there, not a silent 404. Package-private and uninterfaced: it runs inside the
   * caller's own already-open transaction and needs no boundary of its own. Mechanism and reasoning
   * for the child list it returns: {@link RoutineDetailReader#readIncludingTombstoned}.
   */
  RoutineDetailResponse assembleIncludingTombstoned(Routine routine) {
    return RoutineDetailReader.readIncludingTombstoned(
        routineExerciseRepository, routineMapper, routine);
  }

  /** One page of the caller's routines. Mechanism and reasoning: {@link RoutinePageReader#list}. */
  @Transactional(readOnly = true)
  public CursorPage<RoutineSummaryResponse> list(UUID userId, RoutineSearchCriteria criteria) {
    return RoutinePageReader.list(
        routineRepository, routineExerciseRepository, routineMapper, userId, criteria);
  }

  /** A routine the caller may see. Mechanism and reasoning: {@link RoutineDetailReader#require}. */
  private Routine require(UUID userId, UUID routineId) {
    return RoutineDetailReader.require(routineRepository, userId, routineId);
  }
}
