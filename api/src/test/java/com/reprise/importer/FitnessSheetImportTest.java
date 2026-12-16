package com.reprise.importer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.reprise.exception.InvalidRequestException;
import com.reprise.session.dto.response.SessionExportRow;

class FitnessSheetImportTest {
  private static final String FIXTURE = "/import/fitness-sheet.csv";
  private final CsvSessionParser parser = new CsvSessionParser(new ProfileDetector());

  @ParameterizedTest
  @ValueSource(strings = {"", "\uFEFF"})
  void should_detectTheFitnessSheet_when_utf8HasAnOptionalBom(String prefix) throws IOException {
    // When
    ParsedFile parsed = fixture(prefix);

    // Then
    assertThat(parsed.detected().dialect().name()).isEqualTo("FITNESS_SHEET");
    assertThat(parsed.detected().ignoredColumns()).containsExactly("Gün", "Efektif Ağırlık");
    assertThat(parsed.columns()).isEmpty();
    assertThat(parsed.rows().getFirst())
        .extracting(
            SessionExportRow::performedOn, SessionExportRow::place, SessionExportRow::exerciseName)
        .containsExactly(LocalDate.of(2025, 4, 9), "Salon", "Örnek Pres");
  }

  @Test
  void should_expandTheInclusiveSetRange_when_oneSourceRowDescribesSeveralSets()
      throws IOException {
    // When
    ParsedFile parsed = fixture("");

    // Then
    assertThat(parsed.rowLines()).containsExactly(2, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13);
    assertThat(parsed.rows().subList(0, 3))
        .extracting(SessionExportRow::setIndex)
        .containsExactly((short) 1, (short) 2, (short) 3);
    assertThat(parsed.rows().get(7).setIndex()).isEqualTo((short) 2);
    assertThat(parsed.rows().getLast().setIndex()).isEqualTo((short) 1);
  }

  private ParsedFile fixture(String prefix) throws IOException {
    try (var in = getClass().getResourceAsStream(FIXTURE)) {
      String csv = prefix + new String(in.readAllBytes(), StandardCharsets.UTF_8);
      return parser.parse(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)));
    }
  }

  @Test
  void should_keepSameDayWorkoutsSeparate_when_thePlaceDiffers() throws IOException {
    // When
    ParsedFile parsed = fixture("");
    var rows = parsed.rows();

    // Then
    assertThat(rows.stream().map(ImportGrouping::sessionKey).distinct()).hasSize(3);
    assertThat(firstAtLine(parsed, 4).orderIndex()).isZero(); // Ev starts its own session.
    assertThat(firstAtLine(parsed, 5).orderIndex()).isEqualTo((short) 1); // Back to Salon.
    assertThat(firstAtLine(parsed, 11).orderIndex()).isEqualTo((short) 7); // Press is a new entry.
  }

  private static SessionExportRow firstAtLine(ParsedFile parsed, int line) {
    return parsed.rows().get(parsed.rowLines().indexOf(line));
  }

  @ParameterizedTest
  @CsvSource({"5,600", "6,330", "8,40", "9,135", "10,240"})
  void should_readDurationInSeconds_when_theSheetUsesTurkishTimeUnits(int line, int seconds)
      throws IOException {
    // When
    SessionExportRow row = firstAtLine(fixture(""), line);

    // Then
    assertThat(row.setDurationSeconds()).isEqualTo(seconds);
    assertThat(row.reps()).isNull();
  }

  @Test
  void should_noticeTheLowerBoundOnce_when_aDurationRangeAppliesToSeveralSets() {
    // When
    ParsedFile parsed =
        parser.parse(
            """
        Tarih,Egzersiz,Tekrar / Süre,Set
        4/9/2025,Örnek Koşu,3-5 dk,1-2
        """);

    // Then
    assertThat(parsed.rows())
        .extracting(SessionExportRow::setDurationSeconds)
        .containsExactly(180, 180);
    assertThat(parsed.notices())
        .singleElement()
        .satisfies(
            notice -> {
              assertThat(notice.performedOn()).isEqualTo(LocalDate.of(2025, 4, 9));
              assertThat(notice.message())
                  .contains("Row 2", "3-5 dk", "180 seconds", "lower bound");
            });
  }

  @ParameterizedTest
  @ValueSource(strings = {"\u2013", "\u2014"})
  void should_readRangesLikeAHyphen_when_aSpreadsheetTurnedItIntoADash(String dash) {
    // Given: Sheets and LibreOffice autocorrect "1-2" and "3-5 dk" into dashes.
    String csv =
        """
        Tarih,Egzersiz,Tekrar / Süre,Set
        4/9/2025,Örnek Koşu,3%s5 dk,1%s2
        """
            .formatted(dash, dash);

    // When
    ParsedFile parsed = parser.parse(csv);

    // Then
    assertThat(parsed.problems()).isEmpty();
    assertThat(parsed.rows())
        .extracting(SessionExportRow::setIndex, SessionExportRow::setDurationSeconds)
        .containsExactly(tuple((short) 1, 180), tuple((short) 2, 180));
  }

  @Test
  void should_readTheRepQualifier_when_itIsCapitalised() {
    // When
    ParsedFile parsed =
        parser.parse(
            """
        Tarih,Egzersiz,Tekrar / Süre,Set
        4/9/2025,Örnek Pres,10/Her Kol,1
        """);

    // Then
    assertThat(parsed.problems()).isEmpty();
    assertThat(parsed.rows())
        .singleElement()
        .extracting(SessionExportRow::reps, SessionExportRow::exerciseNote)
        .containsExactly((short) 10, "Her Kol");
  }

  @Test
  void should_reportTheWeightAsUnreadable_when_aTurkishLocaleWroteADecimalComma() {
    // Given: a decimal comma, which the sheet's own format never uses.
    String csv =
        """
        Tarih,Egzersiz,Tekrar / Süre,Set,Ağırlık (kg)
        4/9/2025,Örnek Pres,10,1,"7,5"
        """;

    // When
    ParsedFile parsed = parser.parse(csv);

    // Then: a visible problem on that line, never a silently different weight such as 75.
    assertThat(parsed.problems())
        .singleElement()
        .satisfies(
            problem -> {
              assertThat(problem.line()).isEqualTo(2);
              assertThat(problem.message()).contains("weight", "7,5");
            });
    assertThat(parsed.rows()).extracting(SessionExportRow::weightKg).containsOnlyNulls();
  }

  @Test
  void should_keepRepQualifiersInTheJoinedExerciseNote_when_severalRowsDescribeOneExercise()
      throws IOException {
    // When
    ParsedFile parsed = fixture("");

    // Then
    var press = parsed.rows().subList(0, 3);
    assertThat(press)
        .extracting(SessionExportRow::reps)
        .containsExactly((short) 12, (short) 12, (short) 8);
    assertThat(press)
        .extracting(SessionExportRow::exerciseNote)
        .containsExactly("her kol · Yavaş, kontrollü · her taraf · Son set", null, null);
    assertThat(firstAtLine(parsed, 4).exerciseNote()).isEqualTo("her bacak");
    assertThat(firstAtLine(parsed, 11).exerciseNote()).isNull();
    assertThat(firstAtLine(parsed, 12).exerciseNote()).isEqualTo("Sadece not");
  }

  @ParameterizedTest
  @CsvSource(value = {"2,6,true", "3,12,", "4,,", "5,,"})
  void should_preserveLoadSemantics_when_theSheetUsesPerSideOrBodyweightNotation(
      int line, BigDecimal weight, Boolean perSide) throws IOException {
    // When
    SessionExportRow row = firstAtLine(fixture(""), line);

    // Then
    assertThat(row.weightKg()).isEqualTo(weight);
    assertThat(row.perSide()).isEqualTo(perSide);
  }

  @Test
  void should_keepCardioMeasures_when_theRowIsMarkedKardiyo() throws IOException {
    // When
    ParsedFile parsed = fixture("");

    // Then
    assertThat(firstAtLine(parsed, 5))
        .extracting(SessionExportRow::kind, SessionExportRow::distanceKm, SessionExportRow::rpm)
        .containsExactly("CARDIO", new BigDecimal("3.2"), (short) 80);
    assertThat(firstAtLine(parsed, 6).distanceKm()).isEqualByComparingTo("1");
    assertThat(firstAtLine(parsed, 8).kind()).isEqualTo("STRENGTH");
    assertThat(firstAtLine(parsed, 10).kind()).isEqualTo("STRENGTH");
    assertThat(firstAtLine(parsed, 12))
        .extracting(SessionExportRow::reps, SessionExportRow::distanceKm, SessionExportRow::rpm)
        .containsOnlyNulls();
    assertThat(parsed.problems()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"4-2", "1-101", "32768", "0", "unknown"})
  void should_reportTheSkippedSourceLine_when_theSetSpanCannotBeImported(String span) {
    // Given
    String csv =
        """
        Tarih,Egzersiz,Tekrar / Süre,Set
        4/9/2025,Örnek Koşu,3-5 dk,%s
        4/10/2025,Örnek Pres,10,1
        """
            .formatted(span);

    // When
    ParsedFile parsed = parser.parse(csv);

    // Then
    assertThat(parsed.rowLines()).containsExactly(3);
    assertThat(parsed.problems())
        .singleElement()
        .satisfies(
            problem -> {
              assertThat(problem.line()).isEqualTo(2);
              assertThat(problem.message()).contains("Set", "skipped");
            });
    assertThat(parsed.notices()).isEmpty();
  }

  @ParameterizedTest
  @CsvSource({"2/29/2025,Örnek Pres,Tarih", "-,Örnek Pres,Tarih", "4/9/2025,-,Egzersiz"})
  void should_skipUnplaceableRows_when_requiredSheetCellsAreInvalid(
      String date, String exercise, String problemColumn) {
    // Given
    String csv =
        """
        Tarih,Egzersiz,Tekrar / Süre
        %s,%s,12
        4/10/2025,Örnek Pres,10
        """
            .formatted(date, exercise);

    // When
    ParsedFile parsed = parser.parse(csv);

    // Then
    assertThat(parsed.rowLines()).containsExactly(3);
    assertThat(parsed.problems())
        .singleElement()
        .satisfies(
            problem -> {
              assertThat(problem.line()).isEqualTo(2);
              assertThat(problem.message()).contains(problemColumn, "skipped");
            });
  }

  @Test
  void should_refuseThePreview_when_setExpansionWouldMultiplyOversizedText() {
    // Given
    String csv =
        "Tarih,Egzersiz,Tekrar / Süre,Set\n4/9/2025," + "x".repeat(100_000) + ",12,1-100\n";

    // When / Then
    assertThatThrownBy(() -> parser.parse(csv))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("expanded fitness sheet");
  }
}
