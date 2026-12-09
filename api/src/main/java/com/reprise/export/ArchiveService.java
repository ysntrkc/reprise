package com.reprise.export;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.springframework.stereotype.Service;

import com.reprise.exercise.ExerciseArchiveReader;
import com.reprise.export.dto.response.ArchiveManifest;
import com.reprise.export.writer.ExportJson;
import com.reprise.export.writer.FlatJsonRenderer;
import com.reprise.export.writer.SessionJsonRenderer;
import com.reprise.measurement.BodyMeasurementService;
import com.reprise.place.PlaceArchiveReader;
import com.reprise.routine.RoutineArchiveReader;
import com.reprise.session.SessionReader;
import com.reprise.symptom.SymptomReader;
import com.reprise.user.UserProfileReader;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectWriter;

/** Builds an in-memory ZIP archive containing all personal data owned by the caller. */
@Service
class ArchiveService {

  static final List<String> ENTRY_NAMES =
      List.of(
          "manifest.json",
          "profile.json",
          "places.json",
          "routines.json",
          "exercises.json",
          "sessions.json",
          "measurements.json",
          "symptoms.json",
          "symptom-issues.json");

  private final UserProfileReader profiles;
  private final PlaceArchiveReader places;
  private final RoutineArchiveReader routines;
  private final ExerciseArchiveReader exercises;
  private final SessionReader sessions;
  private final BodyMeasurementService measurements;
  private final SymptomExportService symptomExport;
  private final SymptomReader symptomReader;
  private final SessionJsonRenderer sessionsJson;
  private final FlatJsonRenderer flatJson;
  private final Clock clock;
  private final ObjectWriter objectWriter;

  ArchiveService(
      UserProfileReader profiles,
      PlaceArchiveReader places,
      RoutineArchiveReader routines,
      ExerciseArchiveReader exercises,
      SessionReader sessions,
      BodyMeasurementService measurements,
      SymptomExportService symptomExport,
      SymptomReader symptomReader,
      SessionJsonRenderer sessionsJson,
      FlatJsonRenderer flatJson,
      Clock clock,
      ObjectMapper objectMapper) {
    this.profiles = profiles;
    this.places = places;
    this.routines = routines;
    this.exercises = exercises;
    this.sessions = sessions;
    this.measurements = measurements;
    this.symptomExport = symptomExport;
    this.symptomReader = symptomReader;
    this.sessionsJson = sessionsJson;
    this.flatJson = flatJson;
    this.clock = clock;
    this.objectWriter = ExportJson.alwaysIncludeWriter(objectMapper);
  }

  byte[] generate(UUID userId) {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
      writeJson(
          zip,
          "manifest.json",
          new ArchiveManifest(
              ArchiveManifest.CURRENT_SCHEMA_VERSION, clock.instant(), ENTRY_NAMES));
      writeJson(zip, "profile.json", profiles.profile(userId));
      writeJson(zip, "places.json", places.allLive(userId));
      writeJson(zip, "routines.json", routines.allLive(userId));
      writeJson(zip, "exercises.json", exercises.allLiveCustom(userId));
      writeHistory(zip, userId);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return bytes.toByteArray();
  }

  private void writeHistory(ZipOutputStream zip, UUID userId) throws IOException {
    writeEntry(
        zip,
        "sessions.json",
        out ->
            sessionsJson.write(sessions.exportRows(userId, null, null), ExportProfile.FULL, out));
    writeEntry(
        zip,
        "measurements.json",
        out -> flatJson.writeMeasurements(measurements.exportRows(userId, null, null), out));
    writeEntry(
        zip,
        "symptoms.json",
        out -> flatJson.writeSymptoms(symptomExport.rows(userId, null, null), out));
    writeJson(zip, "symptom-issues.json", symptomReader.exportIssues(userId));
  }

  private void writeJson(ZipOutputStream zip, String name, Object value) throws IOException {
    writeEntry(zip, name, out -> objectWriter.writeValue(out, value));
  }

  private void writeEntry(ZipOutputStream zip, String name, Consumer<OutputStream> writer)
      throws IOException {
    zip.putNextEntry(new ZipEntry(name));
    writer.accept(zip);
    zip.closeEntry();
  }
}
