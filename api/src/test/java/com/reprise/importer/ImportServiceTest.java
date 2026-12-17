package com.reprise.importer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.reprise.exercise.CustomExerciseCreator;
import com.reprise.exercise.ExerciseSuggester;
import com.reprise.exercise.ExerciseVisibility;
import com.reprise.exercise.dto.response.ExerciseSuggestion;
import com.reprise.export.ExportProfile;
import com.reprise.fixture.ExportRowBuilder;
import com.reprise.fixture.ExportRowFixture;
import com.reprise.importer.dto.response.ImportNotice;
import com.reprise.importer.dto.response.ImportPreviewResponse;
import com.reprise.importer.dto.response.UnresolvedName;
import com.reprise.place.PlaceLinkResolver;
import com.reprise.session.SessionImportWriter;
import com.reprise.session.dto.request.CreateSessionRequest;
import com.reprise.session.dto.response.SessionExportRow;

/** The preview's BR-03 notice: what it asks the writer, and what it says of the answer. */
class ImportServiceTest {

  private static final UUID USER = UUID.fromString("018f2c00-0000-7000-8000-0000000000aa");
  private static final UUID OLD_SESSION = UUID.fromString("018f2c00-0000-7000-8000-0000000000bb");
  private static final UUID FINE_SESSION = UUID.fromString("018f2c00-0000-7000-8000-0000000000cc");
  private static final LocalDate OLD_DAY = LocalDate.of(2026, 9, 20);
  private static final LocalDate FINE_DAY = LocalDate.of(2026, 9, 28);
  private static final String REFUSAL_NOTICE =
      "Completed more than 48 hours ago; this file would change its completion, so confirm will"
          + " be refused. Remove this session from the file or keep its original completed_at.";

  private JsonSessionParser jsonParser;
  private SessionImportWriter sessionImportWriter;
  private ExerciseSuggester suggester;
  private ImportService service;
  private ValidatorFactory validatorFactory;

  @BeforeEach
  void setUp() {
    jsonParser = mock(JsonSessionParser.class);
    sessionImportWriter = mock(SessionImportWriter.class);
    suggester = mock(ExerciseSuggester.class);
    ExerciseVisibility visibility = mock(ExerciseVisibility.class);
    given(visibility.visibleIds(any(), any())).willReturn(Set.of());
    validatorFactory = Validation.buildDefaultValidatorFactory();
    service =
        new ImportService(
            new CsvSessionParser(new ProfileDetector()),
            jsonParser,
            suggester,
            visibility,
            mock(ImportOwnershipGuard.class),
            sessionImportWriter,
            mock(CustomExerciseCreator.class),
            mock(PlaceLinkResolver.class),
            validatorFactory.getValidator(),
            Clock.fixed(Instant.parse("2026-09-01T10:00:00Z"), ZoneOffset.UTC));
  }

  @AfterEach
  void tearDown() {
    validatorFactory.close();
  }

  @Test
  void should_returnNoRows_when_genericHeadersDoNotMapToTheMinimum() {
    // Given
    byte[] csv =
        "Day, Lift, Kilos, Times\n2026-09-28,Bench,60,8\n".getBytes(StandardCharsets.UTF_8);

    // When
    ImportPreviewResponse preview = service.preview(USER, csv);

    // Then
    assertThat(preview.rows()).isEmpty();
  }

  @Test
  void should_addOneNoticeOnTheSessionsDay_when_theWriterSaysConfirmWouldBeRefused() {
    // Given: two sessions in the file, the writer refusing only the old one
    parsed(
        ExportRowFixture.sessionOnly(OLD_SESSION, OLD_DAY),
        ExportRowFixture.sessionOnly(FINE_SESSION, FINE_DAY));
    given(sessionImportWriter.replaceRefusals(eq(USER), any())).willReturn(Set.of(OLD_SESSION));

    // When
    ImportPreviewResponse preview = service.preview(USER, "{}".getBytes(StandardCharsets.UTF_8));

    // Then
    assertThat(preview.notices()).contains(new ImportNotice(OLD_DAY, REFUSAL_NOTICE));
    assertThat(preview.notices())
        .filteredOn(notice -> notice.message().equals(REFUSAL_NOTICE))
        .hasSize(1);
  }

  @Test
  void should_addNoRefusalNotice_when_theRefusedSessionHasNoDate() {
    // Given: a malformed date cell leaves performedOn null; the parse problem already reports it,
    // and confirm refuses the row for the missing date before BR-03 is ever asked
    parsed(ExportRowFixture.sessionOnly(OLD_SESSION, null));
    given(sessionImportWriter.replaceRefusals(eq(USER), any())).willReturn(Set.of(OLD_SESSION));

    // When
    ImportPreviewResponse preview = service.preview(USER, "{}".getBytes(StandardCharsets.UTF_8));

    // Then
    assertThat(preview.notices()).noneMatch(n -> n.message().equals(REFUSAL_NOTICE));
  }

  @Test
  void should_addNoRefusalNotice_when_theWriterRefusesNothing() {
    // Given
    parsed(ExportRowFixture.sessionOnly(FINE_SESSION, FINE_DAY));
    given(sessionImportWriter.replaceRefusals(eq(USER), any())).willReturn(Set.of());

    // When
    ImportPreviewResponse preview = service.preview(USER, "{}".getBytes(StandardCharsets.UTF_8));

    // Then
    assertThat(preview.notices()).noneMatch(n -> n.message().equals(REFUSAL_NOTICE));
  }

  @Test
  void should_askTheWriterAboutEachSessionOnce_whenASessionHasSeveralRows() {
    // Given: three rows, two of them one session
    parsed(
        ExportRowFixture.sessionOnly(OLD_SESSION, OLD_DAY),
        ExportRowFixture.sessionOnly(OLD_SESSION, OLD_DAY),
        ExportRowFixture.sessionOnly(FINE_SESSION, FINE_DAY));
    given(sessionImportWriter.replaceRefusals(eq(USER), any())).willReturn(Set.of());

    // When
    service.preview(USER, "{}".getBytes(StandardCharsets.UTF_8));

    // Then
    @SuppressWarnings("unchecked")
    ArgumentCaptor<List<CreateSessionRequest>> asked = ArgumentCaptor.forClass(List.class);
    org.mockito.Mockito.verify(sessionImportWriter).replaceRefusals(eq(USER), asked.capture());
    assertThat(asked.getValue())
        .extracting(CreateSessionRequest::id)
        .containsExactly(OLD_SESSION, FINE_SESSION);
  }

  @Test
  void should_offerAtMostFiveCatalogueSuggestions_when_aNameIsUnresolved() {
    // Given: a row naming an exercise the caller cannot reference by id
    parsed(ExportRowBuilder.row().performedOn(FINE_DAY).exerciseName("Seated Row").build());
    given(sessionImportWriter.replaceRefusals(eq(USER), any())).willReturn(Set.of());
    ExerciseSuggestion suggestion =
        new ExerciseSuggestion(UUID.randomUUID(), "Seated Cable Rows", new BigDecimal("0.7"));
    given(suggester.suggest(USER, "Seated Row", 5)).willReturn(List.of(suggestion));

    // When
    ImportPreviewResponse preview = service.preview(USER, "{}".getBytes(StandardCharsets.UTF_8));

    // Then: the catalogue does the matching; the import decides only how many to show
    assertThat(preview.unresolvedNames())
        .containsExactly(new UnresolvedName("Seated Row", List.of(suggestion)));
  }

  @Test
  void should_nameDayRowAndField_when_previewHasNegativeReps() {
    // Given
    SessionExportRow row =
        ExportRowBuilder.row()
            .performedOn(FINE_DAY)
            .exerciseName("Bench")
            .setIndex((short) 0)
            .reps((short) -1)
            .build();
    parsed(row);
    given(sessionImportWriter.replaceRefusals(eq(USER), any())).willReturn(Set.of());

    // When
    ImportPreviewResponse preview = service.preview(USER, "{}".getBytes(StandardCharsets.UTF_8));

    // Then
    assertThat(preview.problems())
        .singleElement()
        .satisfies(
            problem -> {
              assertThat(problem.line()).isEqualTo(1);
              assertThat(problem.message()).contains("2026-09-28", "exercises[0].sets[0].reps");
            });
    org.mockito.Mockito.verify(sessionImportWriter, org.mockito.Mockito.never())
        .upsert(any(), any());
  }

  @Test
  void should_nameDayRowAndField_when_previewHasAnOverPreciseWeight() {
    // Given
    SessionExportRow row =
        ExportRowBuilder.row()
            .performedOn(FINE_DAY)
            .exerciseName("Bench")
            .setIndex((short) 0)
            .weightKg(new BigDecimal("20.251"))
            .build();
    parsed(row);
    given(sessionImportWriter.replaceRefusals(eq(USER), any())).willReturn(Set.of());

    // When
    ImportPreviewResponse preview = service.preview(USER, "{}".getBytes(StandardCharsets.UTF_8));

    // Then
    assertThat(preview.problems())
        .singleElement()
        .satisfies(
            problem -> {
              assertThat(problem.line()).isEqualTo(1);
              assertThat(problem.message()).contains("2026-09-28", "exercises[0].sets[0].weightKg");
            });
    org.mockito.Mockito.verify(sessionImportWriter, org.mockito.Mockito.never())
        .upsert(any(), any());
  }

  @Test
  void should_reportNoProblem_when_everyBoundedNumberIsZeroOrAbsent() {
    // Given
    SessionExportRow row =
        ExportRowBuilder.row()
            .performedOn(FINE_DAY)
            .sessionDurationSeconds(0)
            .exerciseName("Bench")
            .targetSets((short) 0)
            .targetRestSeconds((short) 0)
            .setIndex((short) 0)
            .reps((short) 0)
            .rpm((short) 0)
            .restSeconds((short) 0)
            .setDurationSeconds(0)
            .build();
    parsed(row, ExportRowBuilder.row().performedOn(FINE_DAY.plusDays(1)).build());
    given(sessionImportWriter.replaceRefusals(eq(USER), any())).willReturn(Set.of());

    // When
    ImportPreviewResponse preview = service.preview(USER, "{}".getBytes(StandardCharsets.UTF_8));

    // Then
    assertThat(preview.problems()).isEmpty();
  }

  @Test
  void should_pointEachViolationAtItsContributingRow_when_sessionsInterleave() {
    // Given: day A rows at lines 10 and 30, day B at line 20; A's duration is bad on its first row,
    // A's second exercise target on line 30, B's set on line 20
    LocalDate dayA = LocalDate.of(2026, 9, 1);
    LocalDate dayB = LocalDate.of(2026, 9, 2);
    SessionExportRow a1 =
        ExportRowBuilder.row()
            .performedOn(dayA)
            .sessionDurationSeconds(-5)
            .exerciseName("Bench")
            .orderIndex((short) 0)
            .setIndex((short) 0)
            .reps((short) 5)
            .build();
    SessionExportRow b1 =
        ExportRowBuilder.row()
            .performedOn(dayB)
            .exerciseName("Row")
            .orderIndex((short) 0)
            .setIndex((short) 0)
            .rpm((short) -2)
            .build();
    SessionExportRow a2 =
        ExportRowBuilder.row()
            .performedOn(dayA)
            .sessionDurationSeconds(-5)
            .exerciseName("Squat")
            .orderIndex((short) 1)
            .targetRestSeconds((short) -1)
            .setIndex((short) 0)
            .reps((short) 5)
            .build();
    parsed(List.of(10, 20, 30), a1, b1, a2);
    given(sessionImportWriter.replaceRefusals(eq(USER), any())).willReturn(Set.of());

    // When
    ImportPreviewResponse preview = service.preview(USER, "{}".getBytes(StandardCharsets.UTF_8));

    // Then
    assertThat(preview.problems()).extracting(p -> p.line()).containsExactlyInAnyOrder(10, 30, 20);
    assertThat(preview.problems())
        .filteredOn(p -> p.line() == 10)
        .singleElement()
        .satisfies(p -> assertThat(p.message()).contains("2026-09-01", "durationSeconds"));
    assertThat(preview.problems())
        .filteredOn(p -> p.line() == 30)
        .singleElement()
        .satisfies(p -> assertThat(p.message()).contains("exercises[1].targetRestSeconds"));
    assertThat(preview.problems())
        .filteredOn(p -> p.line() == 20)
        .singleElement()
        .satisfies(p -> assertThat(p.message()).contains("2026-09-02", "exercises[0].sets[0].rpm"));
  }

  @Test
  void should_notMisattributeExerciseTen_when_exerciseOneHasARowToo() {
    // Given: eleven exercises on lines 1..11; only exercise index 10 has a bad target
    SessionExportRow[] rows = new SessionExportRow[11];
    for (int i = 0; i < rows.length; i++) {
      rows[i] =
          ExportRowBuilder.row()
              .performedOn(FINE_DAY)
              .exerciseName("E" + i)
              .orderIndex((short) i)
              .targetRestSeconds(i == 10 ? (short) -1 : null)
              .build();
    }
    parsed(rows);
    given(sessionImportWriter.replaceRefusals(eq(USER), any())).willReturn(Set.of());

    // When
    ImportPreviewResponse preview = service.preview(USER, "{}".getBytes(StandardCharsets.UTF_8));

    // Then: line 11, not exercise 1's line 2
    assertThat(preview.problems())
        .singleElement()
        .satisfies(
            p -> {
              assertThat(p.line()).isEqualTo(11);
              assertThat(p.message()).contains("exercises[10].targetRestSeconds");
            });
  }

  private void parsed(SessionExportRow... rows) {
    parsed(java.util.stream.IntStream.rangeClosed(1, rows.length).boxed().toList(), rows);
  }

  private void parsed(List<Integer> lines, SessionExportRow... rows) {
    given(jsonParser.parse(any(java.io.InputStream.class)))
        .willReturn(
            new ParsedFile(
                new DetectedProfile(ExportProfile.FULL, false, List.of(), List.of()),
                List.of(rows),
                List.of(),
                lines));
  }
}
