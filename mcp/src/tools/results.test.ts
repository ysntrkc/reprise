import { describe, expect, it } from 'vitest'
import { errorResult, textResult } from './results.js'

describe('errorResult', () => {
  it('should_carryTheTextAsAnErrorResult_when_built', () => {
    // Given / When
    const result = errorResult('Nothing was sent.')
    // Then
    expect(result).toEqual({ content: [{ type: 'text', text: 'Nothing was sent.' }], isError: true })
  })

  it('should_differFromTextResultOnlyByIsError_when_givenTheSameText', () => {
    // Given / When / Then
    expect({ ...textResult('x'), isError: true }).toEqual(errorResult('x'))
  })
})
