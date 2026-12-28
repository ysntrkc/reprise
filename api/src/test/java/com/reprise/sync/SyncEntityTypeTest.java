package com.reprise.sync;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * Spec §1.2: `client_updated_at` exists on `routines`, `workout_sessions`, `places`,
 * `symptom_entries`, `symptom_issues` and `body_measurements` — the six aggregate roots a client
 * mutates offline — and on no other table, which is the schema's own statement about which rows
 * those are. `exercises` carries `version` and `deleted_at` but not that column — it flows down and
 * never up.
 */
class SyncEntityTypeTest {

  @Test
  void should_bePushable_when_theTypeIsAClientMutatedRoot() {
    // given / when / then
    assertThat(SyncEntityType.WORKOUT_SESSION.pushable()).isTrue();
    assertThat(SyncEntityType.ROUTINE.pushable()).isTrue();
  }

  @Test
  void should_notBePushable_when_theTypeOnlyFlowsDown() {
    // given / when / then: a catalogue row is edited by the weekly import, never by a device
    assertThat(SyncEntityType.EXERCISE.pushable()).isFalse();
  }

  @Test
  void should_coverEveryType_when_countingPushableAndPullable() {
    // given / when / then: every declared type is pullable; the split is only about push,
    // so a new type added without a decision about push shows up here
    assertThat(SyncEntityType.values()).hasSize(7);
    assertThat(SyncEntityType.SYMPTOM_ENTRY.pushable()).isTrue();
    assertThat(SyncEntityType.SYMPTOM_ISSUE.pushable()).isTrue();
    assertThat(SyncEntityType.BODY_MEASUREMENT.pushable()).isTrue();
  }

  @Test
  void should_bePushable_when_theTypeIsPlace() {
    // Places are created and renamed offline — a new gym is exactly the thing you name while
    // standing in it with no signal — so unlike EXERCISE this type carries client_updated_at
    // and accepts a push.
    assertThat(SyncEntityType.PLACE.pushable()).isTrue();
  }
}
