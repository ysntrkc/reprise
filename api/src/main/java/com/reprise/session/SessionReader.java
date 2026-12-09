package com.reprise.session;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.reprise.common.dto.CursorPage;
import com.reprise.session.dto.response.LastValuesResponse;
import com.reprise.session.dto.response.SessionExportRow;
import com.reprise.session.dto.response.SetEntry;
import com.reprise.session.dto.response.SummarySet;
import com.reprise.session.dto.response.WorkoutSessionResponse;
import com.reprise.session.dto.response.WorkoutSessionSummary;

/**
 * Read-only access to one caller's session aggregate — the {@code SessionReader}/{@code
 * SessionWriter} split {@code docs/reprise-specification.md} §2.4 and {@code CLAUDE.md} both name
 * as this project's worked example of Interface Segregation: a collaborator that only ever reads a
 * session can depend on this interface alone, rather than on {@link WorkoutSessionService}'s whole
 * surface, mutations included.
 *
 * <p><b>Public since sub-project 2c.</b> It was package-private through 2b while its javadoc
 * already described analytics and the sync feed depending on it — a promise the code did not permit
 * anyone outside {@code com.reprise.session} to take up. {@code RoutineService} is its first
 * cross-package consumer, reading a session through {@link #get} to draft a routine from it, so
 * that promise is now kept rather than aspirational. {@code SessionWriter} stays package-private:
 * it has no consumer outside this package, and widening it would repeat in the other direction the
 * mistake this paragraph records.
 *
 * <p>{@code list} joins this interface with the history task. Declaring the split ahead of every
 * method on either side of it fixes where a new method goes before there is a caller to disagree
 * about it — the same reasoning {@code CLAUDE.md} gives for {@code SessionReader} and {@code
 * SessionWriter} by name.
 */
public interface SessionReader {

  /**
   * One session of the caller's own, with the exercises it still has and each exercise's own live
   * sets. A missing, tombstoned, or another user's session is a 404, never a 403 — the caller has
   * no business knowing it exists.
   */
  WorkoutSessionResponse get(UUID userId, UUID sessionId);

  /**
   * Whether a session belongs to the caller, including a soft-deleted session. Callers that only
   * need to validate an owned reference use this instead of {@link #get}, whose visible aggregate
   * contract deliberately excludes tombstones.
   */
  boolean ownsIncludingDeleted(UUID userId, UUID sessionId);

  /**
   * One page of the caller's own session history, newest first. Mechanism and reasoning: {@link
   * SessionPageReader#list}.
   */
  CursorPage<WorkoutSessionSummary> list(UUID userId, SessionSearchCriteria criteria);

  /**
   * The most recent set data for each of the given exercises. Mechanism and the three rulings
   * behind "most recent": {@link LastValuesReader}.
   *
   * <p>A read across the caller's whole history rather than an operation on one aggregate, which is
   * why it sits here beside {@code list} rather than on {@code SessionWriter}.
   */
  LastValuesResponse lastValues(UUID userId, LastValuesCriteria criteria);

  /**
   * Every set of the caller's that analytics may read, oldest first, optionally narrowed to one
   * exercise and to a closed date range. All three narrowing arguments are nullable and an absent
   * one means "no bound".
   *
   * <p>Here rather than on {@code SessionWriter} for {@code list}'s reason: a read across the
   * caller's whole history rather than an operation on one aggregate. It exists so that {@code
   * com.reprise.analytics} can compute without querying this aggregate's tables itself — the
   * consumer this interface's own javadoc has named since sub-project 2b.
   */
  List<SetEntry> eligibleSets(UUID userId, UUID exerciseId, LocalDate from, LocalDate to);

  /**
   * Every completed live set of the caller's completed live sessions in the closed date range, for
   * the training summary. Includes free-text entries, warm-ups and cardio.
   */
  List<SummarySet> summarySets(UUID userId, LocalDate from, LocalDate to);

  /**
   * One date per completed live session in the closed date range, ascending, for the training
   * summary. Includes sessions without sets and preserves repeated dates.
   */
  List<LocalDate> completedSessionDates(UUID userId, LocalDate from, LocalDate to);

  /**
   * Every live set of the caller's, flattened one row per set and ordered for a byte-stable file,
   * for export. Unlike {@link #eligibleSets} this applies no eligibility rule: an export that
   * dropped warm-up or incomplete sets would not round-trip.
   */
  List<SessionExportRow> exportRows(UUID userId, LocalDate from, LocalDate to);
}
