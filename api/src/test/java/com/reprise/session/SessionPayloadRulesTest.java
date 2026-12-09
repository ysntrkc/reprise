package com.reprise.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.util.List;
import java.util.UUID;

import jakarta.validation.Validation;
import jakarta.validation.Validator;

import org.junit.jupiter.api.Test;

import com.reprise.exception.FieldViolationException;
import com.reprise.exception.InvalidRequestException;
import com.reprise.session.dto.request.ExerciseSetFields;
import com.reprise.session.dto.request.SessionExerciseFields;

/**
 * The payload-shape rules a session-exercise list must satisfy before any of it is reconciled
 * against storage — no repository here, no mock either; every case is a plain call against a
 * request DTO tree. {@code SessionExerciseReconcilerTest} covers the reconciliation these rules
 * gate.
 */
class SessionPayloadRulesTest {

  private static final UUID EX_FIRST = UUID.fromString("018f2c00-0000-7000-8000-0000000000c1");
  private static final UUID EX_SECOND = UUID.fromString("018f2c00-0000-7000-8000-0000000000c2");
  private static final UUID EX_THIRD = UUID.fromString("018f2c00-0000-7000-8000-0000000000c3");

  /**
   * Set ids, a distinct range from the exercise ids above so a mix-up is not accidentally hidden.
   */
  private static final UUID SET_FIRST = UUID.fromString("018f2c00-0000-7000-8000-0000000000e1");

  private static final UUID SET_SECOND = UUID.fromString("018f2c00-0000-7000-8000-0000000000e2");

  // -------------------------------------------------------------- duplicate ids in one payload

  @Test
  void should_refuseThePayload_when_twoEntriesShareAnExerciseId() {
    // given
    List<SessionExerciseFields> entries =
        List.of(
            entry(EX_FIRST, (short) 0), entry(EX_SECOND, (short) 1), entry(EX_FIRST, (short) 2));

    // when
    Throwable thrown = catchThrowable(() -> SessionPayloadRules.requireDistinctIds(entries));

    // then: a 400 naming the repeat, not the first occurrence
    assertThat(thrown).isInstanceOf(InvalidRequestException.class);
    assertThat(fieldsOf(thrown)).containsExactly("exercises[2].id");
  }

  @Test
  void should_reportEveryRepeat_when_severalExerciseIdsCollide() {
    // given
    List<SessionExerciseFields> entries =
        List.of(
            entry(EX_FIRST, (short) 0),
            entry(EX_SECOND, (short) 1),
            entry(EX_FIRST, (short) 2),
            entry(EX_THIRD, (short) 3),
            entry(EX_SECOND, (short) 4));

    // when
    Throwable thrown = catchThrowable(() -> SessionPayloadRules.requireDistinctIds(entries));

    // then
    assertThat(fieldsOf(thrown)).containsExactly("exercises[2].id", "exercises[4].id");
  }

  @Test
  void should_acceptThePayload_when_severalEntriesCarryNoIdAtAll() {
    // given
    List<SessionExerciseFields> entries = List.of(entry(null, (short) 0), entry(null, (short) 1));

    // when / then
    assertThat(catchThrowable(() -> SessionPayloadRules.requireDistinctIds(entries))).isNull();
  }

  @Test
  void should_refuseThePayload_when_oneExercisesOwnSetsRepeatAnId() {
    // given: a repeat within one exercise's own set list
    List<SessionExerciseFields> entries =
        List.of(
            entryWithSets(
                EX_FIRST,
                (short) 0,
                List.of(setEntry(SET_FIRST, (short) 0), setEntry(SET_FIRST, (short) 1))));

    // when
    Throwable thrown = catchThrowable(() -> SessionPayloadRules.requireDistinctIds(entries));

    // then
    assertThat(fieldsOf(thrown)).containsExactly("exercises[0].sets[1].id");
  }

  @Test
  void should_refuseThePayload_when_aSetIdIsRepeatedAcrossTwoDifferentExercises() {
    // given: the gap ExerciseSetReconciler.requireDistinctIds cannot see on its own — the same set
    // id repeated across two different exercises' own lists, not moved: a move carries the id
    // under one list only, this one carries it under both. Each list is individually clean; only a
    // session-wide check catches this. Left unchecked, the second reconcile() call to see this id
    // finds it absent from its own slice of the pre-loaded map and takes the insert path under an
    // id the first call's row already carries — freshly built too here, since neither occurrence is
    // ever stored — NonUniqueObjectException inside persist(), translated to DuplicateKeyException,
    // a DataIntegrityViolationException subclass the global advice maps to 409 DUPLICATE_RESOURCE,
    // not the 400 this check exists to give instead.
    List<SessionExerciseFields> entries =
        List.of(
            entryWithSets(EX_FIRST, (short) 0, List.of(setEntry(SET_FIRST, (short) 0))),
            entryWithSets(EX_SECOND, (short) 1, List.of(setEntry(SET_FIRST, (short) 0))));

    // when
    Throwable thrown = catchThrowable(() -> SessionPayloadRules.requireDistinctIds(entries));

    // then: the second occurrence is named, wherever it falls — here, under the other exercise
    assertThat(fieldsOf(thrown)).containsExactly("exercises[1].sets[0].id");
  }

  @Test
  void should_acceptThePayload_when_everySetIdIsDistinctAcrossExercises() {
    // given
    List<SessionExerciseFields> entries =
        List.of(
            entryWithSets(EX_FIRST, (short) 0, List.of(setEntry(SET_FIRST, (short) 0))),
            entryWithSets(EX_SECOND, (short) 1, List.of(setEntry(SET_SECOND, (short) 0))));

    // when / then
    assertThat(catchThrowable(() -> SessionPayloadRules.requireDistinctIds(entries))).isNull();
  }

  // ------------------------------------------------------------------------------- BR-01

  @Test
  void should_refuseTheEntry_when_itNamesNeitherAnExerciseNorACustomName() {
    // given
    List<SessionExerciseFields> entries =
        List.of(
            new SessionExerciseFields(
                null,
                null,
                null,
                (short) 0,
                SessionExerciseKind.STRENGTH,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                List.of()));

    // when
    Throwable thrown = catchThrowable(() -> SessionPayloadRules.requireIdentified(entries));

    // then: a 400, not the 409 chk_session_exercises_identity would produce
    assertThat(thrown).isInstanceOf(InvalidRequestException.class);
    assertThat(fieldsOf(thrown)).containsExactly("exercises[0]");
  }

  @Test
  void should_reportEveryUnidentifiedEntry_when_severalAreUnidentified() {
    // given
    List<SessionExerciseFields> entries =
        List.of(
            new SessionExerciseFields(
                null,
                null,
                "Named",
                (short) 0,
                SessionExerciseKind.STRENGTH,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                List.of()),
            new SessionExerciseFields(
                null,
                null,
                null,
                (short) 1,
                SessionExerciseKind.STRENGTH,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                List.of()),
            new SessionExerciseFields(
                null,
                null,
                null,
                (short) 2,
                SessionExerciseKind.STRENGTH,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                List.of()));

    // when
    Throwable thrown = catchThrowable(() -> SessionPayloadRules.requireIdentified(entries));

    // then
    assertThat(fieldsOf(thrown)).containsExactly("exercises[1]", "exercises[2]");
  }

  @Test
  void should_acceptTheEntry_when_itNamesBothAnExerciseAndACustomName() {
    // given: both together is legal — a catalogue reference with an overridden display name
    List<SessionExerciseFields> entries =
        List.of(
            new SessionExerciseFields(
                null,
                UUID.randomUUID(),
                "Overridden",
                (short) 0,
                SessionExerciseKind.STRENGTH,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                List.of()));

    // when / then
    assertThat(catchThrowable(() -> SessionPayloadRules.requireIdentified(entries))).isNull();
  }

  // -------------------------------------------------------------------- per-set rep targets

  @Test
  void should_refuse_when_targetSetRepsOnHoldEntry() {
    SessionExerciseFields entry = entryWithTargetSetReps(SessionExerciseKind.HOLD, List.of("12"));

    Throwable thrown =
        catchThrowable(() -> SessionPayloadRules.requireTargetSetRepsOnStrength(List.of(entry)));

    assertThat(thrown).isInstanceOf(InvalidRequestException.class);
    assertThat(fieldsOf(thrown)).containsExactly("exercises[0].targetSetReps");
  }

  @Test
  void should_accept_when_targetSetRepsUsesDefaultStrengthKind() {
    SessionExerciseFields entry = entryWithTargetSetReps(null, List.of("12", "10", "8"));

    assertThat(
            catchThrowable(
                () -> SessionPayloadRules.requireTargetSetRepsOnStrength(List.of(entry))))
        .isNull();
  }

  @Test
  void should_refuse_when_targetSetRepsIsEmpty() {
    assertThat(violations(entryWithTargetSetReps(SessionExerciseKind.STRENGTH, List.of())))
        .contains("targetSetReps");
  }

  @Test
  void should_refuse_when_targetSetRepsHas101Elements() {
    assertThat(
            violations(
                entryWithTargetSetReps(
                    SessionExerciseKind.STRENGTH, java.util.Collections.nCopies(101, "8"))))
        .contains("targetSetReps");
  }

  @Test
  void should_refuse_when_targetSetRepsHasABlankElement() {
    assertThat(violations(entryWithTargetSetReps(SessionExerciseKind.STRENGTH, List.of("12", " "))))
        .contains("targetSetReps[1].<list element>");
  }

  @Test
  void should_refuse_when_targetSetRepsHasA21CharacterElement() {
    assertThat(
            violations(
                entryWithTargetSetReps(
                    SessionExerciseKind.STRENGTH, List.of("123456789012345678901"))))
        .contains("targetSetReps[0].<list element>");
  }

  @Test
  void should_accept_when_targetSetRepsLengthDiffersFromSets() {
    SessionExerciseFields entry =
        entryWithTargetSetReps(SessionExerciseKind.STRENGTH, List.of("12", "10", "8"));

    assertThat(violations(entry)).isEmpty();
    assertThat(
            catchThrowable(
                () -> SessionPayloadRules.requireTargetSetRepsOnStrength(List.of(entry))))
        .isNull();
  }

  // ------------------------------------------------------------------------------- fixtures

  private static SessionExerciseFields entry(UUID id, short orderIndex) {
    return entryWithSets(id, orderIndex, List.of());
  }

  private static SessionExerciseFields entryWithSets(
      UUID id, short orderIndex, List<ExerciseSetFields> sets) {
    return new SessionExerciseFields(
        id,
        null,
        "Custom",
        orderIndex,
        SessionExerciseKind.STRENGTH,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        sets);
  }

  private static SessionExerciseFields entryWithTargetSetReps(
      SessionExerciseKind kind, List<String> targetSetReps) {
    return new SessionExerciseFields(
        null,
        null,
        "Custom",
        (short) 0,
        kind,
        null,
        false,
        (short) 4,
        null,
        targetSetReps,
        null,
        null,
        null,
        null,
        List.of(
            setEntry(null, (short) 0),
            setEntry(null, (short) 1),
            setEntry(null, (short) 2),
            setEntry(null, (short) 3)));
  }

  private static List<String> violations(SessionExerciseFields entry) {
    try (var factory = Validation.buildDefaultValidatorFactory()) {
      Validator validator = factory.getValidator();
      return validator.validate(entry).stream()
          .map(violation -> violation.getPropertyPath().toString())
          .toList();
    }
  }

  private static ExerciseSetFields setEntry(UUID id, short setIndex) {
    return new ExerciseSetFields(
        id,
        setIndex,
        SetType.WORKING,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null);
  }

  /** The {@code errors} array the advice serialises, read back as its field names. */
  private static List<String> fieldsOf(Throwable thrown) {
    assertThat(thrown).isInstanceOf(FieldViolationException.class);
    return ((FieldViolationException) thrown)
        .errors().stream().map(violation -> violation.get("field")).toList();
  }
}
