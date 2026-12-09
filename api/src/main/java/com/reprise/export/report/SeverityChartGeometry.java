package com.reprise.export.report;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

import com.reprise.export.SymptomExportRow;

/**
 * Precomputed SVG layout coordinates for a single body region's severity chart over time. Daily-max
 * severity values are placed on a fixed 0–10 y-axis, with x placed by calendar day.
 */
public record SeverityChartGeometry(
    List<Point> points,
    List<Tick> ticks,
    List<XLabel> xLabels,
    String polyline,
    int plotTop,
    int plotBottom,
    int plotLeft,
    int plotRight) {

  public static final int WIDTH = 528;
  public static final int HEIGHT = 120;
  public static final int PLOT_TOP = 10;
  public static final int PLOT_BOTTOM = 110;
  public static final int PLOT_LEFT = 36;
  public static final int PLOT_RIGHT = 500;
  public static final int PLOT_HEIGHT = PLOT_BOTTOM - PLOT_TOP;

  public SeverityChartGeometry {
    points = List.copyOf(points);
    ticks = List.copyOf(ticks);
    xLabels = List.copyOf(xLabels);
  }

  public static SeverityChartGeometry of(List<SymptomExportRow> rows) {
    Map<LocalDate, Short> maxByDate = new TreeMap<>();
    for (SymptomExportRow row : rows) {
      if (row != null && row.occurredOn() != null) {
        maxByDate.merge(row.occurredOn(), row.severity(), (a, b) -> (short) Math.max(a, b));
      }
    }

    List<Tick> ticks = buildTicks();
    if (maxByDate.isEmpty()) {
      return new SeverityChartGeometry(
          List.of(), ticks, List.of(), "", PLOT_TOP, PLOT_BOTTOM, PLOT_LEFT, PLOT_RIGHT);
    }

    LocalDate firstDate = ((TreeMap<LocalDate, Short>) maxByDate).firstKey();
    LocalDate lastDate = ((TreeMap<LocalDate, Short>) maxByDate).lastKey();
    long spanDays = lastDate.toEpochDay() - firstDate.toEpochDay();

    List<Point> points = buildPoints(maxByDate, firstDate, spanDays);
    List<XLabel> xLabels = buildXLabels(firstDate, lastDate, spanDays);
    String polyline = buildPolyline(points);

    return new SeverityChartGeometry(
        points, ticks, xLabels, polyline, PLOT_TOP, PLOT_BOTTOM, PLOT_LEFT, PLOT_RIGHT);
  }

  private static List<Point> buildPoints(
      Map<LocalDate, Short> maxByDate, LocalDate firstDate, long spanDays) {
    List<Point> points = new ArrayList<>(maxByDate.size());
    for (Map.Entry<LocalDate, Short> entry : maxByDate.entrySet()) {
      LocalDate date = entry.getKey();
      short severity = entry.getValue();
      int y = PLOT_TOP + (10 - severity) * PLOT_HEIGHT / 10;
      int x;
      if (spanDays == 0) {
        x = (PLOT_LEFT + PLOT_RIGHT) / 2;
      } else {
        double ratio = (double) (date.toEpochDay() - firstDate.toEpochDay()) / spanDays;
        x = (int) Math.round(PLOT_LEFT + ratio * (PLOT_RIGHT - PLOT_LEFT));
      }
      points.add(new Point(x, y, date, severity));
    }
    return points;
  }

  private static List<Tick> buildTicks() {
    return List.of(
        new Tick(0, PLOT_BOTTOM), new Tick(5, PLOT_TOP + PLOT_HEIGHT / 2), new Tick(10, PLOT_TOP));
  }

  private static List<XLabel> buildXLabels(LocalDate firstDate, LocalDate lastDate, long spanDays) {
    if (spanDays == 0) {
      return List.of(new XLabel(firstDate.toString(), (PLOT_LEFT + PLOT_RIGHT) / 2, "middle"));
    }
    return List.of(
        new XLabel(firstDate.toString(), PLOT_LEFT, "start"),
        new XLabel(lastDate.toString(), PLOT_RIGHT, "end"));
  }

  private static String buildPolyline(List<Point> points) {
    if (points.size() <= 1) {
      return "";
    }
    return points.stream().map(p -> p.x() + "," + p.y()).collect(Collectors.joining(" "));
  }

  public record Point(int x, int y, LocalDate date, short severity) {}

  public record Tick(int value, int y) {}

  public record XLabel(String text, int x, String anchor) {}
}
