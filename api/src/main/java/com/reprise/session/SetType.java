package com.reprise.session;

/** Mirrors chk_sets_type. */
public enum SetType {
  WARMUP,
  WORKING,
  DROP,
  FAILURE;

  /**
   * Whether a set of this type is evidence of what the user is training at.
   *
   * <p>False for {@code WARMUP} only. {@code DROP} and {@code FAILURE} are real working sets and
   * count; a warm-up is not a value anyone wants prefilled as their working weight, and {@code
   * docs/reprise-requirements.md} already excludes warm-ups from metrics.
   *
   * <p>On the enum rather than in a helper class because this question has three call sites in two
   * packages — {@code LastValuesReader.topSet}, {@code SessionDraftFactory}'s from-routine prefill
   * and {@code RoutineDraftFactory}'s from-session target derivation — and the answer must be one
   * answer. A helper in {@code com.reprise.session} could not have served the third: {@code
   * RoutineDraftFactory} is in the other package, and this enum is already public through {@code
   * ExerciseSetResponse}, so reaching it needs no new port.
   */
  public boolean countsTowardTargets() {
    return this != WARMUP;
  }
}
