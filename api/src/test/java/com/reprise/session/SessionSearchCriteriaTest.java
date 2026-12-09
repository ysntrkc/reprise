package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.reprise.common.dto.CursorRequest;
import com.reprise.exception.InvalidRequestException;

/**
 * The binder for {@code SessionSearchCriteria.from}, modelled on {@code
 * ExerciseSearchCriteriaTest}: a pure function of the parameter map, so every refusal is one
 * assertion rather than a request through the web layer.
 */
class SessionSearchCriteriaTest {

  @Test
  void should_bindEveryKnownParameter_when_allAreGiven() {
    // given / when: every field is asserted, not a sample — five of the eight sit in adjacent
    // same-typed runs in the constructor, a pair (from/to) and a triple (placeId/routineId/
    // exerciseId) that the enum-to-UUID cutover widened from a pair, so any swap within a run
    // compiles and filters on the wrong column, the one mistake this binder can make that
    // nothing downstream would report
    UUID placeId = UUID.randomUUID();
    UUID routineId = UUID.randomUUID();
    UUID exerciseId = UUID.randomUUID();
    SessionSearchCriteria criteria =
        SessionSearchCriteria.from(
            Map.of(
                "from", new String[] {"2026-08-01"},
                "to", new String[] {"2026-08-31"},
                "placeId", new String[] {placeId.toString()},
                "routineId", new String[] {routineId.toString()},
                "exerciseId", new String[] {exerciseId.toString()},
                "status", new String[] {"COMPLETED"},
                "cursor", new String[] {"Zm9vYmFy"},
                "limit", new String[] {"25"}));

    // then
    assertThat(criteria.from()).isEqualTo(LocalDate.parse("2026-08-01"));
    assertThat(criteria.to()).isEqualTo(LocalDate.parse("2026-08-31"));
    assertThat(criteria.placeId()).isEqualTo(placeId);
    assertThat(criteria.routineId()).isEqualTo(routineId);
    assertThat(criteria.exerciseId()).isEqualTo(exerciseId);
    assertThat(criteria.status()).isEqualTo(SessionStatus.COMPLETED);
    assertThat(criteria.cursor()).isEqualTo("Zm9vYmFy");
    assertThat(criteria.limit()).isEqualTo(25);
  }

  @Test
  void should_leaveEveryFilterUnset_when_nothingIsSent() {
    // given / when
    SessionSearchCriteria criteria = SessionSearchCriteria.from(Map.of());

    // then: an unfiltered first page, and a limit of zero — the value CursorRequest reads as
    // "unspecified" and answers with its own default
    assertThat(criteria.from()).isNull();
    assertThat(criteria.to()).isNull();
    assertThat(criteria.placeId()).isNull();
    assertThat(criteria.routineId()).isNull();
    assertThat(criteria.exerciseId()).isNull();
    assertThat(criteria.status()).isNull();
    assertThat(criteria.cursor()).isNull();
    assertThat(criteria.limit()).isZero();
  }

  @Test
  void should_treatABlankValueAsAbsent_when_aParameterIsSentEmpty() {
    // given: a cleared filter submits ?placeId=&status= rather than dropping the parameters
    SessionSearchCriteria criteria =
        SessionSearchCriteria.from(
            Map.of("placeId", new String[] {""}, "status", new String[] {"  "}));

    // then
    assertThat(criteria.placeId()).isNull();
    assertThat(criteria.status()).isNull();
  }

  @Test
  void should_refuseAnUnknownParameter_when_oneIsSent() {
    // given: silently ignoring it would let a client believe a filter applied when it did not
    Map<String, String[]> parameters = Map.of("exercise", new String[] {"lats"});

    // when / then
    assertThatThrownBy(() -> SessionSearchCriteria.from(parameters))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("Unknown")
        .hasMessageContaining("exercise");
  }

  @Test
  void should_refuseARepeatedParameter_when_oneIsSentTwice() {
    // given: each filter takes one value, and taking the first silently would be a guess. The
    // name is a known one, so this cannot be answered by the unknown-parameter branch, and the
    // wording is asserted so that deleting this branch cannot be covered by that one either.
    Map<String, String[]> parameters = Map.of("status", new String[] {"DRAFT", "COMPLETED"});

    // when / then
    assertThatThrownBy(() -> SessionSearchCriteria.from(parameters))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("repeated")
        .hasMessageContaining("status");
  }

  @Test
  void should_refuseANonNumericLimit_when_oneIsSent() {
    // given / when / then
    assertThatThrownBy(() -> SessionSearchCriteria.from(Map.of("limit", new String[] {"many"})))
        .isInstanceOf(InvalidRequestException.class);
  }

  @Test
  void should_refuseALimitAboveTheMaximum_when_oneIsSent() {
    // given / when / then: CursorRequest refuses rather than clamping, and this binder asks it
    // rather than restating the bound, so the two can never disagree about what the maximum is
    assertThatThrownBy(
            () ->
                SessionSearchCriteria.from(
                    Map.of("limit", new String[] {String.valueOf(CursorRequest.MAX_LIMIT + 1)})))
        .isInstanceOf(InvalidRequestException.class);
    assertThat(
            SessionSearchCriteria.from(
                    Map.of("limit", new String[] {String.valueOf(CursorRequest.MAX_LIMIT)}))
                .limit())
        .isEqualTo(CursorRequest.MAX_LIMIT);
  }

  @Test
  void should_refuseAMalformedFromDate_when_oneIsSent() {
    // given / when / then: not an ISO date
    assertThatThrownBy(
            () -> SessionSearchCriteria.from(Map.of("from", new String[] {"08/01/2026"})))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("from");
  }

  @Test
  void should_refuseAMalformedToDate_when_oneIsSent() {
    // given / when / then
    assertThatThrownBy(() -> SessionSearchCriteria.from(Map.of("to", new String[] {"not-a-date"})))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("to");
  }

  @Test
  void should_refuseAMalformedPlaceId_when_oneIsSent() {
    // given: place is no longer a closed enum — the guard this pins is "not parseable as a UUID",
    // the same refusal a malformed routineId or exerciseId gets, not "not a recognised place"
    assertThatThrownBy(() -> SessionSearchCriteria.from(Map.of("placeId", new String[] {"MOON"})))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("placeId");
  }

  @Test
  void should_filterNormally_when_thePlaceIdIsWellFormedButUnknown() {
    // given: a syntactically valid UUID that names no place at all, or a stranger's — this binder
    // does not look it up, so both cases parse and filter identically. Checking existence or
    // ownership here would turn the filter into an oracle answering "does this place id exist" or
    // "does it belong to someone else" for any caller who can guess or enumerate ids.
    UUID unknownPlaceId = UUID.randomUUID();

    // when
    SessionSearchCriteria criteria =
        SessionSearchCriteria.from(Map.of("placeId", new String[] {unknownPlaceId.toString()}));

    // then: no exception, and the value is carried through unexamined
    assertThat(criteria.placeId()).isEqualTo(unknownPlaceId);
  }

  @Test
  void should_refuseAnInvalidStatus_when_oneIsSent() {
    // given: only DRAFT and COMPLETED are legal — this is the case Step 3's mutation targets:
    // a lenient SessionStatus lookup returning null on failure would let this fall through as
    // "unfiltered" rather than refusing the request
    assertThatThrownBy(
            () -> SessionSearchCriteria.from(Map.of("status", new String[] {"CANCELLED"})))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("status");
  }

  @Test
  void should_refuseAMalformedRoutineId_when_oneIsSent() {
    // given / when / then
    assertThatThrownBy(
            () -> SessionSearchCriteria.from(Map.of("routineId", new String[] {"not-a-uuid"})))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("routineId");
  }

  @Test
  void should_refuseAMalformedExerciseId_when_oneIsSent() {
    // given / when / then
    assertThatThrownBy(
            () -> SessionSearchCriteria.from(Map.of("exerciseId", new String[] {"not-a-uuid"})))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("exerciseId");
  }

  @Test
  void should_buildViaTheBuilder_when_fieldsAreSetIndividually() {
    // given / when: the canonical constructor is exercised through builder() rather than
    // directly — CLAUDE.md names this type as this project's one justified Builder use,
    // for its eight optional fields
    UUID placeId = UUID.randomUUID();
    UUID routineId = UUID.randomUUID();
    SessionSearchCriteria criteria =
        SessionSearchCriteria.builder()
            .from(LocalDate.parse("2026-08-01"))
            .to(LocalDate.parse("2026-08-31"))
            .placeId(placeId)
            .routineId(routineId)
            .status(SessionStatus.DRAFT)
            .cursor("abc")
            .limit(10)
            .build();

    // then
    assertThat(criteria.from()).isEqualTo(LocalDate.parse("2026-08-01"));
    assertThat(criteria.to()).isEqualTo(LocalDate.parse("2026-08-31"));
    assertThat(criteria.placeId()).isEqualTo(placeId);
    assertThat(criteria.routineId()).isEqualTo(routineId);
    assertThat(criteria.exerciseId()).isNull();
    assertThat(criteria.status()).isEqualTo(SessionStatus.DRAFT);
    assertThat(criteria.cursor()).isEqualTo("abc");
    assertThat(criteria.limit()).isEqualTo(10);
  }
}
