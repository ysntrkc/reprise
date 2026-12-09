package com.reprise.sync;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * Test coverage for {@link MutationOutcome} factory methods, ensuring correct shape and field
 * values across all three outcomes: successful application, conflict with reason and server copy,
 * and forbidden access.
 */
class MutationOutcomeTest {

  @Test
  void should_produceSuccessfulOutcome_when_applied() {
    // given / when
    MutationOutcome outcome = MutationOutcome.applied();

    // then
    assertThat(outcome.wasApplied()).isTrue();
    assertThat(outcome.reason()).isNull();
    assertThat(outcome.serverVersion()).isNull();
    assertThat(outcome.serverPayload()).isNull();
  }

  @Test
  void should_produceConflictOutcome_when_conflict() {
    // given
    ConflictReason reason = ConflictReason.VERSION_MISMATCH;
    Integer serverVersion = 3;
    Object serverPayload = new Object();

    // when
    MutationOutcome outcome = MutationOutcome.conflict(reason, serverVersion, serverPayload);

    // then
    assertThat(outcome.wasApplied()).isFalse();
    assertThat(outcome.reason()).isEqualTo(reason);
    assertThat(outcome.serverVersion()).isEqualTo(serverVersion);
    assertThat(outcome.serverPayload()).isEqualTo(serverPayload);
  }

  @Test
  void should_produceForbiddenOutcome_when_forbidden() {
    // given / when
    MutationOutcome outcome = MutationOutcome.forbidden();

    // then
    assertThat(outcome.wasApplied()).isFalse();
    assertThat(outcome.reason()).isEqualTo(ConflictReason.FORBIDDEN);
    assertThat(outcome.serverVersion()).isNull();
    assertThat(outcome.serverPayload()).isNull();
  }
}
