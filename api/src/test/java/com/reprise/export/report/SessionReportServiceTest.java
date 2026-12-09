package com.reprise.export.report;

import static com.reprise.analytics.MetricType.TOP_SET_WEIGHT;
import static com.reprise.fixture.ExportRowFixture.loggedSet;
import static com.reprise.fixture.ExportRowFixture.sessionOnly;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.reprise.analytics.ProgressionService;
import com.reprise.analytics.dto.response.ProgressionPoint;
import com.reprise.analytics.dto.response.ProgressionResponse;
import com.reprise.analytics.metric.TotalVolumeMetric;
import com.reprise.exercise.ExerciseVisibility;
import com.reprise.export.report.SessionReportModel.ExerciseTable;
import com.reprise.export.report.SessionReportModel.Header;
import com.reprise.export.report.SessionReportModel.VolumeSummary;
import com.reprise.export.report.SessionReportModel.WeekCount;
import com.reprise.session.SessionReader;
import com.reprise.session.dto.response.SessionExportRow;
import com.reprise.session.dto.response.SetEntry;

@ExtendWith(MockitoExtension.class)
class SessionReportServiceTest {

  private static final UUID USER = uuid(1);
  private static final LocalDate FROM = LocalDate.of(2026, 6, 1);
  private static final LocalDate TO = LocalDate.of(2026, 6, 30);
  private static final Instant GENERATED_AT = Instant.parse("2026-06-15T10:00:00Z");

  @Mock private SessionReader sessions;
  @Mock private ProgressionService progression;
  @Mock private ExerciseVisibility visibility;

  private final TotalVolumeMetric volumeMetric = new TotalVolumeMetric();
  private SessionReportService service;

  @BeforeEach
  void setUp() {
    // By default the catalogue still admits every exercise the rows name. Only the tombstone test
    // below says otherwise, and it overrides this for its own two ids.
    lenient()
        .when(visibility.visibleIds(eq(USER), anyCollection()))
        .thenAnswer(invocation -> Set.copyOf(invocation.getArgument(1)));
    service =
        new SessionReportService(
            sessions,
            progression,
            visibility,
            volumeMetric,
            Clock.fixed(GENERATED_AT, ZoneOffset.UTC));
  }

  @Test
  void should_sumVolumeThroughTotalVolumeMetric_ratherThanRecomputingIt() {
    // Given: a per-side set, the one case where the two ways of counting differ
    SetEntry perSide = set(uuid(10), uuid(20), (short) 10, "40.0", true);
    SetEntry withoutReps = set(uuid(11), uuid(20), null, "100.0", false);
    SetEntry ordinary = set(uuid(11), uuid(20), (short) 5, "10.0", false);
    given(List.of(), List.of(perSide, withoutReps, ordinary));

    // When
    SessionReportModel model = service.report(USER, "lifter@example.com", FROM, TO);

    // Then
    BigDecimal expected =
        volumeMetric
            .valueFor(List.of(perSide))
            .orElseThrow()
            .add(volumeMetric.valueFor(List.of(withoutReps, ordinary)).orElseThrow());
    assertThat(model.volume().totalKg()).isEqualByComparingTo(expected);
    assertThat(model.volume().sessionsCounted()).isEqualTo(2);
  }

  @Test
  void should_excludeAnExerciseWithOneSession() {
    // Given
    UUID included = uuid(30);
    UUID triedOnce = uuid(31);
    List<SessionExportRow> rows = new ArrayList<>();
    rows.addAll(rowsFor(included, "Bench Press", 2, 100));
    rows.add(row(uuid(200), triedOnce, "Tried Once", 0));
    rows.add(row(uuid(200), triedOnce, "Tried Once", 1));
    given(rows, List.of());
    givenProgression(included);

    // When
    SessionReportModel model = service.report(USER, "lifter@example.com", FROM, TO);

    // Then: the table name is the row's, not ProgressionResponse's deliberately different name
    assertThat(model.exercises()).extracting(ExerciseTable::name).containsExactly("Bench Press");
    ExerciseTable table = model.exercises().getFirst();
    assertThat(table.sessions()).isEqualTo(2);
    assertThat(table.metric()).isEqualTo(TOP_SET_WEIGHT);
    assertThat(table.unit()).isEqualTo("kg");
    assertThat(table.points()).hasSize(1);
  }

  @Test
  void should_capAtTwentyExercisesAndSayThatItDid() {
    // Given: twenty-five qualifying exercises
    List<SessionExportRow> rows = new ArrayList<>();
    for (int index = 0; index < 25; index++) {
      UUID exerciseId = uuid(300 + index);
      rows.addAll(rowsFor(exerciseId, "Exercise %02d".formatted(index), 2, 1_000 + index * 10));
      if (index < 20) {
        givenProgression(exerciseId);
      }
    }
    given(rows, List.of());

    // When
    SessionReportModel model = service.report(USER, "lifter@example.com", FROM, TO);

    // Then
    assertThat(model.exercises()).hasSize(20);
    assertThat(model.header().truncatedFrom()).isEqualTo(25);
  }

  @Test
  void should_leaveTruncatedFromNull_when_nothingWasCut() {
    // Given
    UUID exerciseId = uuid(40);
    given(rowsFor(exerciseId, "Deadlift", 2, 400), List.of());
    givenProgression(exerciseId);

    // When
    SessionReportModel model = service.report(USER, "lifter@example.com", FROM, TO);

    // Then
    assertThat(model.exercises()).hasSize(1);
    assertThat(model.header().truncatedFrom()).isNull();
  }

  @Test
  void should_countSessionsPerWeek_fromTheRows() {
    // Given: one duplicate set row, one session with no sets, and a session in the next ISO week
    UUID first = uuid(50);
    SessionExportRow firstSet = row(first, null, "Free text", 0);
    List<SessionExportRow> rows =
        List.of(
            firstSet,
            row(first, null, "Free text", 1),
            sessionOnly(uuid(51), LocalDate.of(2026, 6, 2)),
            sessionOnly(uuid(52), LocalDate.of(2026, 6, 8)));
    given(rows, List.of());

    // When
    SessionReportModel model = service.report(USER, "lifter@example.com", FROM, TO);

    // Then
    assertThat(model.frequency())
        .containsExactly(
            new WeekCount(LocalDate.of(2026, 6, 1), 2), new WeekCount(LocalDate.of(2026, 6, 8), 1));
    assertThat(model.header().sessionCount()).isEqualTo(3);
    assertThat(model.header().from()).isEqualTo(FROM);
    assertThat(model.header().to()).isEqualTo(TO);
    assertThat(model.header().generatedAt()).isEqualTo(GENERATED_AT);
  }

  @Test
  void should_orderExercisesBySessionCountDescending() {
    // Given: ties are then ordered by name and finally by id
    UUID most = uuid(60);
    UUID alphaFirst = uuid(61);
    UUID alphaSecond = uuid(62);
    UUID zulu = uuid(63);
    List<SessionExportRow> rows = new ArrayList<>();
    rows.addAll(rowsFor(zulu, "Zulu", 2, 600));
    rows.addAll(rowsFor(alphaSecond, "Alpha", 2, 700));
    rows.addAll(rowsFor(most, "Most", 3, 800));
    rows.addAll(rowsFor(alphaFirst, "Alpha", 2, 900));
    given(rows, List.of());
    List.of(most, alphaFirst, alphaSecond, zulu).forEach(this::givenProgression);

    // When
    SessionReportModel model = service.report(USER, "lifter@example.com", FROM, TO);

    // Then
    assertThat(model.exercises())
        .extracting(ExerciseTable::exerciseId)
        .containsExactly(most, alphaFirst, alphaSecond, zulu);
    assertThat(model.exercises()).extracting(ExerciseTable::sessions).containsExactly(3, 2, 2, 2);
  }

  @Test
  void should_skipAnExerciseWithNoId_when_theEntryCarriesOnlyAName() {
    // Given
    UUID identified = uuid(70);
    List<SessionExportRow> rows = new ArrayList<>();
    rows.addAll(rowsFor(null, "Named only", 2, 1_100));
    rows.addAll(rowsFor(identified, "Squat", 2, 1_200));
    given(rows, List.of());
    givenProgression(identified);

    // When
    SessionReportModel model = service.report(USER, "lifter@example.com", FROM, TO);

    // Then
    assertThat(model.exercises()).extracting(ExerciseTable::name).containsExactly("Squat");
  }

  @Test
  void should_returnZeroVolume_when_noSessionContributes() {
    // Given
    given(List.of(), List.of(set(uuid(80), uuid(81), null, "90.0", false)));

    // When
    VolumeSummary volume = service.report(USER, "lifter@example.com", FROM, TO).volume();

    // Then
    assertThat(volume.totalKg()).isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(volume.sessionsCounted()).isZero();
  }

  @Test
  void should_defensivelyCopyEveryListComponent_when_constructed() {
    // Given
    List<WeekCount> frequency = new ArrayList<>(List.of(new WeekCount(FROM, 1)));
    List<ProgressionPoint> points =
        new ArrayList<>(List.of(new ProgressionPoint(FROM, BigDecimal.ONE, uuid(90), null)));
    ExerciseTable table = new ExerciseTable(uuid(91), "Row", 2, TOP_SET_WEIGHT, "kg", points, null);
    List<ExerciseTable> exercises = new ArrayList<>(List.of(table));

    // When
    SessionReportModel model =
        new SessionReportModel(
            new Header(FROM, TO, GENERATED_AT, "lifter@example.com", 1, null),
            frequency,
            new VolumeSummary(BigDecimal.ONE, 1),
            exercises);
    frequency.clear();
    points.clear();
    exercises.clear();

    // Then
    assertThat(model.frequency()).hasSize(1);
    assertThat(model.exercises()).singleElement().satisfies(t -> assertThat(t.points()).hasSize(1));
    assertThatThrownBy(() -> model.frequency().add(new WeekCount(TO, 1)))
        .isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  void should_skipAnExercise_when_theUserMayNoLongerReferenceIt() {
    // Given: two exercises with two sessions each, one of them since soft-deleted. The export
    // rows still carry its id -- exportRows joins the catalogue without a tombstone filter -- but
    // ProgressionService refuses it, because visibleNames does have one.
    UUID live = uuid(30);
    UUID retired = uuid(31);
    List<SessionExportRow> rows = new ArrayList<>(rowsFor(live, "Back Squat", 2, 100));
    rows.addAll(rowsFor(retired, "Retired Machine", 2, 200));
    given(rows, List.of());
    when(visibility.visibleIds(USER, Set.of(live, retired))).thenReturn(Set.of(live));
    givenProgression(live);

    // When
    SessionReportModel model = service.report(USER, "lifter@example.com", FROM, TO);

    // Then: one table, and analytics was never asked about the retired one -- asking would have
    // thrown ResourceNotFoundException and failed the whole report over a single deleted row.
    assertThat(model.exercises()).extracting(ExerciseTable::exerciseId).containsExactly(live);
    verify(progression, never()).progression(USER, retired, TOP_SET_WEIGHT, FROM, TO);
  }

  private void given(List<SessionExportRow> rows, List<SetEntry> sets) {
    when(sessions.exportRows(USER, FROM, TO)).thenReturn(rows);
    when(sessions.eligibleSets(USER, null, FROM, TO)).thenReturn(sets);
  }

  private void givenProgression(UUID exerciseId) {
    ProgressionPoint point = new ProgressionPoint(FROM, BigDecimal.TEN, uuid(9_000), null);
    when(progression.progression(USER, exerciseId, TOP_SET_WEIGHT, FROM, TO))
        .thenReturn(
            new ProgressionResponse(
                exerciseId, "different response name", TOP_SET_WEIGHT, "kg", List.of(point), null));
  }

  private static List<SessionExportRow> rowsFor(
      UUID exerciseId, String name, int sessionCount, long firstSession) {
    List<SessionExportRow> rows = new ArrayList<>();
    for (int index = 0; index < sessionCount; index++) {
      rows.add(row(uuid(firstSession + index), exerciseId, name, index));
    }
    return rows;
  }

  private static SessionExportRow row(UUID sessionId, UUID exerciseId, String name, int setIndex) {
    long suffix = sessionId.getLeastSignificantBits() * 10 + setIndex;
    return loggedSet(
        sessionId,
        uuid(suffix + 1),
        uuid(suffix + 2),
        exerciseId,
        name,
        (short) 0,
        (short) setIndex,
        (short) 8,
        "60.0");
  }

  private static SetEntry set(
      UUID sessionId, UUID exerciseId, Short reps, String weightKg, boolean perSide) {
    return new SetEntry(
        exerciseId,
        sessionId,
        FROM,
        "WORKING",
        reps,
        new BigDecimal(weightKg),
        perSide,
        null,
        null,
        (short) 0);
  }

  private static UUID uuid(long suffix) {
    return new UUID(0, suffix);
  }
}
