import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { describe, expect, it } from 'vitest'
import type { Reminder } from './api'
import { describeSchedule, placeOf, toggleDay } from './schedule'

const reminder = { id: 'r1', daysOfWeek: [1, 3, 5], timeOfDay: '18:00', timeZone: 'Europe/Istanbul', enabled: true }

describe('describeSchedule', () => {
  it('should_listTheDaysAndTime_when_theReminderIsOn', () => {
    expect(describeSchedule([reminder])).toBe('Mon · Wed · Fri at 18:00')
  })

  it('should_sayEveryDay_when_allSevenDaysAreChosen', () => {
    expect(describeSchedule([{ ...reminder, daysOfWeek: [7, 6, 5, 4, 3, 2, 1] }])).toBe('Every day at 18:00')
  })

  it('should_orderTheDaysFromMonday_when_theyArriveOutOfOrder', () => {
    expect(describeSchedule([{ ...reminder, daysOfWeek: [7, 1] }])).toBe('Mon · Sun at 18:00')
  })

  it('should_sayOff_when_theReminderIsSwitchedOff', () => {
    expect(describeSchedule([{ ...reminder, enabled: false }])).toBe('Off')
  })

  it('should_sayOff_when_thereIsNoReminderYet', () => {
    expect(describeSchedule([])).toBe('Off')
  })

  it('should_returnNothing_when_theListHasNotLoaded', () => {
    expect(describeSchedule(undefined)).toBeUndefined()
  })
})

describe('toggleDay', () => {
  it('should_addTheDayInOrder_when_itIsNotChosen', () => {
    expect(toggleDay([1, 5], 3)).toEqual([1, 3, 5])
  })

  it('should_removeTheDay_when_itIsChosen', () => {
    expect(toggleDay([1, 3, 5], 3)).toEqual([1, 5])
  })

  it('should_refuse_when_itWouldLeaveNoDay', () => {
    expect(toggleDay([3], 3)).toBeNull()
  })
})

describe('contract/reminder-schedule.json', () => {
  const cases = JSON.parse(readFileSync(
    join(import.meta.dirname, '../../../../contract/reminder-schedule.json'), 'utf8',
  )) as {
    describeSchedule: { name: string; reminders?: Reminder[]; expected: string | null }[]
    toggleDay: { name: string; days: number[]; day: number; expected: number[] | null }[]
    placeOf: { name: string; zone: string; expected: string }[]
  }

  it.each(cases.describeSchedule)('describeSchedule: $name', ({ reminders, expected }) => {
    // When / Then
    expect(describeSchedule(reminders) ?? null).toBe(expected)
  })

  it.each(cases.toggleDay)('toggleDay: $name', ({ days, day, expected }) => {
    // When / Then
    expect(toggleDay(days, day)).toEqual(expected)
  })

  it.each(cases.placeOf)('placeOf: $name', ({ zone, expected }) => {
    // When / Then
    expect(placeOf(zone)).toBe(expected)
  })
})
