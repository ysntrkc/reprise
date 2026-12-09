package com.reprise.export.report;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.reprise.export.report.SessionReportModel.WeekCount;

/**
 * The frequency chart's arithmetic, tested here rather than through a rendered PDF: coordinates
 * read back out of a document are not worth the extraction, and a bar drawn outside the viewport is
 * invisible rather than wrong-looking, so nothing downstream would catch it.
 */
class ChartBarsTest {

  @Test
  void should_keepEveryBarInsideTheChart_when_theRangeIsLongerThanTwelveWeeks() {
    // Given: half a year. The endpoint caps exercises at twenty, not weeks, so this is ordinary.
    List<WeekCount> weeks = weeks(26, 3);

    // When
    ChartBars bars = ChartBars.of(weeks);

    // Then: every bar sits inside the viewport rather than running off its right edge
    assertThat(bars.bars()).hasSize(26);
    assertThat(bars.bars())
        .allSatisfy(
            bar -> {
              assertThat(bar.x()).isGreaterThanOrEqualTo(0);
              assertThat(bar.x() + bar.width()).isLessThanOrEqualTo(ChartBars.WIDTH);
              assertThat(bar.width()).isPositive();
            });
  }

  @Test
  void should_scaleToTheBusiestWeek_ratherThanAFixedHeightPerSession() {
    // Given: a week far taller than a fixed twelve-pixels-per-session would allow
    List<WeekCount> weeks =
        List.of(
            new WeekCount(LocalDate.of(2026, 6, 1), 14),
            new WeekCount(LocalDate.of(2026, 6, 8), 7));

    // When
    ChartBars bars = ChartBars.of(weeks);

    // Then: the tallest fills the plot exactly, and half the sessions is half the height
    assertThat(bars.bars().getFirst().height()).isEqualTo(ChartBars.PLOT_HEIGHT);
    assertThat(bars.bars().get(1).height()).isEqualTo(ChartBars.PLOT_HEIGHT / 2);
    assertThat(bars.bars().getFirst().y() + bars.bars().getFirst().height())
        .isEqualTo(ChartBars.BASELINE);
  }

  @Test
  void should_beEmpty_when_theRangeHasNoSessions() {
    // Given/When/Then: an empty range still renders a report, so this must not divide by zero
    assertThat(ChartBars.of(List.of()).bars()).isEmpty();
  }

  private static List<WeekCount> weeks(int count, int sessions) {
    LocalDate monday = LocalDate.of(2026, 1, 5);
    return java.util.stream.IntStream.range(0, count)
        .mapToObj(index -> new WeekCount(monday.plusWeeks(index), sessions))
        .toList();
  }
}
