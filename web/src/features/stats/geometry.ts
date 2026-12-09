import { dayNumber, formatIsoDay, parseIsoDate } from './dates'

export const MAX_TICKS = 5
/** Absorbs float error in `value / step` (19.8 / 0.1 is 197.99999999999997). */
const EPSILON = 1e-9
const PAD_RATIO = 0.1
const FLAT_PAD_MIN = 1

export type Padding = { top: number; right: number; bottom: number; left: number }
export type ChartBox = { width: number; height: number; padding: Padding }
export type PlotArea = { left: number; right: number; top: number; bottom: number }
export type ChartPoint = {
  date: string
  value: number
}
export type PlottedPoint = ChartPoint & { x: number; y: number; index: number }
export type YTick = { value: number; y: number }
export type XLabel = { label: string; x: number; anchor: 'start' | 'middle' | 'end' }
export type ChartLayout = { plot: PlotArea; points: PlottedPoint[]; yTicks: YTick[]; xLabels: XLabel[] }

/** Heckbert's nice number: 1, 2, 5 or 10 times a power of ten. */
function niceNumber(value: number, round: boolean): number {
  const exponent = Math.floor(Math.log10(value))
  const fraction = value / 10 ** exponent
  const nice = round
    ? fraction < 1.5
      ? 1
      : fraction < 3
        ? 2
        : fraction < 7
          ? 5
          : 10
    : fraction <= 1
      ? 1
      : fraction <= 2
        ? 2
        : fraction <= 5
          ? 5
          : 10
  return nice * 10 ** exponent
}

/** 1 → 2 → 5 → 10, at the step's own power of ten. */
function nextNiceStep(step: number): number {
  const exponent = Math.floor(Math.log10(step) + EPSILON)
  const fraction = step / 10 ** exponent
  const next = fraction < 1.5 ? 2 : fraction < 3.5 ? 5 : 10
  return next * 10 ** exponent
}

function tickIndexRange(min: number, max: number, step: number): [number, number] {
  return [Math.floor(min / step + EPSILON), Math.ceil(max / step - EPSILON)]
}

/** Clean tick values covering `[min, max]`, at most `maxTicks` of them. Requires `max > min`. */
export function niceTicks(min: number, max: number, maxTicks: number = MAX_TICKS): number[] {
  let step = niceNumber(niceNumber(max - min, false) / (maxTicks - 1), true)
  let [first, last] = tickIndexRange(min, max, step)
  while (last - first + 1 > maxTicks) {
    step = nextNiceStep(step)
    ;[first, last] = tickIndexRange(min, max, step)
  }
  const decimals = Math.max(0, -Math.floor(Math.log10(step) + EPSILON))
  return Array.from({ length: last - first + 1 }, (_, offset) => Number(((first + offset) * step).toFixed(decimals)))
}

/**
 * Not zero-based: a line encodes position, not length, and a zero baseline flattens every
 * progression into a ribbon. Equal values are padded around rather than collapsing to zero height,
 * and a non-negative series never gets a negative tick.
 */
export function paddedDomain(values: readonly number[]): [number, number] {
  const min = Math.min(...values)
  const max = Math.max(...values)
  const span = max - min
  const pad = span === 0 ? Math.max(Math.abs(max) * PAD_RATIO, FLAT_PAD_MIN) : span * PAD_RATIO
  const low = min >= 0 ? Math.max(0, min - pad) : min - pad
  return [low, max + pad]
}

function dayOf(iso: string): number {
  const date = parseIsoDate(iso)
  // Unreachable after `schema.ts`, which refuses a non-date; loud rather than a silently wrong axis.
  if (date === null) throw new Error(`Not a calendar date: ${iso}`)
  return dayNumber(date)
}

function xLabels(points: readonly ChartPoint[], plot: PlotArea, single: boolean): XLabel[] {
  const first = points[0]
  const last = points.at(-1)
  if (first === undefined || last === undefined) return []
  if (single) return [{ label: formatIsoDay(first.date), x: (plot.left + plot.right) / 2, anchor: 'middle' }]
  return [
    { label: formatIsoDay(first.date), x: plot.left, anchor: 'start' },
    { label: formatIsoDay(last.date), x: plot.right, anchor: 'end' },
  ]
}

/**
 * Points arrive ordered ascending by date and are not re-sorted here: the progression feed by
 * `(performedOn, sessionId)` (sub-project 9 §4), the measurement series by `measuredOn`, which
 * BR-04 keeps to one live row per day. Same-date points keep the caller's order.
 */
export function layoutChart(
  points: readonly ChartPoint[],
  box: ChartBox,
  domain?: readonly [number, number],
): ChartLayout {
  const plot: PlotArea = {
    left: box.padding.left,
    right: box.width - box.padding.right,
    top: box.padding.top,
    bottom: box.height - box.padding.bottom,
  }
  if (points.length === 0) return { plot, points: [], yTicks: [], xLabels: [] }

  const [low, high] = domain ?? paddedDomain(points.map((point) => point.value))
  const ticks = niceTicks(low, high)
  const yMin = ticks[0] ?? low
  const yMax = ticks.at(-1) ?? high
  const y = (value: number) =>
    plot.bottom - ((value - yMin) / (yMax - yMin)) * (plot.bottom - plot.top)

  const days = points.map((p) => dayOf(p.date))
  const firstDay = Math.min(...days)
  const lastDay = Math.max(...days)
  const single = firstDay === lastDay
  const x = (day: number) =>
    single
      ? (plot.left + plot.right) / 2
      : plot.left + ((day - firstDay) / (lastDay - firstDay)) * (plot.right - plot.left)

  return {
    plot,
    points: points.map((point, index) => ({
      date: point.date,
      value: point.value,
      x: x(days[index] ?? firstDay),
      y: y(point.value),
      index,
    })),
    yTicks: ticks.map((value) => ({ value, y: y(value) })),
    xLabels: xLabels(points, plot, single),
  }
}

/** The point closest by x; on a tie (same date) the later point, which is the newer one. */
export function nearestIndex(layout: ChartLayout, x: number): number | null {
  const best = layout.points.reduce<PlottedPoint | null>(
    (closest, p) => (closest === null || Math.abs(p.x - x) <= Math.abs(closest.x - x) ? p : closest),
    null,
  )
  return best?.index ?? null
}
