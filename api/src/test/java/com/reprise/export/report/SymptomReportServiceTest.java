package com.reprise.export.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.reprise.export.SymptomExportRow;
import com.reprise.export.SymptomExportService;
import com.reprise.export.report.SymptomReportModel.EntryLine;
import com.reprise.export.report.SymptomReportModel.IssueSection;
import com.reprise.export.report.SymptomReportModel.RegionChart;
import com.reprise.session.SessionHistoryReader;
import com.reprise.session.SessionReader;
import com.reprise.session.dto.response.SessionExportRow;

@ExtendWith(MockitoExtension.class)
class SymptomReportServiceTest {

  private static final UUID USER_A = UUID.fromString("018f0000-0000-7000-8000-000000000001");
  private static final LocalDate FROM = LocalDate.of(2026, 9, 1);
  private static final LocalDate TO = LocalDate.of(2026, 9, 30);
  private static final Instant GENERATED_AT = Instant.parse("2026-09-20T12:00:00Z");

  @Mock private SymptomExportService symptomExportService;
  @Mock private SessionReader sessionReader;
  @Mock private SessionHistoryReader sessionHistoryReader;

  private SymptomReportService service;

  @BeforeEach
  void setUp() {
    service =
        new SymptomReportService(
            symptomExportService,
            sessionReader,
            sessionHistoryReader,
            Clock.fixed(GENERATED_AT, ZoneOffset.UTC));
  }

  @Test
  void should_assembleReportSections_when_symptomsAndSessionsExist() {
    // Given
    UUID openIssueId = UUID.fromString("018f0000-0000-7000-8000-000000000010");
    UUID resolvedIssueId = UUID.fromString("018f0000-0000-7000-8000-000000000020");
    UUID deletedIssueId = UUID.fromString("018f0000-0000-7000-8000-000000000030");

    UUID liveSessionId = UUID.fromString("018f0000-0000-7000-8000-000000000100");
    UUID legExtensionId = UUID.fromString("018f0000-0000-7000-8000-000000000200");
    UUID overheadPressId = UUID.fromString("018f0000-0000-7000-8000-000000000201");
    UUID unrelatedExerciseId = UUID.fromString("018f0000-0000-7000-8000-000000000202");

    // Symptoms: open issue, resolved issue, tombstoned/missing issue, standalone. Two regions:
    // KNEE_LEFT (2), SHOULDER_RIGHT (1).
    SymptomExportRow openKneeRow =
        symptomRow(
            LocalDate.of(2026, 9, 10),
            "KNEE_LEFT",
            (short) 4,
            "Knee sore after quad work",
            openIssueId,
            "Open knee",
            "KNEE_LEFT",
            "OPEN",
            LocalDate.of(2026, 9, 1),
            null,
            liveSessionId,
            LocalDate.of(2026, 9, 10),
            null,
            "  leg extension  ",
            "Leg extension");

    SymptomExportRow resolvedShoulderRow =
        symptomRow(
            LocalDate.of(2026, 9, 12),
            "SHOULDER_RIGHT",
            (short) 3,
            "Shoulder felt stable",
            resolvedIssueId,
            "Resolved shoulder",
            "SHOULDER_RIGHT",
            "RESOLVED",
            LocalDate.of(2026, 9, 2),
            LocalDate.of(2026, 9, 15),
            liveSessionId,
            LocalDate.of(2026, 9, 10),
            overheadPressId,
            null,
            "Overhead Press");

    SymptomExportRow deletedIssueRow =
        symptomRow(
            LocalDate.of(2026, 9, 14),
            "KNEE_LEFT",
            (short) 5,
            "Dangling knee issue",
            deletedIssueId,
            null,
            null,
            "DELETED",
            null,
            null,
            null,
            null,
            null,
            null,
            null);

    SymptomExportRow standaloneRow =
        symptomRow(
            LocalDate.of(2026, 9, 16),
            "KNEE_LEFT",
            (short) 2,
            "Standalone ache without session",
            null,
            null,
            null,
            "",
            null,
            null,
            null,
            null,
            null,
            null,
            null);

    when(symptomExportService.rows(USER_A, FROM, TO))
        .thenReturn(List.of(openKneeRow, resolvedShoulderRow, deletedIssueRow, standaloneRow));
    when(sessionHistoryReader.deletedSessionIds(eq(USER_A), anySet())).thenReturn(Set.of());

    // Session export rows: warm-up, incomplete, 3 completed working sets, and unrelated exercise
    SessionExportRow warmupSet =
        sessionSet(
            liveSessionId,
            null,
            "Leg extension",
            UUID.randomUUID(),
            "WARMUP",
            (short) 10,
            "20.0",
            false,
            true);
    SessionExportRow incompleteSet =
        sessionSet(
            liveSessionId,
            null,
            "Leg extension",
            UUID.randomUUID(),
            "WORKING",
            (short) 10,
            "40.0",
            false,
            false);
    SessionExportRow working1 =
        sessionSet(
            liveSessionId,
            null,
            "Leg extension",
            UUID.randomUUID(),
            "WORKING",
            (short) 10,
            "40.0",
            false,
            true);
    SessionExportRow working2 =
        sessionSet(
            liveSessionId,
            null,
            "Leg extension",
            UUID.randomUUID(),
            "WORKING",
            (short) 8,
            "40.0",
            false,
            true);
    SessionExportRow working3 =
        sessionSet(
            liveSessionId,
            null,
            "Leg extension",
            UUID.randomUUID(),
            "WORKING",
            (short) 10,
            "35.0",
            false,
            true);
    SessionExportRow unrelated =
        sessionSet(
            liveSessionId,
            unrelatedExerciseId,
            "Bench Press",
            UUID.randomUUID(),
            "WORKING",
            (short) 10,
            "60.0",
            false,
            true);

    when(sessionReader.exportRows(USER_A, FROM, TO))
        .thenReturn(List.of(warmupSet, incompleteSet, working1, working2, working3, unrelated));

    // When
    SymptomReportModel report = service.report(USER_A, FROM, TO);

    // Then: exportRows called exactly once
    verify(sessionReader, times(1)).exportRows(USER_A, FROM, TO);

    // Issue sections ordered open before resolved
    assertThat(report.issues())
        .extracting(IssueSection::title)
        .containsExactly("Open knee", "Resolved shoulder");

    // Training context formatted with compact working sets
    String context = report.issues().getFirst().entries().getFirst().trainingContext();
    assertThat(context).isEqualTo("Leg extension — 40 kg × 10, 40 kg × 8, 35 kg × 10");

    // Charts ordered by entry count descending (Left knee has 3 entries, Right shoulder has 1)
    assertThat(report.charts())
        .extracting(RegionChart::region)
        .containsExactly("Left knee", "Right shoulder");

    // Standalone contains true standalone and dangling/deleted issue entries
    assertThat(report.standalone())
        .extracting(EntryLine::description)
        .containsExactly("Dangling knee issue", "Standalone ache without session");
    assertThat(report.standalone().get(1).trainingContext()).isEmpty();
  }

  @Test
  void should_includeOnlyCompletedWorkingSets_when_linkedToSession() {
    // Given
    UUID sessionId = UUID.fromString("018f0000-0000-7000-8000-000000000100");
    UUID exerciseId = UUID.fromString("018f0000-0000-7000-8000-000000000200");

    SymptomExportRow symptom =
        symptomRow(
            LocalDate.of(2026, 9, 10),
            "KNEE_LEFT",
            (short) 4,
            "Knee issue",
            null,
            null,
            null,
            "",
            null,
            null,
            sessionId,
            LocalDate.of(2026, 9, 10),
            exerciseId,
            null,
            "Squat");

    when(symptomExportService.rows(USER_A, FROM, TO)).thenReturn(List.of(symptom));
    when(sessionHistoryReader.deletedSessionIds(eq(USER_A), anySet())).thenReturn(Set.of());

    SessionExportRow warmup =
        sessionSet(
            sessionId,
            exerciseId,
            "Squat",
            UUID.randomUUID(),
            "WARMUP",
            (short) 10,
            "50.0",
            false,
            true);
    SessionExportRow incomplete =
        sessionSet(
            sessionId,
            exerciseId,
            "Squat",
            UUID.randomUUID(),
            "WORKING",
            (short) 5,
            "100.0",
            false,
            false);
    SessionExportRow working =
        sessionSet(
            sessionId,
            exerciseId,
            "Squat",
            UUID.randomUUID(),
            "WORKING",
            (short) 5,
            "100.0",
            false,
            true);

    when(sessionReader.exportRows(USER_A, FROM, TO))
        .thenReturn(List.of(warmup, incomplete, working));

    // When
    SymptomReportModel report = service.report(USER_A, FROM, TO);

    // Then: warmup and incomplete sets excluded
    String context = report.standalone().getFirst().trainingContext();
    assertThat(context).isEqualTo("Squat — 100 kg × 5");
  }

  @Test
  void should_matchTheNamedExercise_when_caseAndWhitespaceDiffer() {
    // Given
    UUID sessionId = UUID.fromString("018f0000-0000-7000-8000-000000000100");
    SymptomExportRow symptom =
        symptomRow(
            LocalDate.of(2026, 9, 10),
            "ELBOW_LEFT",
            (short) 3,
            "Elbow ache",
            null,
            null,
            null,
            "",
            null,
            null,
            sessionId,
            LocalDate.of(2026, 9, 10),
            null,
            "  biceps curl  ",
            "Biceps Curl");

    when(symptomExportService.rows(USER_A, FROM, TO)).thenReturn(List.of(symptom));
    when(sessionHistoryReader.deletedSessionIds(eq(USER_A), anySet())).thenReturn(Set.of());

    SessionExportRow set =
        sessionSet(
            sessionId,
            null,
            "Biceps Curl",
            UUID.randomUUID(),
            "WORKING",
            (short) 12,
            "14.0",
            false,
            true);
    when(sessionReader.exportRows(USER_A, FROM, TO)).thenReturn(List.of(set));

    // When
    SymptomReportModel report = service.report(USER_A, FROM, TO);

    // Then
    String context = report.standalone().getFirst().trainingContext();
    assertThat(context).isEqualTo("Biceps Curl — 14 kg × 12");
  }

  @Test
  void should_nameDeletedSession_withoutInventingSets() {
    // Given
    UUID deletedSessionId = UUID.fromString("018f0000-0000-7000-8000-000000000100");
    SymptomExportRow symptom =
        symptomRow(
            LocalDate.of(2026, 9, 10),
            "CHEST",
            (short) 4,
            "Chest ache",
            null,
            null,
            null,
            "",
            null,
            null,
            deletedSessionId,
            LocalDate.of(2026, 9, 10),
            null,
            "Bench",
            "Bench");

    when(symptomExportService.rows(USER_A, FROM, TO)).thenReturn(List.of(symptom));
    when(sessionHistoryReader.deletedSessionIds(eq(USER_A), anySet()))
        .thenReturn(Set.of(deletedSessionId));
    when(sessionReader.exportRows(USER_A, FROM, TO)).thenReturn(List.of());

    // When
    SymptomReportModel report = service.report(USER_A, FROM, TO);

    // Then
    String context = report.standalone().getFirst().trainingContext();
    assertThat(context).isEqualTo("Session deleted");
  }

  @Test
  void should_formatPerSideSetsWithSlashSide() {
    // Given
    UUID sessionId = UUID.fromString("018f0000-0000-7000-8000-000000000100");
    UUID dumbbellRowId = UUID.fromString("018f0000-0000-7000-8000-000000000200");

    SymptomExportRow symptom =
        symptomRow(
            LocalDate.of(2026, 9, 10),
            "UPPER_BACK",
            (short) 2,
            "Back tweak",
            null,
            null,
            null,
            "",
            null,
            null,
            sessionId,
            LocalDate.of(2026, 9, 10),
            dumbbellRowId,
            null,
            "Dumbbell Row");

    when(symptomExportService.rows(USER_A, FROM, TO)).thenReturn(List.of(symptom));
    when(sessionHistoryReader.deletedSessionIds(eq(USER_A), anySet())).thenReturn(Set.of());

    SessionExportRow set =
        sessionSet(
            sessionId,
            dumbbellRowId,
            "Dumbbell Row",
            UUID.randomUUID(),
            "WORKING",
            (short) 10,
            "25.0",
            true,
            true);
    when(sessionReader.exportRows(USER_A, FROM, TO)).thenReturn(List.of(set));

    // When
    SymptomReportModel report = service.report(USER_A, FROM, TO);

    // Then
    String context = report.standalone().getFirst().trainingContext();
    assertThat(context).isEqualTo("Dumbbell Row — 25 kg/side × 10");
  }

  @Test
  void should_reportLiveSessionOutsideRange() {
    // Given: live session on 2026-08-20, while report range is 2026-09-01 to 2026-09-30
    UUID sessionId = UUID.fromString("018f0000-0000-7000-8000-000000000100");
    SymptomExportRow symptom =
        symptomRow(
            LocalDate.of(2026, 9, 10),
            "HIP_LEFT",
            (short) 3,
            "Hip ache",
            null,
            null,
            null,
            "",
            null,
            null,
            sessionId,
            LocalDate.of(2026, 8, 20),
            null,
            "Squat",
            "Squat");

    when(symptomExportService.rows(USER_A, FROM, TO)).thenReturn(List.of(symptom));
    when(sessionHistoryReader.deletedSessionIds(eq(USER_A), anySet())).thenReturn(Set.of());
    when(sessionReader.exportRows(USER_A, FROM, TO)).thenReturn(List.of());

    // When
    SymptomReportModel report = service.report(USER_A, FROM, TO);

    // Then
    String context = report.standalone().getFirst().trainingContext();
    assertThat(context).isEqualTo("Session on 2026-08-20 (not in this report's range)");
  }

  @Test
  void should_orderEqualCountChartsByRegion_when_regionsTie() {
    // Given: one standalone entry in each of two regions, the later label first
    SymptomExportRow shoulder =
        symptomRow(
            LocalDate.of(2026, 9, 10),
            "SHOULDER_LEFT",
            (short) 4,
            "Ache",
            null,
            null,
            null,
            "",
            null,
            null,
            null,
            null,
            null,
            "",
            null);
    SymptomExportRow hip =
        symptomRow(
            LocalDate.of(2026, 9, 11),
            "HIP_LEFT",
            (short) 2,
            "Ache",
            null,
            null,
            null,
            "",
            null,
            null,
            null,
            null,
            null,
            "",
            null);
    when(symptomExportService.rows(USER_A, FROM, TO)).thenReturn(List.of(shoulder, hip));
    when(sessionReader.exportRows(USER_A, FROM, TO)).thenReturn(List.of());

    // When
    SymptomReportModel report = service.report(USER_A, FROM, TO);

    // Then: equal counts fall back to the region label, alphabetically
    assertThat(report.charts())
        .extracting(RegionChart::region)
        .containsExactly(RegionLabels.label("HIP_LEFT"), RegionLabels.label("SHOULDER_LEFT"));
  }

  private static SymptomExportRow symptomRow(
      LocalDate occurredOn,
      String bodyRegion,
      short severity,
      String description,
      UUID issueId,
      String issueTitle,
      String issueBodyRegion,
      String issueStatus,
      LocalDate issueOpenedOn,
      LocalDate issueResolvedOn,
      UUID relatedSessionId,
      LocalDate sessionPerformedOn,
      UUID relatedExerciseId,
      String customExerciseName,
      String exerciseName) {
    return new SymptomExportRow(
        occurredOn,
        bodyRegion,
        severity,
        description,
        issueTitle,
        issueBodyRegion,
        issueStatus,
        issueOpenedOn,
        issueResolvedOn,
        sessionPerformedOn,
        exerciseName,
        relatedSessionId,
        relatedExerciseId,
        customExerciseName,
        issueId);
  }

  private static SessionExportRow sessionSet(
      UUID sessionId,
      UUID exerciseId,
      String exerciseName,
      UUID setId,
      String setType,
      Short reps,
      String weightKg,
      Boolean perSide,
      Boolean completed) {
    return new SessionExportRow(
        sessionId,
        null,
        LocalDate.of(2026, 9, 10),
        null,
        "COMPLETED",
        null,
        null,
        null,
        null,
        null,
        UUID.randomUUID(),
        (short) 0,
        exerciseId,
        exerciseName,
        "STRENGTH",
        false,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        setId,
        (short) 0,
        setType,
        reps,
        null,
        weightKg == null ? null : new BigDecimal(weightKg),
        perSide,
        null,
        null,
        null,
        null,
        null,
        null,
        completed,
        null);
  }
}
