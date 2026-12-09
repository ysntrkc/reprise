package com.reprise.export.report;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.reprise.export.SymptomExportRow;
import com.reprise.export.report.SeverityChartGeometry.Point;
import com.reprise.export.report.SeverityChartGeometry.Tick;
import com.reprise.export.report.SeverityChartGeometry.XLabel;

class SeverityChartGeometryTest {

  @Test
  void should_aggregateHighestDailySeverity_when_entriesShareADay() {
    // Given: two entries on 2026-09-02 at 3 and 8
    SymptomExportRow r1 = rowOn(LocalDate.of(2026, 9, 2), (short) 3);
    SymptomExportRow r2 = rowOn(LocalDate.of(2026, 9, 2), (short) 8);

    // When
    SeverityChartGeometry geometry = SeverityChartGeometry.of(List.of(r1, r2));

    // Then: they become one point at 8
    assertThat(geometry.points()).hasSize(1);
    Point point = geometry.points().getFirst();
    assertThat(point.date()).isEqualTo(LocalDate.of(2026, 9, 2));
    assertThat(point.severity()).isEqualTo((short) 8);
  }

  @Test
  void should_placePointsAtPlotBounds_when_severityIsExtreme() {
    // Given: entry at 10 touches the top of the plot, 0 touches bottom
    SymptomExportRow top = rowOn(LocalDate.of(2026, 9, 1), (short) 10);
    SymptomExportRow mid = rowOn(LocalDate.of(2026, 9, 2), (short) 5);
    SymptomExportRow bottom = rowOn(LocalDate.of(2026, 9, 3), (short) 0);

    // When
    SeverityChartGeometry geometry = SeverityChartGeometry.of(List.of(top, mid, bottom));

    // Then
    assertThat(geometry.points()).hasSize(3);
    Point topPoint = geometry.points().get(0);
    Point midPoint = geometry.points().get(1);
    Point bottomPoint = geometry.points().get(2);

    assertThat(topPoint.y()).isEqualTo(geometry.plotTop());
    assertThat(bottomPoint.y()).isEqualTo(geometry.plotBottom());
    assertThat(midPoint.y()).isEqualTo((geometry.plotTop() + geometry.plotBottom()) / 2);
  }

  @Test
  void should_provideFixedTicksAt0And5And10() {
    // Given
    SymptomExportRow row = rowOn(LocalDate.of(2026, 9, 2), (short) 5);

    // When
    SeverityChartGeometry geometry = SeverityChartGeometry.of(List.of(row));

    // Then: ticks are 0, 5, 10
    assertThat(geometry.ticks()).extracting(Tick::value).containsExactly(0, 5, 10);
    Tick tick0 = geometry.ticks().get(0);
    Tick tick5 = geometry.ticks().get(1);
    Tick tick10 = geometry.ticks().get(2);

    assertThat(tick0.y()).isEqualTo(geometry.plotBottom());
    assertThat(tick5.y()).isEqualTo((geometry.plotTop() + geometry.plotBottom()) / 2);
    assertThat(tick10.y()).isEqualTo(geometry.plotTop());
  }

  @Test
  void should_centerSingleDatePoint_when_onlyOneDatePresent() {
    // Given
    SymptomExportRow row = rowOn(LocalDate.of(2026, 9, 2), (short) 7);

    // When
    SeverityChartGeometry geometry = SeverityChartGeometry.of(List.of(row));

    // Then
    assertThat(geometry.points()).hasSize(1);
    int expectedX = (geometry.plotLeft() + geometry.plotRight()) / 2;
    assertThat(geometry.points().getFirst().x()).isEqualTo(expectedX);
    assertThat(geometry.polyline()).isEmpty();
    assertThat(geometry.xLabels()).containsExactly(new XLabel("2026-09-02", expectedX, "middle"));
  }

  @Test
  void should_distributePointsByCalendarDay_when_multipleDatesPresent() {
    // Given: dates on day 0, day 5, day 10
    LocalDate d1 = LocalDate.of(2026, 9, 1);
    LocalDate d2 = LocalDate.of(2026, 9, 6);
    LocalDate d3 = LocalDate.of(2026, 9, 11);

    // When
    SeverityChartGeometry geometry =
        SeverityChartGeometry.of(
            List.of(rowOn(d1, (short) 4), rowOn(d2, (short) 6), rowOn(d3, (short) 8)));

    // Then
    assertThat(geometry.points()).hasSize(3);
    Point p1 = geometry.points().get(0);
    Point p2 = geometry.points().get(1);
    Point p3 = geometry.points().get(2);

    assertThat(p1.x()).isEqualTo(geometry.plotLeft());
    assertThat(p3.x()).isEqualTo(geometry.plotRight());
    assertThat(p2.x()).isEqualTo((geometry.plotLeft() + geometry.plotRight()) / 2);
    assertThat(geometry.polyline())
        .isEqualTo(
            p1.x() + "," + p1.y() + " " + p2.x() + "," + p2.y() + " " + p3.x() + "," + p3.y());
  }

  @Test
  void should_returnEmptyPoints_when_rowsEmpty() {
    // Given / When
    SeverityChartGeometry geometry = SeverityChartGeometry.of(List.of());

    // Then
    assertThat(geometry.points()).isEmpty();
    assertThat(geometry.ticks()).extracting(Tick::value).containsExactly(0, 5, 10);
    assertThat(geometry.polyline()).isEmpty();
    assertThat(geometry.xLabels()).isEmpty();
  }

  private static SymptomExportRow rowOn(LocalDate date, short severity) {
    return new SymptomExportRow(
        date,
        "KNEE_LEFT",
        severity,
        "desc",
        null,
        null,
        "",
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null);
  }
}
