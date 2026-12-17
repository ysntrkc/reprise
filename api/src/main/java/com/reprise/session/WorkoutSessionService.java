package com.reprise.session;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.reprise.common.dto.CursorPage;
import com.reprise.exception.BusinessRuleException;
import com.reprise.exception.FieldViolationException;
import com.reprise.exception.ResourceNotFoundException;
import com.reprise.exception.VersionConflictException;
import com.reprise.place.PlaceLinkResolver;
import com.reprise.session.dto.request.CompleteSessionRequest;
import com.reprise.session.dto.request.CreateSessionRequest;
import com.reprise.session.dto.request.DraftSessionRequest;
import com.reprise.session.dto.request.PatchSessionRequest;
import com.reprise.session.dto.request.ReplaceSessionRequest;
import com.reprise.session.dto.response.LastValuesResponse;
import com.reprise.session.dto.response.SessionExportRow;
import com.reprise.session.dto.response.SetEntry;
import com.reprise.session.dto.response.SummarySet;
import com.reprise.session.dto.response.WorkoutSessionResponse;
import com.reprise.session.dto.response.WorkoutSessionSummary;

import lombok.RequiredArgsConstructor;

/**
 * The session aggregate's only writer, and its reader — the direct analogue of {@code
 * RoutineService}, one level deeper: a session's children (exercises) have children of their own
 * (sets), where a routine's do not.
 *
 * <p>The class is package-private and its methods are public, as in {@code RoutineService} and
 * {@code ExerciseCatalogService}: Spring computes no transaction attribute for a non-public method,
 * so a package-private one would carry {@code @Transactional} annotations that silently do nothing.
 */
@Service
@RequiredArgsConstructor
class WorkoutSessionService implements SessionReader, SessionWriter {

  private final WorkoutSessionRepository workoutSessionRepository;
  private final SessionExerciseRepository sessionExerciseRepository;
  private final ExerciseSetRepository exerciseSetRepository;
  private final SessionExerciseReconciler sessionExerciseReconciler;
  private final SessionMapper sessionMapper;
  private final EntityManager entityManager;
  private final Clock clock;
  private final LastValuesReader lastValuesReader;
  private final SessionWritePipeline sessionWritePipeline;
  private final SessionFromRoutineDrafter sessionFromRoutineDrafter;
  private final SessionReplaceWriter sessionReplaceWriter;
  private final SessionRoutineLinkResolver sessionRoutineLinkResolver;
  private final ExportRowRepository exportRowRepository;
  private final PlaceLinkResolver placeLinkResolver;

  /**
   * Creates the whole aggregate in one transaction. BR-02 runs before {@link
   * SessionWritePipeline#insert} resolves references or writes rows; the pipeline owns BR-01 and
   * the remaining steps. New exercise references require visibility checks, unlike routine-sourced
   * entries. {@link SessionRoutineLinkResolver#resolve} validates the optional routine link before
   * insertion, including sessions composed offline that cannot reach {@code draftFromRoutine}.
   */
  @Override
  // noRollbackFor: requireCompletionInvariant/the payload rules all throw before any write.
  @Transactional(noRollbackFor = {BusinessRuleException.class, FieldViolationException.class})
  public WorkoutSessionResponse create(UUID userId, CreateSessionRequest request, UUID mutationId) {
    SessionFieldWriter.requireCompletionInvariant(request);
    UUID routineId = sessionRoutineLinkResolver.resolve(userId, request.routineId());
    return sessionWritePipeline.insert(userId, request, true, routineId, mutationId);
  }

  /**
   * A session and its whole exercise list, replaced outright. Resolution and the version check stay
   * here — {@link #require} is shared by five of this class's own methods — and everything else is
   * {@link SessionReplaceWriter#replace}'s, whose own javadoc carries the reasoning this method
   * used to.
   */
  @Override
  // noRollbackFor: requireVersion/requireCompletionInvariant/the payload rules all throw
  // before any write, same argument as RefreshRotationService#refresh.
  @Transactional(
      noRollbackFor = {
        VersionConflictException.class,
        BusinessRuleException.class,
        FieldViolationException.class
      })
  public WorkoutSessionResponse replace(
      UUID userId, UUID sessionId, int ifMatch, ReplaceSessionRequest request, UUID mutationId) {
    WorkoutSession session = require(userId, sessionId);
    SessionFieldWriter.requireVersion(session, ifMatch);
    return sessionReplaceWriter.replace(userId, sessionId, session, request, mutationId);
  }

  /**
   * Some of a session's own fields, and nothing else — the session analogue of {@link
   * com.reprise.routine.RoutineService#patch}. {@link PatchSessionRequest} carries no {@code
   * exercises}, {@code status} or {@code completedAt}, so the exercise list and BR-03's state
   * machine are out of reach by construction — proved by {@code WorkoutSessionServiceWriteTest}'s
   * {@code verifyNoInteractions} on SessionExerciseResolver, reconciler and exerciseSetRepository.
   *
   * <p><b>No lock, unlike {@link #replace}.</b> A patch can only dirty the session row itself, so a
   * row Hibernate finds clean is a row nothing changed, and forcing a version for it would 409 the
   * next write on behalf of a request that did nothing — the delta is Hibernate's own, measured in
   * {@code SessionPatchIT}.
   */
  @Override
  @Transactional
  public WorkoutSessionResponse patch(
      UUID userId, UUID sessionId, int ifMatch, PatchSessionRequest request) {
    WorkoutSession session = require(userId, sessionId);
    SessionFieldWriter.requireVersion(session, ifMatch);
    Integer versionBefore = session.getVersion();
    SessionFieldWriter.apply(session, request, placeLinkResolver);
    WorkoutSession flushed = workoutSessionRepository.saveAndFlush(session);
    if (request.clientUpdatedAt() != null) {
      workoutSessionRepository.recordClientStamp(flushed, versionBefore, null);
    }
    return SessionDetailAssembler.assemble(
        sessionExerciseRepository, exerciseSetRepository, sessionMapper, flushed, sessionId);
  }

  /**
   * One session of the caller's own, with the exercises it still has and each exercise's own live
   * sets — the read-side analogue of {@link com.reprise.routine.RoutineService#get}, one level
   * deeper for the same reason {@link #create} is: a session's children have children of their own.
   * {@link SessionDetailAssembler#assemble} carries the two-query shape and the pairing it relies
   * on.
   *
   * <p><b>{@code noRollbackFor}, on a method that writes nothing.</b> This {@code get} joins
   * whatever transaction its caller already has, and {@code PullAssembler.pull} has one: a
   * change-feed page resolves every live row's payload through here. When a second device
   * soft-deletes a row between the feed's keyset query and this call, {@code require} answers the
   * only way it can — and a participating transaction that throws marks the shared one
   * rollback-only, so {@code SyncRecord.ofRow} catching the exception is not enough on its own. The
   * outer commit at {@code pull}'s return would still throw {@code UnexpectedRollbackException} and
   * fail the page, which is the failure the guard exists to prevent. Naming the exception here is
   * what makes the catch effective, and it is safe precisely because nothing in this method writes:
   * there is no partial work for a rollback to undo. Measured, not assumed — {@code
   * SessionSyncVanishedRowIT} fails with that exact {@code UnexpectedRollbackException} without
   * this attribute.
   */
  @Override
  @Transactional(readOnly = true, noRollbackFor = ResourceNotFoundException.class)
  public WorkoutSessionResponse get(UUID userId, UUID sessionId) {
    return assembleLive(require(userId, sessionId));
  }

  WorkoutSessionResponse assembleLive(WorkoutSession session) {
    return SessionDetailAssembler.assemble(
        sessionExerciseRepository, exerciseSetRepository, sessionMapper, session, session.getId());
  }

  @Override
  @Transactional(readOnly = true)
  public boolean ownsIncludingDeleted(UUID userId, UUID sessionId) {
    return workoutSessionRepository.existsByIdAndUserId(sessionId, userId);
  }

  /**
   * {@link #get}'s own assembly, without {@link #require}'s "not tombstoned" filter — for {@code
   * SessionSyncHandler} to build the server's copy of a row it has already resolved as the caller's
   * own and tombstoned. Spec §3.4: an edit against a deleted row is a conflict the user resolves by
   * seeing what was there, not a silent 404. Package-private and uninterfaced: it runs inside the
   * caller's own already-open transaction and needs no boundary of its own. Mechanism and reasoning
   * for the exercise and set lists it returns — tombstoned <b>with</b> this session's own delete,
   * not the live-only lists {@link #get} reads: {@link
   * SessionDetailAssembler#assembleIncludingTombstoned}.
   */
  WorkoutSessionResponse assembleIncludingTombstoned(WorkoutSession session) {
    return SessionDetailAssembler.assembleIncludingTombstoned(
        sessionExerciseRepository, exerciseSetRepository, sessionMapper, session);
  }

  @Override
  @Transactional(readOnly = true)
  public CursorPage<WorkoutSessionSummary> list(UUID userId, SessionSearchCriteria criteria) {
    return SessionPageReader.list(
        workoutSessionRepository, sessionExerciseRepository, sessionMapper, userId, criteria);
  }

  @Override
  @Transactional(readOnly = true)
  public LastValuesResponse lastValues(UUID userId, LastValuesCriteria criteria) {
    return lastValuesReader.read(userId, criteria);
  }

  @Override
  @Transactional(readOnly = true)
  public List<SetEntry> eligibleSets(UUID userId, UUID exerciseId, LocalDate from, LocalDate to) {
    return EligibleSetsReader.read(workoutSessionRepository, userId, exerciseId, from, to);
  }

  @Override
  @Transactional(readOnly = true)
  public List<SummarySet> summarySets(UUID userId, LocalDate from, LocalDate to) {
    return workoutSessionRepository.findSummarySets(userId, from, to).stream()
        .map(
            row ->
                new SummarySet(
                    row.getSessionId(), row.getExerciseId(), row.getKind(), row.getSetType()))
        .toList();
  }

  @Override
  @Transactional(readOnly = true)
  public List<LocalDate> completedSessionDates(UUID userId, LocalDate from, LocalDate to) {
    return workoutSessionRepository.findCompletedSessionDates(userId, from, to);
  }

  @Override
  @Transactional(readOnly = true)
  public List<SessionExportRow> exportRows(UUID userId, LocalDate from, LocalDate to) {
    return exportRowRepository.exportRows(userId, from, to);
  }

  /** Reasoning: {@link SessionOwnershipGuard#require}. */
  private WorkoutSession require(UUID userId, UUID sessionId) {
    return SessionOwnershipGuard.require(workoutSessionRepository, userId, sessionId);
  }

  /**
   * {@code DRAFT → COMPLETED}. Rules and their reasons: {@link SessionStateMachine#complete}. No
   * lock: like {@link #patch}, this transition cannot reach a child, so {@code @Version} alone
   * guards it — unlike {@link #replace}, which forces the version up because its own effect can
   * live entirely in the children a plain flush would not otherwise dirty.
   */
  @Override
  @Transactional
  public WorkoutSessionResponse complete(
      UUID userId, UUID sessionId, int ifMatch, CompleteSessionRequest request) {
    WorkoutSession session = require(userId, sessionId);
    SessionFieldWriter.requireVersion(session, ifMatch);
    SessionStateMachine.complete(session, request, clock);
    WorkoutSession flushed = workoutSessionRepository.saveAndFlush(session);
    return SessionDetailAssembler.assemble(
        sessionExerciseRepository, exerciseSetRepository, sessionMapper, flushed, sessionId);
  }

  /**
   * {@code COMPLETED → DRAFT}, within BR-03's window. Rules and their reasons: {@link
   * SessionStateMachine#reopen}. No lock, for the identical reason {@link #complete} takes none.
   */
  @Override
  @Transactional
  public WorkoutSessionResponse reopen(UUID userId, UUID sessionId, int ifMatch) {
    WorkoutSession session = require(userId, sessionId);
    SessionFieldWriter.requireVersion(session, ifMatch);
    SessionStateMachine.reopen(session, clock);
    WorkoutSession flushed = workoutSessionRepository.saveAndFlush(session);
    return SessionDetailAssembler.assemble(
        sessionExerciseRepository, exerciseSetRepository, sessionMapper, flushed, sessionId);
  }

  /**
   * The session and every live exercise and set beneath it, tombstoned together at one instant —
   * the session analogue of {@link com.reprise.routine.RoutineService#delete}, one level deeper.
   *
   * <p><b>The lock comes first, before any child row is read or written</b> — measured, though,
   * ordering does not currently rest on it: {@code saveAndFlush} below runs before {@link
   * SessionExerciseReconciler#tombstoneAll} stages any child write, so the session's own {@code
   * UPDATE} is issued in program order regardless of {@code hibernate.order_updates}
   * (application.yml:32). The lock makes parent-first ordering a property of this method, not of
   * that call sequence — fold the flush and the tombstone together and the hazard returns. {@code
   * SessionLockOrderIT}'s {@code SELECT … FOR UPDATE} assertion pins that implementation choice,
   * not an observable ordering, and is the only assertion in the suite that reds without it. {@code
   * tombstoneAll} carries the exercise-and-set cascade, at the one instant read once here.
   */
  @Override
  @Transactional(noRollbackFor = VersionConflictException.class)
  public void delete(UUID userId, UUID sessionId, int ifMatch) {
    WorkoutSession session = require(userId, sessionId);
    SessionFieldWriter.requireVersion(session, ifMatch);
    entityManager.lock(session, LockModeType.PESSIMISTIC_WRITE);
    Instant deletedAt = clock.instant();
    session.setDeletedAt(deletedAt);
    workoutSessionRepository.saveAndFlush(session);
    sessionExerciseReconciler.tombstoneAll(sessionId, deletedAt);
  }

  /**
   * {@link SessionFromRoutineDrafter} resolves the owned live routine, reads last values, composes,
   * validates place ownership and inserts, in that order. A dry run stops before insertion.
   *
   * <p>The routine's exercise references were validated when the caller wrote it. The draft looks
   * up live equipment for defaults and preserves the routine's historical references.
   */
  @Override
  @Transactional
  public WorkoutSessionResponse draftFromRoutine(
      UUID userId, UUID routineId, DraftSessionRequest request, boolean dryRun) {
    return sessionFromRoutineDrafter.draft(userId, routineId, request, dryRun);
  }
}
