package com.reprise.export.report;

import java.util.List;

import com.reprise.export.report.SessionReportModel.WeekCount;

/**
 * Where the frequency chart's bars go, computed in Java so the template stays declarative.
 *
 * <p>Both axes scale to the data, and neither is a fixed step. The range is the user's to choose:
 * the endpoint caps the exercise tables at twenty, not the weeks, so a six-month report has
 * twenty-six bars and a fixed width per bar would draw most of them past the viewport's right edge
 * — invisibly, since SVG simply clips them. A fixed height per session has the same failure
 * upwards, off the top of the plot.
 *
 * @param bars one bar per week, in the order the weeks arrive
 */
record ChartBars(List<Bar> bars) {

  /** The viewBox this geometry is expressed in; the template must declare the same one. */
  static final int WIDTH = 528;

  static final int BASELINE = 112;
  static final int PLOT_HEIGHT = 96;

  private static final int SIDE_MARGIN = 8;
  private static final int GAP_RATIO = 5;
  private static final int LABEL_OFFSET = 5;

  ChartBars {
    bars = List.copyOf(bars);
  }

  static ChartBars of(List<WeekCount> weeks) {
    if (weeks.isEmpty()) {
      return new ChartBars(List.of());
    }
    int slot = (WIDTH - 2 * SIDE_MARGIN) / weeks.size();
    int width = Math.max(1, slot - slot / GAP_RATIO);
    int busiest = weeks.stream().mapToInt(WeekCount::sessions).max().orElse(1);
    List<Bar> bars = new java.util.ArrayList<>(weeks.size());
    for (int index = 0; index < weeks.size(); index++) {
      int sessions = weeks.get(index).sessions();
      int height = busiest == 0 ? 0 : PLOT_HEIGHT * sessions / busiest;
      int x = SIDE_MARGIN + index * slot;
      bars.add(
          new Bar(
              x,
              BASELINE - height,
              width,
              height,
              x + width / 2,
              BASELINE - height - LABEL_OFFSET,
              sessions));
    }
    return new ChartBars(bars);
  }

  /** One week's bar, already placed. {@code labelX}/{@code labelY} centre the count above it. */
  record Bar(int x, int y, int width, int height, int labelX, int labelY, int sessions) {}
}
