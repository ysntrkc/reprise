import { describe, expect, it } from 'vitest'
import { deltaE76 } from '../test-utils/deltaE'
import { contrastRatio, parseHex, relativeLuminance } from './contrast'

describe('parseHex', () => {
  it('should_returnChannels_when_givenSixDigitHex', () => {
    // Given / When / Then
    expect(parseHex('#17181A')).toEqual([0x17, 0x18, 0x1a])
  })

  it('should_beCaseInsensitiveAndHashOptional_when_givenMixedInput', () => {
    expect(parseHex('ede7db')).toEqual(parseHex('#EDE7DB'))
  })

  it('should_throw_when_givenMalformedInput', () => {
    // Given a value that is not a six-digit hex colour
    // When parsed / Then it fails loudly rather than yielding NaN channels
    expect(() => parseHex('#FFF')).toThrow(/six-digit/i)
    expect(() => parseHex('rebeccapurple')).toThrow(/six-digit/i)
  })
})

describe('relativeLuminance', () => {
  // Reference values from WCAG 2.1 relative luminance definition.
  it('should_be0_when_black', () => {
    expect(relativeLuminance('#000000')).toBeCloseTo(0, 6)
  })

  it('should_be1_when_white', () => {
    expect(relativeLuminance('#FFFFFF')).toBeCloseTo(1, 6)
  })

  it('should_matchKnownValue_when_midGrey', () => {
    // #808080 has a published relative luminance of ~0.2159
    expect(relativeLuminance('#808080')).toBeCloseTo(0.2159, 4)
  })
})

describe('contrastRatio', () => {
  it('should_be21_when_blackOnWhite', () => {
    expect(contrastRatio('#000000', '#FFFFFF')).toBeCloseTo(21, 5)
  })

  it('should_be1_when_colourAgainstItself', () => {
    expect(contrastRatio('#3D7A49', '#3D7A49')).toBeCloseTo(1, 6)
  })

  it('should_beSymmetric_when_argumentsSwapped', () => {
    // Given / When / Then — order must not matter, or every table assertion below is order-dependent
    expect(contrastRatio('#17181A', '#EDE7DB')).toBeCloseTo(
      contrastRatio('#EDE7DB', '#17181A'),
      10,
    )
  })

  it('should_matchTheAuditedValue_when_ironInkOnSurface', () => {
    // The value this project's own audit produced; guards against a silent formula change.
    expect(contrastRatio('#EDE7DB', '#1F2124')).toBeCloseTo(13.11, 2)
  })
})

describe('deltaE76', () => {
  it('should_be0_when_colourAgainstItself', () => {
    expect(deltaE76('#D9A441', '#D9A441')).toBeCloseTo(0, 6)
  })

  it('should_be100_when_blackAgainstWhite', () => {
    // CIE76 across the full lightness axis is exactly 100.
    expect(deltaE76('#000000', '#FFFFFF')).toBeCloseTo(100, 4)
  })

  it('should_beSymmetric_when_argumentsSwapped', () => {
    expect(deltaE76('#C33429', '#3D7A49')).toBeCloseTo(deltaE76('#3D7A49', '#C33429'), 10)
  })
})
