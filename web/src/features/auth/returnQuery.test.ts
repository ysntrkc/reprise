import { describe, expect, it } from 'vitest'
import { returnQuery } from './returnQuery'

const share = 'a'.repeat(43)
const consent = 'b'.repeat(22)

describe('returnQuery', () => {
  it('should_returnConsent_when_consentAndShareAreValid', () => {
    // given
    const search = `?share=${share}&consent=${consent}`

    // when
    const result = returnQuery(search)

    // then
    expect(result).toBe(`?consent=${consent}`)
  })

  it('should_dropShare_when_shareIsInvalid', () => {
    // given / when
    const result = returnQuery('?share=abc')

    // then
    expect(result).toBe('')
  })

  it('should_returnEmpty_when_searchIsEmpty', () => {
    // given / when
    const result = returnQuery('')

    // then
    expect(result).toBe('')
  })
})
