import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { describe, expect, it } from 'vitest'
import { isShareToken, tokenFromPaste } from './shareLink'

type Case = { name: string; expected: unknown } & Record<string, unknown>
const contract = JSON.parse(readFileSync(join(import.meta.dirname, '../../../../contract/share-link.json'), 'utf8')) as Record<string, Case[]>
const run: Record<string, (c: Case) => unknown> = {
  isShareToken: (c) => isShareToken(c.value as string | null),
  tokenFromPaste: (c) => tokenFromPaste(c.text as string),
}

describe('contract/share-link.json', () => {
  it('should_haveARunner_when_aCaseGroupExists', () => {
    // Given / When / Then
    expect(Object.keys(run).sort()).toEqual(Object.keys(contract).sort())
  })

  for (const [key, cases] of Object.entries(contract)) {
    it.each(cases)(`${key}: $name`, (c) => {
      // Given / When / Then
      expect(run[key]!(c)).toEqual(c.expected)
    })
  }
})
