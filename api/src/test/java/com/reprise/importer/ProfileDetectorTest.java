package com.reprise.importer;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.reprise.export.ExportColumn;
import com.reprise.export.ExportProfile;

class ProfileDetectorTest {

  private final ProfileDetector detector = new ProfileDetector();

  @ParameterizedTest
  @ValueSource(strings = {"performed_on", "exercise_name", "reps"})
  void should_needMapping_when_aRequiredHeaderIsAbsent(String missing) {
    // Given: a generic file missing one of the minimum fields.
    List<String> header = new ArrayList<>(List.of("performed_on", "exercise_name", "reps"));
    header.remove(missing);

    // When / Then
    assertThat(detector.detect(header).needsColumnMap()).isTrue();
  }

  @ParameterizedTest
  @ValueSource(strings = {"reps", "weight_kg", "set_duration_seconds", "distance_km"})
  void should_notNeedMapping_when_aliasesSupplyAnyOneMeasure(String measure) {
    // Given / When
    DetectedProfile detected = detector.detect(List.of("Date", "Exercise", measure));

    // Then
    assertThat(detected.needsColumnMap()).isFalse();
  }

  @Test
  void should_ignoreTheOverride_when_theHeaderIdentifiesAnotherProfile() {
    // Given: an invalid JSON part, which is only interpreted for generic foreign CSVs.
    byte[] invalid = "not JSON".getBytes(StandardCharsets.UTF_8);

    // When / Then
    for (List<String> header :
        List.of(
            headersOf(ExportProfile.FULL),
            headersOf(ExportProfile.SUMMARY),
            List.of("workout_name", "exercise_name", "set_order"),
            List.of("exercise_title", "set_type", "start_time"))) {
      assertThat(detector.detect(header, invalid)).isEqualTo(detector.detect(header));
    }
  }

  @Test
  void should_detectFull_when_theHeaderIsExactlyTheFullColumnSet() {
    // Given
    List<String> header = headersOf(ExportProfile.FULL);

    // When
    DetectedProfile detected = detector.detect(header);

    // Then
    assertThat(detected.profile()).isEqualTo(ExportProfile.FULL);
    assertThat(detected.foreign()).isFalse();
    assertThat(detected.ignoredColumns()).isEmpty();
    assertThat(detected.mappedColumns()).isEqualTo(header);
  }

  @Test
  void should_detectSummary_when_theHeaderIsExactlyTheSummaryColumnSet() {
    // Given
    List<String> header = headersOf(ExportProfile.SUMMARY);

    // When
    DetectedProfile detected = detector.detect(header);

    // Then
    assertThat(detected.profile()).isEqualTo(ExportProfile.SUMMARY);
    assertThat(detected.foreign()).isFalse();
  }

  @Test
  void should_stillRecogniseOurOwnFile_when_itsColumnsAreReordered() {
    // Given: the same set of columns, written in another order. The reader maps by header name,
    // never by position, so a reordered file of ours is still ours.
    List<String> header = new ArrayList<>(headersOf(ExportProfile.SUMMARY));
    Collections.reverse(header);

    // When
    DetectedProfile detected = detector.detect(header);

    // Then
    assertThat(detected.profile()).isEqualTo(ExportProfile.SUMMARY);
    assertThat(detected.foreign()).isFalse();
  }

  @Test
  void should_treatAnAlmostFullHeaderAsForeign_ratherThanGuess() {
    // Given: FULL minus its last column. Guessing here would mean writing rows with a silently
    // missing field, which is exactly the kind of loss the round trip exists to catch.
    List<String> full = headersOf(ExportProfile.FULL);
    List<String> header = full.subList(0, full.size() - 1);

    // When
    DetectedProfile detected = detector.detect(header);

    // Then
    assertThat(detected.foreign()).isTrue();
    assertThat(detected.profile()).isEqualTo(ExportProfile.SUMMARY);
  }

  @Test
  void should_treatAHeaderWithOneExtraColumnAsForeign() {
    // Given: everything SUMMARY has, plus a column we do not know
    List<String> header = new ArrayList<>(headersOf(ExportProfile.SUMMARY));
    header.add("mood");

    // When
    DetectedProfile detected = detector.detect(header);

    // Then
    assertThat(detected.foreign()).isTrue();
    assertThat(detected.ignoredColumns()).containsExactly("mood");
  }

  @Test
  void should_ignoreOurOwnIdColumns_when_theFileIsForeign() {
    // Given: a FULL file with one column added. It is foreign by the exact-set rule, yet it still
    // spells every id column we know -- and the spec (design 2.4) gives id-driven upsert to FULL
    // alone: anything else is name matching, every row a new record. A mapped session_id here
    // would let a file the preview called foreign replace live sessions by id.
    List<String> header = new ArrayList<>(headersOf(ExportProfile.FULL));
    header.add("mood");

    // When
    DetectedProfile detected = detector.detect(header);

    // Then
    assertThat(detected.foreign()).isTrue();
    assertThat(detected.mappedColumns())
        .doesNotContain("session_id", "session_exercise_id", "set_id", "exercise_id", "routine_id");
    assertThat(detected.ignoredColumns())
        .contains(
            "session_id", "session_exercise_id", "set_id", "exercise_id", "routine_id", "mood");
    // And: what is not an id is still understood, so the file still imports as new records
    assertThat(detected.mappedColumns()).contains("performed_on", "exercise_name", "weight_kg");
  }

  @Test
  void should_reportMappedAndIgnoredColumns_when_theFileIsForeign() {
    // Given: a plausible export from another application
    List<String> header = List.of("Date", "Exercise", "Reps", "Weight", "Notes", "Workout Name");

    // When
    DetectedProfile detected = detector.detect(header);

    // Then: the preview has to be able to say what it understood and what it threw away
    assertThat(detected.foreign()).isTrue();
    assertThat(detected.mappedColumns()).contains("Date", "Exercise", "Reps", "Weight", "Notes");
    assertThat(detected.ignoredColumns()).containsExactly("Workout Name");
  }

  @Test
  void should_ignoreCaseAndSurroundingSpace_inAForeignHeader() {
    // Given
    List<String> header = List.of(" date ", "EXERCISE", "reps");

    // When
    DetectedProfile detected = detector.detect(header);

    // Then: reported back in the file's own spelling, so the preview can quote it
    assertThat(detected.mappedColumns()).containsExactly(" date ", "EXERCISE", "reps");
  }

  @Test
  void should_ignoreAnAmbiguousName_ratherThanPickOneOfTheThreeItCouldMean() {
    // Given: three duration columns exist and "duration" names none of them
    List<String> header = List.of("date", "duration");

    // When
    DetectedProfile detected = detector.detect(header);

    // Then
    assertThat(detected.mappedColumns()).containsExactly("date");
    assertThat(detected.ignoredColumns()).containsExactly("duration");
  }

  @Test
  void should_reportEverythingIgnored_when_nothingIsRecognised() {
    // Given
    List<String> header = List.of("alpha", "beta");

    // When
    DetectedProfile detected = detector.detect(header);

    // Then
    assertThat(detected.foreign()).isTrue();
    assertThat(detected.mappedColumns()).isEmpty();
    assertThat(detected.ignoredColumns()).containsExactly("alpha", "beta");
  }

  @Test
  void should_mapOnlyTheFirstHeader_when_twoAliasesNameTheSameColumn() {
    // Given: both headers are aliases of performed_on
    List<String> header = List.of("Date", "Exercise", "Reps", "Workout Date");

    // When
    DetectedProfile detected = detector.detect(header);

    // Then: the later one is reported ignored, so the picker never shows a map it would refuse
    assertThat(detected.columnMap())
        .containsEntry("Date", ExportColumn.PERFORMED_ON.header())
        .doesNotContainKey("Workout Date");
    assertThat(detected.ignoredColumns()).containsExactly("Workout Date");
  }

  @Test
  void should_nameTheColumnAMappedForeignHeaderMeans() {
    // Given/When/Then: the preview and the writer both need the canonical name, not just the fact
    // that the header was understood
    DetectedProfile detected =
        detector.detect(List.of("Date", " WEIGHT ", "set number", "reps", "mood"));
    assertThat(detected.columnMap())
        .containsEntry("Date", ExportColumn.PERFORMED_ON.header())
        .containsEntry(" WEIGHT ", ExportColumn.WEIGHT_KG.header())
        .containsEntry("set number", ExportColumn.SET_INDEX.header())
        .containsEntry("reps", ExportColumn.REPS.header())
        .doesNotContainKey("mood");
  }

  @Test
  void should_detectStrong_when_theHeaderCarriesItsSignature() {
    // Given
    List<String> header =
        List.of(
            "Date",
            "Workout Name",
            "Duration",
            "Exercise Name",
            "Set Order",
            "Weight",
            "Reps",
            "Distance",
            "Seconds",
            "Notes",
            "Workout Notes",
            "RPE");

    // When
    DetectedProfile detected = detector.detect(header);

    // Then: its own columns are read by the dialect, and only the workout's title is left over
    assertThat(detected.dialect()).isEqualTo(Dialect.STRONG);
    assertThat(detected.foreign()).isTrue();
    assertThat(detected.ignoredColumns()).containsExactly("Workout Name");
    assertThat(detected.mappedColumns()).contains("Date", "Set Order", "Workout Notes", "RPE");
  }

  @Test
  void should_detectHevy_whicheverUnitItsHeaderCarries() {
    // Given
    List<String> kg =
        List.of(
            "title",
            "start_time",
            "end_time",
            "description",
            "exercise_title",
            "superset_id",
            "exercise_notes",
            "set_index",
            "set_type",
            "weight_kg",
            "reps",
            "distance_km",
            "duration_seconds",
            "rpe");
    List<String> lbs =
        kg.stream()
            .map(c -> c.replace("weight_kg", "weight_lbs").replace("_km", "_miles"))
            .toList();

    // When / Then
    for (List<String> header : List.of(kg, lbs)) {
      DetectedProfile detected = detector.detect(header);
      assertThat(detected.dialect()).isEqualTo(Dialect.HEVY);
      assertThat(detected.ignoredColumns()).containsExactly("title", "superset_id");
      assertThat(detected.mappedColumns()).contains("start_time", "set_type", header.get(9));
    }
  }

  @Test
  void should_keepTheGenericPath_when_aFileSharesOnlyAColumnWithAnAppSignature() {
    // Given: foreign-sessions.csv names a "Workout Name" column, as Strong does, but has neither
    // "Exercise Name" nor "Set Order"
    List<String> header =
        List.of("Date", "Exercise", "Set", "Reps", "Weight", "Notes", "Workout Name");

    // When
    DetectedProfile detected = detector.detect(header);

    // Then: read exactly as before, through the global aliases
    assertThat(detected.dialect()).isEqualTo(Dialect.GENERIC);
    assertThat(detected.mappedColumns())
        .containsExactly("Date", "Exercise", "Set", "Reps", "Weight", "Notes");
    assertThat(detected.ignoredColumns()).containsExactly("Workout Name");
  }

  @Test
  void should_leaveOurOwnFilesGeneric() {
    // When / Then: FULL spells exercise_name and set_type, which a dialect signature also uses
    assertThat(detector.detect(headersOf(ExportProfile.FULL)).dialect()).isEqualTo(Dialect.GENERIC);
  }

  private static List<String> headersOf(ExportProfile profile) {
    return profile.columns().stream().map(ExportColumn::header).toList();
  }
}
