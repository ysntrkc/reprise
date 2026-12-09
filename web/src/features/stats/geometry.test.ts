import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { describe, expect, it } from 'vitest'
import { layoutChart, MAX_TICKS, nearestIndex, niceTicks, paddedDomain, type ChartBox } from './geometry'
import type { ProgressionPoint } from './schema'

const BOX: ChartBox = { width: 360, height: 224, padding: { top: 12, right: 16, bottom: 28, left: 52 } }
// plot: left 52, right 344, top 12, bottom 196

const point = (date: string, value: number, sessionId = date): ProgressionPoint => ({
  date,
  value,
  sessionId,
  changePercent: null,
})

describe('niceTicks', () => {
  it('should_landOnCleanNumbers_when_theDomainIsArbitrary', () => {
    // given / when / then
    expect(niceTicks(88.75, 103.75)).toEqual([85, 90, 95, 100, 105])
    expect(niceTicks(0.5, 9.5)).toEqual([0, 5, 10])
    expect(niceTicks(19.8, 20.2)).toEqual([19.8, 19.9, 20, 20.1, 20.2])
  })

  it('should_produceThreeToFiveTicks_when_givenAnyOrdinaryDomain', () => {
    // given
    const domains: [number, number][] = [
      [0, 1],
      [0, 1.1],
      [0, 0.3],
      [88.75, 103.75],
      [0.5, 9.5],
      [1000, 12500],
      [19.8, 20.2],
    ]

    // when / then
    for (const [min, max] of domains) {
      const ticks = niceTicks(min, max)
      expect(ticks.length).toBeGreaterThanOrEqual(3)
      expect(ticks.length).toBeLessThanOrEqual(MAX_TICKS)
      expect(ticks[0]).toBeLessThanOrEqual(min)
      expect(ticks.at(-1)).toBeGreaterThanOrEqual(max)
    }
  })
})

describe('paddedDomain', () => {
  it('should_padTenPercent_when_valuesDiffer', () => {
    // given / when / then
    expect(paddedDomain([90, 102.5])).toEqual([88.75, 103.75])
  })

  it('should_padAroundTheValue_when_everyValueIsEqual', () => {
    // given / when / then: never a zero-height domain
    expect(paddedDomain([100, 100])).toEqual([90, 110])
    expect(paddedDomain([0])).toEqual([0, 1])
  })

  it('should_neverGoNegative_when_everyValueIsNonNegative', () => {
    // given / when / then: no "−0.5 kg" tick under a chart of weights
    expect(paddedDomain([0.5, 10])[0]).toBe(0)
  })
})

describe('layoutChart', () => {
  it('should_placePointsByRealTime_when_sessionsAreUnevenlySpaced', () => {
    // given: 1 Jul → 12 Sep is 73 days (4px/day); the middle point is only 10 days in, not halfway
    const points = [point('2026-07-01', 90), point('2026-07-11', 95), point('2026-09-12', 102.5)]

    // when
    const layout = layoutChart(points, BOX)

    // then: 92 is the calendar answer (52 + 4*10); 198 is what equal-interval index spacing would
    // wrongly give for a middle-of-three point, and it is not this
    expect(layout.points.map((p) => p.x)).toEqual([52, 92, 344])
    expect(layout.points[1]?.x).not.toBe(198)
  })

  it('should_mapValuesOntoTheTickedScale_when_laidOut', () => {
    // given: domain [88.75, 103.75] ticks to 85…105
    const layout = layoutChart([point('2026-07-18', 90), point('2026-08-09', 102.5)], BOX)

    // then: the top tick at the plot's top edge, the bottom at its bottom, 90 a quarter of the way up
    expect(layout.yTicks.map((t) => t.value)).toEqual([85, 90, 95, 100, 105])
    expect(layout.yTicks[0]?.y).toBe(196)
    expect(layout.yTicks.at(-1)?.y).toBe(12)
    expect(layout.points[0]?.y).toBe(150)
  })

  it('should_labelOnlyTheEnds_when_thereAreSeveralDates', () => {
    // given / when
    const layout = layoutChart([point('2026-07-18', 90), point('2026-08-09', 102.5)], BOX)

    // then
    expect(layout.xLabels).toEqual([
      { label: '18 Jul 2026', x: 52, anchor: 'start' },
      { label: '9 Aug 2026', x: 344, anchor: 'end' },
    ])
  })

  it('should_centreASinglePoint_when_thereIsOnlyOneDate', () => {
    // given / when
    const layout = layoutChart([point('2026-08-09', 100)], BOX)

    // then
    expect(layout.points[0]?.x).toBe(198)
    expect(layout.xLabels).toEqual([{ label: '9 Aug 2026', x: 198, anchor: 'middle' }])
  })

  it('should_drawNothing_when_thereAreNoPoints', () => {
    // given / when / then
    expect(layoutChart([], BOX)).toEqual({
      plot: { left: 52, right: 344, top: 12, bottom: 196 },
      points: [],
      yTicks: [],
      xLabels: [],
    })
  })

  it('should_respectFixedDomain_when_domainIsSpecified', () => {
    // given: one severity-3 point; when fixed domain is requested; then 3 is placed on 0–10
    const layout = layoutChart([{ date: '2026-09-27', value: 3 }], BOX, [0, 10])

    // then
    expect(layout.yTicks.map((tick) => tick.value)).toEqual([0, 5, 10])
    expect(layout.points[0]?.y).toBeGreaterThan(layout.plot.top)
  })
})

describe('nearestIndex', () => {
  it('should_snapToTheClosestPointByX_when_tappedAnywhere', () => {
    // given
    const layout = layoutChart([point('2026-07-18', 90), point('2026-07-29', 95), point('2026-08-09', 102.5)], BOX)

    // when / then: the whole plot is the hit target, not the 8px dot
    expect(nearestIndex(layout, 0)).toBe(0)
    expect(nearestIndex(layout, 150)).toBe(1)
    expect(nearestIndex(layout, 400)).toBe(2)
  })

  it('should_preferTheLaterSession_when_twoShareADate', () => {
    // given: two sessions on one date share an x position
    const layout = layoutChart([point('2026-08-09', 90, 's1'), point('2026-08-09', 95, 's2')], BOX)

    // when / then
    expect(nearestIndex(layout, 198)).toBe(1)
  })

  it('should_returnNull_when_thereIsNothingToSelect', () => {
    // given / when / then
    expect(nearestIndex(layoutChart([], BOX), 100)).toBeNull()
  })
})

type GeometryCase = {
  name: string
  min: number
  max: number
  values: number[]
  points: Parameters<typeof layoutChart>[0]
  box: ChartBox
  domain?: readonly [number, number]
  x: number
  expected: unknown
}

describe('contract/chart-geometry.json', () => {
  const cases = JSON.parse(readFileSync(join(import.meta.dirname, '../../../../contract/chart-geometry.json'), 'utf8')) as Record<string, GeometryCase[]>
  it.each(cases.niceTicks!)('niceTicks: $name', (c) => {
    expect(niceTicks(c.min, c.max)).toEqual(c.expected)
  })
  it.each(cases.paddedDomain!)('paddedDomain: $name', (c) => {
    expect(paddedDomain(c.values)).toEqual(c.expected)
  })
  it.each(cases.layoutChart!)('layoutChart: $name', (c) => {
    expect(layoutChart(c.points, c.box, c.domain)).toEqual(c.expected)
  })
  it.each(cases.nearestIndex!)('nearestIndex: $name', (c) => {
    expect(nearestIndex(layoutChart(c.points, c.box, c.domain), c.x)).toEqual(c.expected)
  })
})
