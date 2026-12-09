import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { availableExportFormats, buildExportPath, fallbackFilename, saveBlob, type ExportFormat, type ExportOptions, type ExportResource } from './download'

describe('saveBlob', () => {
  let createdUrls: string[]
  let revoked: string[]

  beforeEach(() => {
    vi.useFakeTimers()
    createdUrls = []
    revoked = []
    vi.stubGlobal('URL', {
      ...URL,
      createObjectURL: vi.fn(() => {
        const url = `blob:test/${createdUrls.length}`
        createdUrls.push(url)
        return url
      }),
      revokeObjectURL: vi.fn((url: string) => revoked.push(url)),
    })
  })

  afterEach(() => {
    vi.useRealTimers()
    vi.unstubAllGlobals()
  })

  it('should_clickAnAnchorCarryingTheFilename_when_savingABlob', () => {
    // given
    const clicks: { href: string; download: string }[] = []
    const click = vi
      .spyOn(HTMLAnchorElement.prototype, 'click')
      .mockImplementation(function (this: HTMLAnchorElement) {
        clicks.push({ href: this.href, download: this.download })
      })

    // when
    saveBlob(new Blob(['rows']), 'reprise-sessions-all_all.csv')

    // then
    expect(clicks).toEqual([
      { href: 'blob:test/0', download: 'reprise-sessions-all_all.csv' },
    ])
    click.mockRestore()
  })

  it('should_leaveNoAnchorBehind_when_theClickThrows', () => {
    // given: a click that fails must still not leak a node into the document
    const click = vi
      .spyOn(HTMLAnchorElement.prototype, 'click')
      .mockImplementation(() => {
        throw new Error('the browser refused the download')
      })

    // when / then
    expect(() => saveBlob(new Blob(['rows']), 'x.csv')).toThrow('the browser refused the download')
    expect(document.querySelector('a[download]')).toBeNull()
    click.mockRestore()
  })

  it('should_revokeTheObjectUrlOnlyAfterTheClickHasSettled_when_savingABlob', () => {
    // given
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})

    // when
    saveBlob(new Blob(['rows']), 'reprise-sessions-all_all.csv')

    // then: revoking inside the same task can cancel the download the click just started --
    // the URL has to outlive the click, so nothing is revoked yet
    expect(revoked).toEqual([])

    // and: it is revoked once the task that started the download is over
    vi.runAllTimers()
    expect(revoked).toEqual(['blob:test/0'])
    click.mockRestore()
  })
})

describe('fallbackFilename', () => {
  it('should_nameTheFileAfterItsResourceAndFormat_when_theServerSentNoFilename', () => {
    // given / when / then
    expect(fallbackFilename('sessions', 'CSV')).toBe('reprise-sessions.csv')
    expect(fallbackFilename('sessions', 'JSON')).toBe('reprise-sessions.json')
    expect(fallbackFilename('sessions', 'PDF')).toBe('reprise-sessions.pdf')
    expect(fallbackFilename('measurements', 'CSV')).toBe('reprise-measurements.csv')
    expect(fallbackFilename('measurements', 'JSON')).toBe('reprise-measurements.json')
    expect(fallbackFilename('symptoms', 'CSV')).toBe('reprise-symptoms.csv')
    expect(fallbackFilename('symptoms', 'JSON')).toBe('reprise-symptoms.json')
    expect(fallbackFilename('symptoms', 'PDF')).toBe('reprise-symptoms.pdf')
  })
})

describe('availableExportFormats', () => {
  it('should_offerExactlyTheResourceFormats_when_resourceChanges', () => {
    // given / when / then: measurements have no PDF; the other two offer all three
    expect(availableExportFormats('sessions')).toEqual(['CSV', 'JSON', 'PDF'])
    expect(availableExportFormats('measurements')).toEqual(['CSV', 'JSON'])
    expect(availableExportFormats('symptoms')).toEqual(['CSV', 'JSON', 'PDF'])
    for (const format of availableExportFormats('symptoms')) {
      expect(
        buildExportPath({ resource: 'symptoms', format, profile: 'FULL', from: '', to: '' }),
      ).toBe(`/export/symptoms?format=${format}`)
    }
  })
})

describe('contract/account-tools.json', () => {
  const cases = JSON.parse(readFileSync(
    join(import.meta.dirname, '../../../../contract/account-tools.json'), 'utf8',
  )) as {
    buildExportPath: { name: string; options: ExportOptions; expected: string }[]
    availableExportFormats: { name: string; resource: ExportResource; expected: string[] }[]
    fallbackFilename: { name: string; resource: ExportResource; format: ExportFormat; expected: string }[]
  }

  it.each(cases.buildExportPath)('buildExportPath: $name', ({ options, expected }) => {
    // When / Then
    expect(buildExportPath(options)).toBe(expected)
  })

  it.each(cases.availableExportFormats)('availableExportFormats: $name', ({ resource, expected }) => {
    // When / Then
    expect(availableExportFormats(resource)).toEqual(expected)
  })

  it.each(cases.fallbackFilename)('fallbackFilename: $name', ({ resource, format, expected }) => {
    // When / Then
    expect(fallbackFilename(resource, format)).toBe(expected)
  })
})
