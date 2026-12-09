package com.reprise.routine.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.RecordComponent;
import java.util.Arrays;

import org.junit.jupiter.api.Test;

import com.reprise.routine.dto.response.SharePerson;
import com.reprise.routine.dto.response.SharedRoutineEntry;
import com.reprise.routine.dto.response.SharedRoutinePayload;

class SharedRoutinePayloadShapeTest {
  /** Spec D6: a new field on the shared payload is a deliberate change, never a leak by default. */
  @Test
  void should_carryExactlyTheStructureFields_when_aRoutineIsShared() {
    assertThat(
            Arrays.stream(SharedRoutinePayload.class.getRecordComponents())
                .map(RecordComponent::getName))
        .containsExactly("routineName", "description", "sharedBy", "exercises");
    assertThat(
            Arrays.stream(SharedRoutineEntry.class.getRecordComponents())
                .map(RecordComponent::getName))
        .containsExactly(
            "name",
            "kind",
            "bodyweight",
            "supersetGroup",
            "targetSets",
            "targetReps",
            "targetSetReps",
            "targetDurationSeconds",
            "targetRestSeconds",
            "note",
            "custom");
    assertThat(Arrays.stream(SharePerson.class.getRecordComponents()).map(RecordComponent::getName))
        .containsExactly("displayName");
  }
}
