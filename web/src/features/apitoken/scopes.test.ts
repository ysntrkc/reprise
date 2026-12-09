import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { describe, expect, it } from 'vitest'
import { isWriteScope, scopeLabel, symptomScopeWarning, TOKEN_SCOPE_ROWS } from './scopes'

describe('contract/account-tools.json', () => {
  const cases = JSON.parse(readFileSync(
    join(import.meta.dirname, '../../../../contract/account-tools.json'), 'utf8',
  )) as {
    tokenScopeRows: { name: string; expected: unknown }[]
    symptomScopeWarning: { name: string; scopes: string[]; expected: string | null }[]
    scopeLabel: { name: string; scope: string; expected: string }[]
    isWriteScope: { name: string; scope: string; expected: boolean }[]
  }

  it.each(cases.tokenScopeRows)('tokenScopeRows: $name', ({ expected }) => {
    // When / Then
    expect(TOKEN_SCOPE_ROWS).toEqual(expected)
  })

  it.each(cases.symptomScopeWarning)('symptomScopeWarning: $name', ({ scopes, expected }) => {
    // When / Then
    expect(symptomScopeWarning(scopes)).toBe(expected)
  })

  it.each(cases.scopeLabel)('scopeLabel: $name', ({ scope, expected }) => {
    // When / Then
    expect(scopeLabel(scope)).toBe(expected)
  })

  it.each(cases.isWriteScope)('isWriteScope: $name', ({ scope, expected }) => {
    // When / Then
    expect(isWriteScope(scope)).toBe(expected)
  })
})
