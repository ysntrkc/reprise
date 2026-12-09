package com.reprise.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.reprise.exercise.ExerciseArchiveReader;
import com.reprise.export.writer.FlatJsonRenderer;
import com.reprise.export.writer.SessionJsonRenderer;
import com.reprise.measurement.BodyMeasurementService;
import com.reprise.place.PlaceArchiveReader;
import com.reprise.routine.RoutineArchiveReader;
import com.reprise.routine.dto.response.RoutineDetailResponse;
import com.reprise.security.crypto.FieldDecryptionException;
import com.reprise.session.SessionReader;
import com.reprise.session.dto.response.SessionExportRow;
import com.reprise.symptom.SymptomExportIssue;
import com.reprise.symptom.SymptomReader;
import com.reprise.user.Role;
import com.reprise.user.UnitSystem;
import com.reprise.user.UserProfileReader;
import com.reprise.user.dto.response.UserResponse;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(MockitoExtension.class)
class ArchiveServiceTest {

  private static final UUID USER_ID = UUID.fromString("018f2c00-0000-7000-8000-0000000000aa");
  private static final Instant NOW = Instant.parse("2026-09-27T10:00:00Z");

  @Mock private UserProfileReader userProfileReader;
  @Mock private PlaceArchiveReader placeArchiveReader;
  @Mock private RoutineArchiveReader routineArchiveReader;
  @Mock private ExerciseArchiveReader exerciseArchiveReader;
  @Mock private SessionReader sessionReader;
  @Mock private BodyMeasurementService bodyMeasurementService;
  @Mock private SymptomExportService symptomExportService;
  @Mock private SymptomReader symptomReader;

  private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
  private final ObjectMapper objectMapper =
      JsonMapper.builder()
          .changeDefaultPropertyInclusion(
              inclusion ->
                  inclusion
                      .withValueInclusion(JsonInclude.Include.NON_NULL)
                      .withContentInclusion(JsonInclude.Include.NON_NULL))
          .build();

  private SessionJsonRenderer sessionJsonRenderer;
  private FlatJsonRenderer flatJsonRenderer;
  private ArchiveService archiveService;

  @BeforeEach
  void setUp() {
    sessionJsonRenderer = spy(new SessionJsonRenderer(clock, objectMapper));
    flatJsonRenderer = spy(new FlatJsonRenderer(clock, objectMapper));

    archiveService =
        new ArchiveService(
            userProfileReader,
            placeArchiveReader,
            routineArchiveReader,
            exerciseArchiveReader,
            sessionReader,
            bodyMeasurementService,
            symptomExportService,
            symptomReader,
            sessionJsonRenderer,
            flatJsonRenderer,
            clock,
            objectMapper);
  }

  @Test
  void should_includePerSetRoutineTargetsInArchive() throws IOException {
    var reader =
        objectMapper.rebuild().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    RoutineDetailResponse routine =
        reader.readValue(
            """
        {"id":"018f2c00-0000-7000-8000-000000000001","name":"Pyramid","version":0,"archived":false,
         "exercises":[{"customName":"Press","kind":"STRENGTH","bodyweight":false,"orderIndex":0,"targetSets":3,
         "targetSetReps":["12","10","8"],"targetSetWeightsKg":[60,null,80]}]}
        """,
            RoutineDetailResponse.class);
    when(routineArchiveReader.allLive(USER_ID)).thenReturn(List.of(routine));
    var entries = readZip(archiveService.generate(USER_ID));
    JsonNode saved =
        objectMapper.readTree(entries.get("routines.json")).get(0).get("exercises").get(0);
    assertThat(saved.path("targetSetReps"))
        .isEqualTo(objectMapper.readTree("[\"12\",\"10\",\"8\"]"));
    assertThat(saved.path("targetSetWeightsKg").size()).isEqualTo(3);
    assertThat(saved.path("targetSetWeightsKg").get(1).isNull()).isTrue();
  }

  @Test
  void should_includeFrozenSessionPlanInSessionsJson() throws IOException {
    SessionExportRow row =
        objectMapper.readValue(
            """
            {"sessionId":"018f2c00-0000-7000-8000-000000000001",
             "sessionExerciseId":"018f2c00-0000-7000-8000-000000000002",
             "performedOn":"2026-10-17","kind":"STRENGTH",
             "targetSetReps":["12","10","AMRAP"]}
            """,
            SessionExportRow.class);
    when(sessionReader.exportRows(USER_ID, null, null)).thenReturn(List.of(row));

    var entries = readZip(archiveService.generate(USER_ID));
    JsonNode exercise =
        objectMapper
            .readTree(entries.get("sessions.json"))
            .path("sessions")
            .get(0)
            .path("exercises")
            .get(0);

    assertThat(objectMapper.treeToValue(exercise.path("targetSetReps"), String[].class))
        .containsExactly("12", "10", "AMRAP");
  }

  @Test
  void should_includeEveryEntry_when_accountHasNoHistory() throws IOException {
    // Given
    UserResponse profile =
        new UserResponse(
            USER_ID,
            "user@example.com",
            "Test User",
            "en",
            UnitSystem.METRIC,
            "UTC",
            Role.USER,
            Instant.parse("2026-09-01T00:00:00Z"),
            null);
    when(userProfileReader.profile(USER_ID)).thenReturn(profile);
    when(placeArchiveReader.allLive(USER_ID)).thenReturn(List.of());
    when(routineArchiveReader.allLive(USER_ID)).thenReturn(List.of());
    when(exerciseArchiveReader.allLiveCustom(USER_ID)).thenReturn(List.of());
    when(sessionReader.exportRows(USER_ID, null, null)).thenReturn(List.of());
    when(bodyMeasurementService.exportRows(USER_ID, null, null)).thenReturn(List.of());
    when(symptomExportService.rows(USER_ID, null, null)).thenReturn(List.of());

    // When
    byte[] zip = archiveService.generate(USER_ID);

    // Then
    assertThat(zipEntries(zip))
        .containsExactly(
            "manifest.json",
            "profile.json",
            "places.json",
            "routines.json",
            "exercises.json",
            "sessions.json",
            "measurements.json",
            "symptoms.json",
            "symptom-issues.json");

    verify(userProfileReader).profile(USER_ID);
    verify(placeArchiveReader).allLive(USER_ID);
    verify(routineArchiveReader).allLive(USER_ID);
    verify(exerciseArchiveReader).allLiveCustom(USER_ID);
    verify(sessionReader).exportRows(USER_ID, null, null);
    verify(bodyMeasurementService).exportRows(USER_ID, null, null);
    verify(symptomExportService).rows(USER_ID, null, null);
    verify(symptomReader).exportIssues(USER_ID);

    verify(sessionJsonRenderer).write(anyList(), eq(ExportProfile.FULL), any(OutputStream.class));
    verify(flatJsonRenderer).writeMeasurements(anyList(), any(OutputStream.class));
    verify(flatJsonRenderer).writeSymptoms(anyList(), any(OutputStream.class));

    Map<String, byte[]> entries = readZip(zip);

    JsonNode manifestNode = objectMapper.readTree(entries.get("manifest.json"));
    assertThat(manifestNode.get("schemaVersion").asInt()).isEqualTo(1);
    assertThat(manifestNode.get("exportedAt").asText()).isEqualTo("2026-09-27T10:00:00Z");
    assertThat(manifestNode.get("files"))
        .extracting(JsonNode::asText)
        .containsExactly(
            "manifest.json",
            "profile.json",
            "places.json",
            "routines.json",
            "exercises.json",
            "sessions.json",
            "measurements.json",
            "symptoms.json",
            "symptom-issues.json");

    JsonNode profileNode = objectMapper.readTree(entries.get("profile.json"));
    assertThat(profileNode.get("id").asText()).isEqualTo(USER_ID.toString());
    assertThat(profileNode.get("email").asText()).isEqualTo("user@example.com");
    assertThat(profileNode.get("displayName").asText()).isEqualTo("Test User");
    assertThat(profileNode.get("locale").asText()).isEqualTo("en");
    assertThat(profileNode.get("unitSystem").asText()).isEqualTo("METRIC");
    assertThat(profileNode.get("timezone").asText()).isEqualTo("UTC");
    assertThat(profileNode.get("role").asText()).isEqualTo("USER");

    JsonNode placesNode = objectMapper.readTree(entries.get("places.json"));
    assertThat(placesNode.isArray()).isTrue();
    assertThat(placesNode.isEmpty()).isTrue();

    JsonNode routinesNode = objectMapper.readTree(entries.get("routines.json"));
    assertThat(routinesNode.isArray()).isTrue();
    assertThat(routinesNode.isEmpty()).isTrue();

    JsonNode exercisesNode = objectMapper.readTree(entries.get("exercises.json"));
    assertThat(exercisesNode.isArray()).isTrue();
    assertThat(exercisesNode.isEmpty()).isTrue();

    JsonNode sessionsNode = objectMapper.readTree(entries.get("sessions.json"));
    assertThat(sessionsNode.get("schemaVersion").asInt()).isEqualTo(1);
    assertThat(sessionsNode.get("profile").asText()).isEqualTo("FULL");
    assertThat(sessionsNode.get("sessions").isArray()).isTrue();

    JsonNode measurementsNode = objectMapper.readTree(entries.get("measurements.json"));
    assertThat(measurementsNode.get("schemaVersion").asInt()).isEqualTo(1);
    assertThat(measurementsNode.get("measurements").isArray()).isTrue();

    JsonNode symptomsNode = objectMapper.readTree(entries.get("symptoms.json"));
    assertThat(symptomsNode.get("schemaVersion").asInt()).isEqualTo(1);
    assertThat(symptomsNode.get("symptoms").isArray()).isTrue();

    JsonNode issuesNode = objectMapper.readTree(entries.get("symptom-issues.json"));
    assertThat(issuesNode.isArray()).isTrue();
    assertThat(issuesNode.isEmpty()).isTrue();
  }

  @Test
  void should_includeIssueWithoutEntries_when_archivingSymptoms() throws IOException {
    // Given one issue with no symptom entries.
    UUID issueId = UUID.fromString("018f2c00-0000-7000-8000-0000000000bb");
    when(symptomReader.exportIssues(USER_ID))
        .thenReturn(
            List.of(
                new SymptomExportIssue(
                    issueId, "Knee pain", "KNEE_LEFT", LocalDate.of(2026, 9, 1), null)));

    // When the account is archived.
    Map<String, byte[]> entries = readZip(archiveService.generate(USER_ID));

    // Then the issue is present in its dedicated array even without an entry.
    JsonNode issues = objectMapper.readTree(entries.get("symptom-issues.json"));
    assertThat(issues.isArray()).isTrue();
    assertThat(issues.size()).isOne();
    assertThat(issues.get(0).get("id").asText()).isEqualTo(issueId.toString());
    assertThat(issues.get(0).get("title").asText()).isEqualTo("Knee pain");
  }

  @Test
  void should_propagateDecryptionFailure_when_issueReadFailsLate() {
    // Given a decryption failure while reading issues after earlier entries were written.
    when(symptomReader.exportIssues(USER_ID)).thenThrow(new FieldDecryptionException());

    // When / Then no archive bytes are returned.
    assertThatThrownBy(() -> archiveService.generate(USER_ID))
        .isInstanceOf(FieldDecryptionException.class);
  }

  @Test
  void should_propagateDecryptionFailure_when_symptomsFailLate() {
    // Given
    UserResponse profile =
        new UserResponse(
            USER_ID,
            "user@example.com",
            "Test User",
            "en",
            UnitSystem.METRIC,
            "UTC",
            Role.USER,
            Instant.parse("2026-09-01T00:00:00Z"),
            null);
    when(userProfileReader.profile(USER_ID)).thenReturn(profile);
    when(placeArchiveReader.allLive(USER_ID)).thenReturn(List.of());
    when(routineArchiveReader.allLive(USER_ID)).thenReturn(List.of());
    when(exerciseArchiveReader.allLiveCustom(USER_ID)).thenReturn(List.of());
    when(sessionReader.exportRows(USER_ID, null, null)).thenReturn(List.of());
    when(bodyMeasurementService.exportRows(USER_ID, null, null)).thenReturn(List.of());
    when(symptomExportService.rows(USER_ID, null, null)).thenReturn(List.of());

    doThrow(new FieldDecryptionException())
        .when(flatJsonRenderer)
        .writeSymptoms(anyList(), any(OutputStream.class));

    // When / Then
    assertThatThrownBy(() -> archiveService.generate(USER_ID))
        .isInstanceOf(FieldDecryptionException.class);

    verify(sessionJsonRenderer).write(anyList(), eq(ExportProfile.FULL), any(OutputStream.class));
    verify(flatJsonRenderer).writeMeasurements(anyList(), any(OutputStream.class));
    verify(flatJsonRenderer).writeSymptoms(anyList(), any(OutputStream.class));
  }

  private static List<String> zipEntries(byte[] zipBytes) throws IOException {
    List<String> names = new ArrayList<>();
    try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
      ZipEntry entry;
      while ((entry = zis.getNextEntry()) != null) {
        names.add(entry.getName());
        zis.closeEntry();
      }
    }
    return names;
  }

  private static Map<String, byte[]> readZip(byte[] zipBytes) throws IOException {
    Map<String, byte[]> entries = new LinkedHashMap<>();
    try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
      ZipEntry entry;
      while ((entry = zis.getNextEntry()) != null) {
        entries.put(entry.getName(), zis.readAllBytes());
        zis.closeEntry();
      }
    }
    return entries;
  }
}
