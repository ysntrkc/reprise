package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.reprise.exception.BusinessRuleException;
import com.reprise.session.dto.request.CompleteSessionRequest;
import com.reprise.session.dto.request.ReplaceSessionRequest;

/**
 * {@link SessionStateMachine#complete} and {@link SessionStateMachine#reopen} against a plain
 * {@link WorkoutSession} — no repository, no mock, the same shape {@code SessionPayloadRulesTest}
 * uses for the other static rules class in this package. {@code WorkoutSessionServiceWriteTest}
 * covers the orchestration around these two calls: {@code If-Match}, loading the row, and that
 * neither transition reaches the exercise list.
 */
class SessionStateMachineTest {

  private static final Instant NOW = Instant.parse("2026-08-15T10:15:00Z");
  private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

  // ============================================================================================
  // complete
  // ============================================================================================

  @Test
  void should_moveTheSessionFromDraftToCompleted_when_completing() {
    // given
    WorkoutSession session = draft();

    // when
    SessionStateMachine.complete(session, new CompleteSessionRequest(null), CLOCK);

    // then
    assertThat(session.getStatus()).isEqualTo(SessionStatus.COMPLETED);
  }

  @Test
  void should_setCompletedAtFromTheClock_when_completing() {
    // given: the session carries no completedAt of its own — the transition supplies it, not the
    // caller
    WorkoutSession session = draft();

    // when
    SessionStateMachine.complete(session, new CompleteSessionRequest(null), CLOCK);

    // then
    assertThat(session.getCompletedAt()).isEqualTo(NOW);
  }

  @Test
  void should_storeThePerceivedEffort_when_theRequestCarriesOne() {
    // given
    WorkoutSession session = draft();

    // when
    SessionStateMachine.complete(session, new CompleteSessionRequest((short) 8), CLOCK);

    // then
    assertThat(session.getPerceivedEffort()).isEqualTo((short) 8);
  }

  @Test
  void should_leavePerceivedEffortNull_when_theRequestOmitsIt() {
    // given
    WorkoutSession session = draft();

    // when
    SessionStateMachine.complete(session, new CompleteSessionRequest(null), CLOCK);

    // then
    assertThat(session.getPerceivedEffort()).isNull();
  }

  @Test
  void should_keepThePreviouslyRecordedPerceivedEffort_when_completingWithAnEmptyBody() {
    // given: effort already recorded earlier, e.g. through create or patch
    WorkoutSession session = draft();
    session.setPerceivedEffort((short) 7);

    // when: complete is called with no perceivedEffort of its own
    SessionStateMachine.complete(session, new CompleteSessionRequest(null), CLOCK);

    // then: omitting the field on complete must not erase what was already recorded
    assertThat(session.getPerceivedEffort()).isEqualTo((short) 7);
  }

  @Test
  void should_overwriteThePreviouslyRecordedPerceivedEffort_when_theRequestSuppliesOne() {
    // given: effort already recorded earlier
    WorkoutSession session = draft();
    session.setPerceivedEffort((short) 7);

    // when: complete supplies a new value
    SessionStateMachine.complete(session, new CompleteSessionRequest((short) 9), CLOCK);

    // then: supplying it overwrites
    assertThat(session.getPerceivedEffort()).isEqualTo((short) 9);
  }

  @Test
  void should_refuseWith422_when_completingAnAlreadyCompletedSession() {
    // given: a silent no-op would discard the instant the session actually completed at
    WorkoutSession session = completed(NOW.minus(Duration.ofHours(1)));

    // when
    Throwable thrown =
        catchThrowable(
            () -> SessionStateMachine.complete(session, new CompleteSessionRequest(null), CLOCK));

    // then: refused, and the original completedAt is untouched
    assertThat(thrown).isInstanceOf(BusinessRuleException.class);
    assertThat(session.getCompletedAt()).isEqualTo(NOW.minus(Duration.ofHours(1)));
  }

  // ============================================================================================
  // reopen
  // ============================================================================================

  @Test
  void should_moveTheSessionFromCompletedToDraft_when_reopeningWithinTheWindow() {
    // given
    WorkoutSession session = completed(NOW.minus(Duration.ofHours(1)));

    // when
    SessionStateMachine.reopen(session, CLOCK);

    // then
    assertThat(session.getStatus()).isEqualTo(SessionStatus.DRAFT);
  }

  @Test
  void should_nullCompletedAt_when_reopening() {
    // given: a DRAFT row carrying a completion timestamp would be a false record, and
    // chk_sessions_completed constrains only a COMPLETED row, so nothing else would catch it
    WorkoutSession session = completed(NOW.minus(Duration.ofHours(1)));

    // when
    SessionStateMachine.reopen(session, CLOCK);

    // then
    assertThat(session.getCompletedAt()).isNull();
  }

  @Test
  void should_refuseWith422_when_reopeningADraftSession() {
    // given: nothing to reopen, and no completedAt to measure the window from
    WorkoutSession session = draft();

    // when
    Throwable thrown = catchThrowable(() -> SessionStateMachine.reopen(session, CLOCK));

    // then
    assertThat(thrown).isInstanceOf(BusinessRuleException.class);
  }

  @Test
  void should_allowReopen_when_theWindowHasNotYetElapsed() {
    // given: BR-03's near side — 47h59m after completion, one minute inside the 48-hour window
    WorkoutSession session = completed(NOW.minus(Duration.ofHours(47).plusMinutes(59)));

    // when / then: no exception
    assertThat(catchThrowable(() -> SessionStateMachine.reopen(session, CLOCK))).isNull();
    assertThat(session.getStatus()).isEqualTo(SessionStatus.DRAFT);
  }

  @Test
  void should_refuseWith422_when_theWindowHasElapsed() {
    // given: BR-03's far side — 48h01m after completion, one minute past the 48-hour window. Both
    // sides are asserted so a window of any other length would fail one of the two.
    WorkoutSession session = completed(NOW.minus(Duration.ofHours(48).plusMinutes(1)));

    // when
    Throwable thrown = catchThrowable(() -> SessionStateMachine.reopen(session, CLOCK));

    // then: refused, and the session is left exactly as it was
    assertThat(thrown).isInstanceOf(BusinessRuleException.class);
    assertThat(session.getStatus()).isEqualTo(SessionStatus.COMPLETED);
  }

  // ============================================================================================
  // requireReplaceAllowed — BR-03 on the replace path (spec §3.1, §3.2)
  // ============================================================================================

  private static final Instant C0 = NOW.minus(Duration.ofHours(72));

  @Test
  void should_allowAnyReplace_when_theRowIsADraft() {
    // given: nothing to reopen
    WorkoutSession row = draft();
    row.setUpdatedAt(NOW.minus(Duration.ofHours(100)));

    // when / then
    SessionStateMachine.requireReplaceAllowed(row, replace(SessionStatus.DRAFT, null, null), CLOCK);
  }

  @Test
  void should_refuse_when_aDraftReplacesACompletedRowOutsideTheWindow() {
    // given: completed 72 h ago, no reopenedAt → judged at the server clock
    WorkoutSession row = completedAndWritten(C0, C0);

    // when
    Throwable thrown =
        catchThrowable(
            () ->
                SessionStateMachine.requireReplaceAllowed(
                    row, replace(SessionStatus.DRAFT, null, null), CLOCK));

    // then
    assertThat(thrown)
        .isInstanceOf(ReopenWindowClosedException.class)
        .hasMessage("Session can only be reopened within 48 hours of completion");
  }

  @Test
  void should_refuse_when_theStatusIsAbsentOnACompletedRowOutsideTheWindow() {
    // given: absent status defaults to DRAFT on a full replace, so it is a reopen
    WorkoutSession row = completedAndWritten(C0, C0);

    // when
    Throwable thrown =
        catchThrowable(
            () -> SessionStateMachine.requireReplaceAllowed(row, replace(null, null, null), CLOCK));

    // then
    assertThat(thrown).isInstanceOf(ReopenWindowClosedException.class);
  }

  @Test
  void should_refuse_when_theStatusIsAbsentButCompletedAtIsUnchanged() {
    // given: absent status still means DRAFT on a full replace, even when the request repeats the
    // row's own completedAt — the row would become a DRAFT, so it is a reopen
    WorkoutSession row = completedAndWritten(C0, C0);

    // when
    Throwable thrown =
        catchThrowable(
            () -> SessionStateMachine.requireReplaceAllowed(row, replace(null, C0, null), CLOCK));

    // then
    assertThat(thrown).isInstanceOf(ReopenWindowClosedException.class);
  }

  @Test
  void should_allow_when_aDraftReplacesACompletedRowInsideTheWindow() {
    // given: completed 47 h ago
    Instant completedAt = NOW.minus(Duration.ofHours(47));
    WorkoutSession row = completedAndWritten(completedAt, completedAt);

    // when / then: no exception
    SessionStateMachine.requireReplaceAllowed(row, replace(SessionStatus.DRAFT, null, null), CLOCK);
  }

  @Test
  void should_allow_when_theReopenIsExactlyFortyEightHoursAfterCompletion() {
    // given
    Instant completedAt = NOW.minus(Duration.ofHours(48));
    WorkoutSession row = completedAndWritten(completedAt, completedAt);

    // when / then
    SessionStateMachine.requireReplaceAllowed(row, replace(SessionStatus.DRAFT, null, null), CLOCK);
  }

  @Test
  void should_refuse_when_theReopenIsOneNanosecondPastFortyEightHours() {
    // given
    Instant completedAt = NOW.minus(Duration.ofHours(48)).minusNanos(1);
    WorkoutSession row = completedAndWritten(completedAt, completedAt);

    // when
    Throwable thrown =
        catchThrowable(
            () ->
                SessionStateMachine.requireReplaceAllowed(
                    row, replace(SessionStatus.DRAFT, null, null), CLOCK));

    // then
    assertThat(thrown).isInstanceOf(ReopenWindowClosedException.class);
  }

  @Test
  void should_allow_when_theClientReopenedInsideTheWindowAndPushedLater() {
    // given: completed 72 h ago, the server learnt of it at C0 + 1 h, the client reopened at
    // C0 + 47 h
    WorkoutSession row = completedAndWritten(C0, C0.plus(Duration.ofHours(1)));
    Instant reopenedAt = C0.plus(Duration.ofHours(47));

    // when / then
    SessionStateMachine.requireReplaceAllowed(
        row, replace(SessionStatus.DRAFT, null, reopenedAt), CLOCK);
  }

  @Test
  void should_judgeAReopenAndReCompletion_when_completedAtChanged() {
    // given: the offline chain reopen at C0 + 47 h → re-complete at C0 + 49 h, pushed at C0 + 72 h
    WorkoutSession row = completedAndWritten(C0, C0.plus(Duration.ofHours(1)));
    ReplaceSessionRequest request =
        replace(
            SessionStatus.COMPLETED, C0.plus(Duration.ofHours(49)), C0.plus(Duration.ofHours(47)));

    // when / then: judged at reopenedAt, inside the window
    SessionStateMachine.requireReplaceAllowed(row, request, CLOCK);
  }

  @Test
  void should_refuse_when_completedAtChangedAndNoReopenedAtIsGiven() {
    // given: a changed completedAt is a reopen, and with no claim it is judged at the clock
    WorkoutSession row = completedAndWritten(C0, C0);
    ReplaceSessionRequest request =
        replace(SessionStatus.COMPLETED, C0.plus(Duration.ofHours(49)), null);

    // when
    Throwable thrown =
        catchThrowable(() -> SessionStateMachine.requireReplaceAllowed(row, request, CLOCK));

    // then
    assertThat(thrown).isInstanceOf(ReopenWindowClosedException.class);
  }

  @Test
  void should_allowAContentEdit_when_completedAtIsUnchangedOnAnOldSession() {
    // given: 72 h old, same completedAt — an edit, not a reopen
    WorkoutSession row = completedAndWritten(C0, C0);

    // when / then
    SessionStateMachine.requireReplaceAllowed(
        row, replace(SessionStatus.COMPLETED, C0, null), CLOCK);
  }

  @Test
  void should_notTreatAsReopen_when_completedAtDiffersBelowOneMillisecond() {
    // given: the server stored microseconds; the PWA echoes milliseconds through Date
    Instant stored = Instant.parse("2026-08-12T10:15:00.123456Z");
    WorkoutSession row = completedAndWritten(stored, stored);
    Instant echoed = Instant.parse("2026-08-12T10:15:00.123Z");

    // when / then
    SessionStateMachine.requireReplaceAllowed(
        row, replace(SessionStatus.COMPLETED, echoed, null), CLOCK);
  }

  @Test
  void should_clampTheClaimUpToTheLastServerWrite_when_reopenedAtIsBackdated() {
    // given: the server wrote this version at C0 + 60 h, so no honest client reopened before
    // C0 + 60 h − 5 min; a claim of C0 + 1 h is clamped up and falls outside the window
    WorkoutSession row = completedAndWritten(C0, C0.plus(Duration.ofHours(60)));

    // when
    Throwable thrown =
        catchThrowable(
            () ->
                SessionStateMachine.requireReplaceAllowed(
                    row, replace(SessionStatus.DRAFT, null, C0.plus(Duration.ofHours(1))), CLOCK));

    // then
    assertThat(thrown).isInstanceOf(ReopenWindowClosedException.class);
  }

  @Test
  void should_acceptAClaimWithinTheSkewBeforeTheLastServerWrite() {
    // given: written at C0 + 48 h 2 min; the client, its clock 3 min slow, stamped
    // C0 + 47 h 59 min. Inside the 5-minute skew it is taken as given (47 h 59 min — allowed); with
    // no skew it would be clamped to C0 + 48 h 2 min and refused, so this pins the skew's width.
    WorkoutSession row =
        completedAndWritten(C0, C0.plus(Duration.ofHours(48)).plus(Duration.ofMinutes(2)));
    Instant claimed = C0.plus(Duration.ofHours(47)).plus(Duration.ofMinutes(59));

    // when / then
    SessionStateMachine.requireReplaceAllowed(
        row, replace(SessionStatus.DRAFT, null, claimed), CLOCK);
  }

  @Test
  void should_clampTheClaimDownToNowPlusSkew_when_reopenedAtIsInTheFuture() {
    // given: completed 72 h ago; a future claim is judged at NOW + 5 min, still outside
    WorkoutSession row = completedAndWritten(C0, C0);

    // when
    Throwable thrown =
        catchThrowable(
            () ->
                SessionStateMachine.requireReplaceAllowed(
                    row, replace(SessionStatus.DRAFT, null, NOW.plus(Duration.ofDays(3))), CLOCK));

    // then
    assertThat(thrown).isInstanceOf(ReopenWindowClosedException.class);
  }

  @Test
  void should_allowAFutureClaimClampedInsideTheWindow() {
    // given: completed 47 h 50 min ago; claim 1 h ahead → clamped to NOW + 5 min = 47 h 55 min,
    // allowed. Unclamped it would be 48 h 50 min and refused, so this pins the ceiling.
    Instant completedAt = NOW.minus(Duration.ofHours(47)).minus(Duration.ofMinutes(50));
    WorkoutSession row = completedAndWritten(completedAt, completedAt);

    // when / then
    SessionStateMachine.requireReplaceAllowed(
        row, replace(SessionStatus.DRAFT, null, NOW.plus(Duration.ofHours(1))), CLOCK);
  }

  @Test
  void should_refuse_when_completedRequestOmitsCompletedAtOutsideTheWindow() {
    // given: COMPLETED with a null completedAt differs from the row's, so it is judged first —
    // before BR-02 — and refused as a reopen
    WorkoutSession row = completedAndWritten(C0, C0);

    // when
    Throwable thrown =
        catchThrowable(
            () ->
                SessionStateMachine.requireReplaceAllowed(
                    row, replace(SessionStatus.COMPLETED, null, null), CLOCK));

    // then
    assertThat(thrown).isInstanceOf(ReopenWindowClosedException.class);
  }

  @Test
  void should_refuseAsABusinessRule_when_aCompletedRowHasNoCompletionTime() {
    // given: unreachable through chk_sessions_completed today; guarded so it is a 422, not an NPE
    WorkoutSession row = completedAndWritten(null, C0);

    // when
    Throwable thrown =
        catchThrowable(
            () ->
                SessionStateMachine.requireReplaceAllowed(
                    row, replace(SessionStatus.DRAFT, null, null), CLOCK));

    // then
    assertThat(thrown)
        .isInstanceOf(BusinessRuleException.class)
        .isNotInstanceOf(ReopenWindowClosedException.class);
  }

  @Test
  void should_throwTheWindowException_when_reopenIsRefusedForTheWindow() {
    // given
    WorkoutSession session = completed(NOW.minus(Duration.ofHours(49)));

    // when
    Throwable thrown = catchThrowable(() -> SessionStateMachine.reopen(session, CLOCK));

    // then: the /reopen route and the replace path refuse the window with one type
    assertThat(thrown).isInstanceOf(ReopenWindowClosedException.class);
  }

  @Test
  void should_notThrowTheWindowException_when_reopenIsRefusedForADraft() {
    // given
    WorkoutSession session = draft();

    // when
    Throwable thrown = catchThrowable(() -> SessionStateMachine.reopen(session, CLOCK));

    // then
    assertThat(thrown)
        .isInstanceOf(BusinessRuleException.class)
        .isNotInstanceOf(ReopenWindowClosedException.class);
  }

  // ============================================================================================
  // replaceAllowed — the predicate requireReplaceAllowed and the import preview share
  // ============================================================================================

  @Test
  void should_reportAllowed_when_theRowIsNotCompleted() {
    // given / when / then
    assertThat(
            SessionStateMachine.replaceAllowed(
                draftWritten(), replace(SessionStatus.DRAFT, null, null), CLOCK))
        .isTrue();
  }

  @Test
  void should_reportAllowed_when_completedAtIsUnchangedToTheMillisecond() {
    // given: an old session, the file keeps it COMPLETED at the same instant
    WorkoutSession row = completedAndWritten(C0.plusNanos(123_000), C0);

    // when / then
    assertThat(
            SessionStateMachine.replaceAllowed(
                row, replace(SessionStatus.COMPLETED, C0.plusMillis(0), null), CLOCK))
        .isTrue();
  }

  @Test
  void should_reportAllowed_when_aCompletedRowIsReopenedInsideTheWindow() {
    // given
    Instant completedAt = NOW.minus(Duration.ofHours(1));
    WorkoutSession row = completedAndWritten(completedAt, completedAt);

    // when / then
    assertThat(
            SessionStateMachine.replaceAllowed(
                row, replace(SessionStatus.DRAFT, null, null), CLOCK))
        .isTrue();
  }

  @Test
  void should_reportRefused_when_aDraftReplacesACompletedRowPastTheWindow() {
    // given
    WorkoutSession row = completedAndWritten(C0, C0);

    // when / then
    assertThat(
            SessionStateMachine.replaceAllowed(
                row, replace(SessionStatus.DRAFT, null, null), CLOCK))
        .isFalse();
  }

  @Test
  void should_reportRefused_when_completedAtChangesPastTheWindow() {
    // given
    WorkoutSession row = completedAndWritten(C0, C0);

    // when / then
    assertThat(
            SessionStateMachine.replaceAllowed(
                row, replace(SessionStatus.COMPLETED, C0.plusSeconds(60), null), CLOCK))
        .isFalse();
  }

  @Test
  void should_reportRefused_when_aCompletedRowHasNoCompletionTime() {
    // given
    WorkoutSession row = completedAndWritten(null, C0);

    // when / then: the same refusal requireReplaceAllowed makes, reported rather than thrown
    assertThat(
            SessionStateMachine.replaceAllowed(
                row, replace(SessionStatus.DRAFT, null, null), CLOCK))
        .isFalse();
  }

  // ------------------------------------------------------------------------------- fixtures

  private static WorkoutSession draft() {
    WorkoutSession session = new WorkoutSession();
    session.setStatus(SessionStatus.DRAFT);
    return session;
  }

  private static WorkoutSession draftWritten() {
    WorkoutSession session = draft();
    session.setUpdatedAt(C0);
    return session;
  }

  private static WorkoutSession completed(Instant completedAt) {
    WorkoutSession session = new WorkoutSession();
    session.setStatus(SessionStatus.COMPLETED);
    session.setCompletedAt(completedAt);
    return session;
  }

  private static WorkoutSession completedAndWritten(Instant completedAt, Instant updatedAt) {
    WorkoutSession session = completed(completedAt);
    session.setUpdatedAt(updatedAt);
    return session;
  }

  private static ReplaceSessionRequest replace(
      SessionStatus status, Instant completedAt, Instant reopenedAt) {
    return new ReplaceSessionRequest(
        LocalDate.of(2026, 8, 12),
        null,
        status,
        null,
        completedAt,
        null,
        null,
        null,
        null,
        List.of(),
        reopenedAt);
  }
}
