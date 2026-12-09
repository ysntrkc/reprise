package com.reprise.symptom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.reprise.exception.FieldViolationException;

class SymptomValidationTest {

  // Deliberately not today's date: a system-clock implementation cannot pass by accident.
  private final SymptomValidation validation =
      new SymptomValidation(Clock.fixed(Instant.parse("2020-04-05T12:00:00Z"), ZoneOffset.UTC));

  @Test
  void should_acceptOnlyTheApprovedRegions_when_aWriteIsValidated() {
    // Given/When/Then
    assertThat(BodyRegion.values())
        .extracting(Enum::name)
        .containsExactly(
            "HEAD",
            "NECK",
            "SHOULDER_LEFT",
            "SHOULDER_RIGHT",
            "UPPER_ARM_LEFT",
            "UPPER_ARM_RIGHT",
            "ELBOW_LEFT",
            "ELBOW_RIGHT",
            "FOREARM_LEFT",
            "FOREARM_RIGHT",
            "WRIST_HAND_LEFT",
            "WRIST_HAND_RIGHT",
            "CHEST",
            "ABDOMEN",
            "UPPER_BACK",
            "LOWER_BACK",
            "HIP_LEFT",
            "HIP_RIGHT",
            "GLUTE_LEFT",
            "GLUTE_RIGHT",
            "THIGH_LEFT",
            "THIGH_RIGHT",
            "KNEE_LEFT",
            "KNEE_RIGHT",
            "CALF_LEFT",
            "CALF_RIGHT",
            "ANKLE_FOOT_LEFT",
            "ANKLE_FOOT_RIGHT",
            "OTHER");
    assertThatCode(
            () ->
                validation.entry(
                    entry(LocalDate.of(2020, 4, 5), "SHOULDER_RIGHT", (short) 0, null, null, null)))
        .doesNotThrowAnyException();
    rejects(
        () -> validation.entry(entry(LocalDate.of(2020, 4, 5), null, (short) 0, null, null, null)));
    rejects(
        () ->
            validation.entry(
                entry(LocalDate.of(2020, 4, 5), "FUTURE_REGION", (short) 0, null, null, null)));
    assertThatCode(() -> validation.issue(issue("A", null, LocalDate.of(2020, 4, 5), null)))
        .doesNotThrowAnyException();
    rejects(() -> validation.issue(issue("A", "FUTURE_REGION", LocalDate.of(2020, 4, 5), null)));
  }

  @Test
  void should_acceptTheLatestZonesToday_when_theServerDateIsStillYesterday() {
    // Given: the clock reads 2020-04-05T12:00Z, which is already 2020-04-06 02:00 in UTC+14.
    // A device east of UTC logs its own "today" before the server's UTC date has turned;
    // refusing it would be MALFORMED, and MALFORMED dead-letters a record typed mid-set.

    // When/Then
    rejects(() -> validation.entry(entry(null, "HEAD", (short) 0, null, null, null)));
    assertThatCode(
            () ->
                validation.entry(
                    entry(LocalDate.of(2020, 4, 6), "HEAD", (short) 0, null, null, null)))
        .doesNotThrowAnyException();
    rejects(
        () ->
            validation.entry(entry(LocalDate.of(2020, 4, 7), "HEAD", (short) 0, null, null, null)));
  }

  @Test
  void should_acceptZeroAndTenButRejectOutsideSeverityRange() {
    // Given/When/Then
    for (short accepted : new short[] {0, 10}) {
      assertThatCode(
              () ->
                  validation.entry(
                      entry(LocalDate.of(2020, 4, 5), "HEAD", accepted, null, null, null)))
          .doesNotThrowAnyException();
    }
    for (Short refused : new Short[] {null, -1, 11}) {
      rejects(
          () ->
              validation.entry(entry(LocalDate.of(2020, 4, 5), "HEAD", refused, null, null, null)));
    }
  }

  @Test
  void should_applyExactTextBoundsAndExerciseExclusivity() {
    // Given/When/Then
    assertThatCode(
            () ->
                validation.entry(
                    entry(
                        LocalDate.of(2020, 4, 5),
                        "HEAD",
                        (short) 1,
                        "x".repeat(2000),
                        null,
                        "n".repeat(120))))
        .doesNotThrowAnyException();
    rejects(
        () ->
            validation.entry(
                entry(LocalDate.of(2020, 4, 5), "HEAD", (short) 1, "x".repeat(2001), null, null)));
    rejects(
        () ->
            validation.entry(
                entry(LocalDate.of(2020, 4, 5), "HEAD", (short) 1, null, null, "n".repeat(121))));
    rejects(
        () ->
            validation.entry(
                entry(
                    LocalDate.of(2020, 4, 5),
                    "HEAD",
                    (short) 1,
                    null,
                    UUID.randomUUID(),
                    "Named movement")));
  }

  @Test
  void should_applyTitleAndDateBoundaries_when_issueIsValidated() {
    // Given/When/Then
    assertThatCode(
            () ->
                validation.issue(
                    issue("A", "HEAD", LocalDate.of(2020, 4, 5), LocalDate.of(2020, 4, 5))))
        .doesNotThrowAnyException();
    assertThatCode(
            () -> validation.issue(issue("x".repeat(80), "HEAD", LocalDate.of(2020, 4, 5), null)))
        .doesNotThrowAnyException();
    rejects(() -> validation.issue(issue(null, "HEAD", LocalDate.of(2020, 4, 5), null)));
    rejects(() -> validation.issue(issue("", "HEAD", LocalDate.of(2020, 4, 5), null)));
    rejects(() -> validation.issue(issue(" ", "HEAD", LocalDate.of(2020, 4, 5), null)));
    rejects(() -> validation.issue(issue("x".repeat(81), "HEAD", LocalDate.of(2020, 4, 5), null)));
    rejects(() -> validation.issue(issue("A", "HEAD", null, null)));
    rejects(
        () ->
            validation.issue(
                issue("A", "HEAD", LocalDate.of(2020, 4, 5), LocalDate.of(2020, 4, 4))));
  }

  private static void rejects(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
    assertThatThrownBy(call).isInstanceOf(FieldViolationException.class);
  }

  private static SymptomEntryPayload entry(
      LocalDate date,
      String region,
      Short severity,
      String description,
      UUID exerciseId,
      String customName) {
    return new SymptomEntryPayload(
        UUID.randomUUID(),
        date,
        region,
        severity,
        description,
        null,
        exerciseId,
        customName,
        null,
        null,
        null,
        null,
        null);
  }

  private static SymptomIssuePayload issue(
      String title, String region, LocalDate opened, LocalDate resolved) {
    return new SymptomIssuePayload(
        UUID.randomUUID(), title, region, opened, resolved, null, null, null, null);
  }
}
