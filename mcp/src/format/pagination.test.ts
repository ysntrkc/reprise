import { describe, expect, it } from 'vitest'
import { pageCue } from './pagination.js'

describe('pageCue', () => {
  it('should_be_empty_when_no_more_pages', () => {
    // Given / When / Then
    expect(pageCue('abc', false)).toBe('')
    expect(pageCue(undefined, false)).toBe('')
  })

  it('should_name_cursor_input_and_value_when_more_pages', () => {
    // Given / When
    const cue = pageCue('opaque-123', true)
    // Then
    expect(cue).toContain('cursor: "opaque-123"')
    expect(cue).toMatch(/more results/i)
  })

  it('should_say_the_page_is_partial_when_more_but_no_cursor', () => {
    // Given / When
    const cue = pageCue(null, true)
    // Then: one page is never presented as the whole history
    expect(cue).toMatch(/more results exist/i)
    expect(cue).not.toContain('cursor: "')
    expect(pageCue('', true)).toBe(cue)
  })
})
