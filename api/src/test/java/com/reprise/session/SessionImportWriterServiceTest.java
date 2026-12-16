package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.reprise.exception.BusinessRuleException;
import com.reprise.session.SessionImportWriter.ImportOutcome;
import com.reprise.session.dto.request.CreateSessionRequest;
import com.reprise.session.dto.request.ReplaceSessionRequest;
import com.reprise.session.dto.response.WorkoutSessionResponse;

/**
 * The port an importer writes through, which is the one write path with no controller in front of
 * it. Everything a request would have been checked for on the way in has to be checked here
 * instead, and the two branches it chooses between are not interchangeable.
 */
class SessionImportWriterServiceTest {

  private static final UUID USER = UUID.fromString("018f2c00-0000-7000-8000-0000000000aa");
  private static final UUID SESSION = UUID.fromString("018f2c00-0000-7000-8000-0000000000bb");
  private static final UUID PLACE = UUID.fromString("018f2c00-0000-7000-8000-0000000000cc");

  private SessionOwnershipRepository ownership;
  private SessionReader reader;
  private SessionWriter writer;
  private static final Instant NOW = Instant.parse("2026-09-29T10:00:00Z");
  private static final Instant OLD = NOW.minus(Duration.ofDays(3));
  private static final UUID OTHER = UUID.fromString("018f2c00-0000-7000-8000-0000000000dd");

  private SessionImportWriterService service;

  @BeforeEach
  void setUp() {
    ownership = org.mockito.Mockito.mock(SessionOwnershipRepository.class);
    reader = org.mockito.Mockito.mock(SessionReader.class);
    writer = org.mockito.Mockito.mock(SessionWriter.class);
    try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
      Validator validator = factory.getValidator();
      service =
          new SessionImportWriterService(
              ownership,
              org.mockito.Mockito.mock(WorkoutSessionRepository.class),
              reader,
              writer,
              validator,
              Clock.fixed(NOW, ZoneOffset.UTC));
    }
  }

  @Test
  void should_refuseBeforeWriting_when_theFileCarriesAValueTheApiWouldReject() {
    // Given: an effort of 99. The REST route rejects it at the controller; this route has no
    // controller to reject it, so without a check of its own the value reaches the database.
    given(ownership.ownSessionIds(eq(USER), any())).willReturn(List.of());

    // When / Then
    assertThatThrownBy(() -> service.upsert(USER, request((short) 99)))
        .isInstanceOf(ConstraintViolationException.class)
        .hasMessageContaining("perceivedEffort");
    verifyNoInteractions(writer);
  }

  @Test
  void should_keepThePlaceAlreadyOnTheRow_when_replacingFromAFileThatCannotCarryOne() {
    // Given: the caller's own live session, sitting at a place
    given(ownership.ownSessionIds(eq(USER), any())).willReturn(List.of(SESSION));
    given(reader.get(USER, SESSION)).willReturn(existing(PLACE));

    // When: a file replaces it, carrying a place NAME it cannot resolve back to an id
    ImportOutcome outcome = service.upsert(USER, request((short) 7));

    // Then: the place survives. A replacement written from a file must not clear a column the file
    // could not express -- restoring a backup would otherwise lose where every session happened.
    assertThat(outcome).isEqualTo(ImportOutcome.UPDATED);
    ArgumentCaptor<ReplaceSessionRequest> replaced =
        ArgumentCaptor.forClass(ReplaceSessionRequest.class);
    verify(writer).replace(eq(USER), eq(SESSION), eq(3), replaced.capture(), isNull());
    assertThat(replaced.getValue().placeId()).isEqualTo(PLACE);
    verify(writer, never()).create(any(), any(), isNull());
  }

  @Test
  void should_create_when_theIdNamesNoLiveSessionOfTheCallers() {
    // Given: an id this account does not hold -- a client mints ids offline, so an unknown one is
    // a new session rather than a refusal
    given(ownership.ownSessionIds(eq(USER), any())).willReturn(List.of());
    given(ownership.existingSessionIds(any())).willReturn(List.of());

    // When
    ImportOutcome outcome = service.upsert(USER, request((short) 7));

    // Then: the client's own id is kept -- a client mints ids offline, and an unknown one is its
    // to keep
    assertThat(outcome).isEqualTo(ImportOutcome.CREATED);
    verify(writer).create(USER, request((short) 7), null);
    verify(writer, never()).replace(any(), any(), anyInt(), any(), isNull());
  }

  @Test
  void should_createUnderAFreshId_when_theIdAlreadyNamesARowThisCallerCannotReplace() {
    // Given: the id exists -- a session of the caller's that they have since deleted is the
    // ordinary case, restoring a backup that still contains it -- but it is not a LIVE session of
    // theirs, so the replace branch is closed. Keeping the id would collide with the primary key
    // and fail the whole import over one deleted day.
    given(ownership.ownSessionIds(eq(USER), any())).willReturn(List.of());
    given(ownership.existingSessionIds(any())).willReturn(List.of(SESSION));

    // When
    ImportOutcome outcome = service.upsert(USER, request((short) 7));

    // Then: the training comes back as a new row, and the tombstone stays deleted
    assertThat(outcome).isEqualTo(ImportOutcome.CREATED);
    ArgumentCaptor<CreateSessionRequest> created =
        ArgumentCaptor.forClass(CreateSessionRequest.class);
    verify(writer).create(eq(USER), created.capture(), isNull());
    assertThat(created.getValue().id()).isNull();
    assertThat(created.getValue().performedOn()).isEqualTo(LocalDate.of(2026, 6, 1));
  }

  @Test
  void should_nameTheSession_when_theReplaceIsRefusedByTheReopenWindow() {
    // Given: the caller's own live session, and a writer that refuses the replace for BR-03
    given(ownership.ownSessionIds(eq(USER), any())).willReturn(List.of(SESSION));
    given(reader.get(USER, SESSION)).willReturn(existing(PLACE));
    doThrow(new ReopenWindowClosedException())
        .when(writer)
        .replace(any(), any(), anyInt(), any(), isNull());

    // When / Then: the 422 says which day, and that nothing was imported
    assertThatThrownBy(() -> service.upsert(USER, request((short) 7)))
        .isInstanceOf(BusinessRuleException.class)
        .hasMessage(
            "Session 2026-06-01 (id "
                + SESSION
                + ") was completed more than 48 hours ago and cannot be reopened by an import;"
                + " nothing was imported.");
  }

  @Test
  void should_returnOnlyTheOwnLiveSessionsThatWouldBeRefused_when_askingForReplaceRefusals() {
    // Given: one refused session, one allowed one, an id that names no live session of the
    // caller's (new, deleted or foreign -- the query returns nothing for it)
    UUID allowed = UUID.fromString("018f2c00-0000-7000-8000-0000000000ee");
    UUID unknown = UUID.fromString("018f2c00-0000-7000-8000-0000000000ff");
    given(ownership.findByIdInAndUserIdAndDeletedAtIsNull(any(), eq(USER)))
        .willReturn(
            List.of(completedRow(SESSION, OLD), completedRow(allowed, NOW.minusSeconds(60))));

    // When
    Set<UUID> refused =
        service.replaceRefusals(
            USER,
            List.of(
                draftRequest(SESSION),
                draftRequest(allowed),
                draftRequest(unknown),
                draftRequest(null)));

    // Then
    assertThat(refused).containsExactly(SESSION);
    verify(ownership).findByIdInAndUserIdAndDeletedAtIsNull(any(), eq(USER));
    verifyNoInteractions(writer);
  }

  @Test
  void should_notRefuse_when_theFileKeepsTheCompletionInstantOfAnOldSession() {
    // Given
    given(ownership.findByIdInAndUserIdAndDeletedAtIsNull(any(), eq(USER)))
        .willReturn(List.of(completedRow(SESSION, OLD)));
    CreateSessionRequest same =
        new CreateSessionRequest(
            SESSION,
            LocalDate.of(2026, 6, 1),
            null,
            SessionStatus.COMPLETED,
            null,
            OLD,
            null,
            null,
            null,
            null,
            null,
            List.of());

    // When / Then
    assertThat(service.replaceRefusals(USER, List.of(same))).isEmpty();
  }

  @Test
  void should_notQueryAtAll_when_noRequestCarriesAnId() {
    // When
    Set<UUID> refused = service.replaceRefusals(USER, List.of(draftRequest(null)));

    // Then
    assertThat(refused).isEmpty();
    verifyNoInteractions(ownership);
  }

  @Test
  void should_refuseBeforeWriting_when_aNestedSetRepCountIsNegative() {
    // Given: confirm does not trust the preview, so the writer validates nested fields itself
    given(ownership.ownSessionIds(eq(USER), any())).willReturn(List.of());

    // When / Then
    assertThatThrownBy(() -> service.upsert(USER, withSet((short) -1, (short) -1)))
        .isInstanceOf(ConstraintViolationException.class)
        .hasMessageContaining("exercises[0].sets[0].reps")
        .hasMessageContaining("exercises[0].targetRestSeconds");
    verifyNoInteractions(writer);
  }

  @Test
  void should_create_when_nestedNumbersAreZeroOrNull() {
    // Given
    given(ownership.ownSessionIds(eq(USER), any())).willReturn(List.of());
    given(ownership.existingSessionIds(any())).willReturn(List.of());

    // When
    ImportOutcome zero = service.upsert(USER, withSet((short) 0, (short) 0));
    ImportOutcome unset = service.upsert(USER, withSet(null, null));

    // Then
    assertThat(zero).isEqualTo(ImportOutcome.CREATED);
    assertThat(unset).isEqualTo(ImportOutcome.CREATED);
    verify(writer, org.mockito.Mockito.times(2)).create(eq(USER), any(), isNull());
  }

  @Test
  void should_replace_when_nestedNumbersAreZero() {
    // Given
    given(ownership.ownSessionIds(eq(USER), any())).willReturn(List.of(SESSION));
    given(reader.get(USER, SESSION)).willReturn(existing(null));

    // When
    ImportOutcome outcome = service.upsert(USER, withSet((short) 0, (short) 0));

    // Then
    assertThat(outcome).isEqualTo(ImportOutcome.UPDATED);
    verify(writer).replace(eq(USER), eq(SESSION), eq(3), any(), isNull());
  }

  private static CreateSessionRequest withSet(Short reps, Short targetRest) {
    com.reprise.session.dto.request.ExerciseSetFields set =
        new com.reprise.session.dto.request.ExerciseSetFields(
            null, (short) 0, null, reps, null, null, null, null, null, null, null, null, null, null,
            null);
    com.reprise.session.dto.request.SessionExerciseFields exercise =
        new com.reprise.session.dto.request.SessionExerciseFields(
            null,
            null,
            "Bench",
            (short) 0,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            targetRest,
            null,
            List.of(set));
    return new CreateSessionRequest(
        SESSION,
        LocalDate.of(2026, 6, 1),
        null,
        SessionStatus.DRAFT,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        List.of(exercise));
  }

  private static CreateSessionRequest draftRequest(UUID id) {
    return new CreateSessionRequest(
        id,
        LocalDate.of(2026, 6, 1),
        null,
        SessionStatus.DRAFT,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        List.of());
  }

  private static WorkoutSession completedRow(UUID id, Instant completedAt) {
    WorkoutSession row = new WorkoutSession();
    row.setId(id);
    row.setStatus(SessionStatus.COMPLETED);
    row.setCompletedAt(completedAt);
    row.setUpdatedAt(completedAt);
    return row;
  }

  private static CreateSessionRequest request(Short effort) {
    return new CreateSessionRequest(
        SESSION,
        LocalDate.of(2026, 6, 1),
        null,
        SessionStatus.DRAFT,
        null,
        null,
        null,
        effort,
        null,
        null,
        null,
        List.of());
  }

  /** A real record rather than a mock: it is data, and a stubbed accessor proves nothing here. */
  private static WorkoutSessionResponse existing(UUID placeId) {
    return new WorkoutSessionResponse(
        SESSION,
        null,
        LocalDate.of(2026, 6, 1),
        placeId,
        SessionStatus.DRAFT,
        null,
        null,
        null,
        null,
        null,
        3,
        java.time.Instant.parse("2026-06-01T09:00:00Z"),
        List.of(),
        null);
  }
}
