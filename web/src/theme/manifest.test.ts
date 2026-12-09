import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { describe, expect, it } from 'vitest'
import { PRESETS } from './presets'

const VITE_CONFIG = readFileSync(join(import.meta.dirname, '../../vite.config.ts'), 'utf8')

describe('the PWA manifest', () => {
  it('should_splashOnNightsGround_when_coldLaunched', () => {
    // background_color was '#ffffff' once: a white flash on every open of a dark interface.
    const ground = PRESETS.night.chrome.ground
    expect(ground.toLowerCase()).toBe('#0b0b0c')
    expect(VITE_CONFIG).toMatch(
      new RegExp(`background_color\\s*:\\s*'${ground}'`, 'i'),
    )
  })

  it('should_paintTheStatusBarOnNightsGround_when_installed', () => {
    // The manifest is static, so it names the default preset only; applyPreset updates the meta
    // tag at runtime for every other choice.
    const ground = PRESETS.night.chrome.ground
    expect(VITE_CONFIG).toMatch(new RegExp(`theme_color\\s*:\\s*'${ground}'`, 'i'))
  })

  it('should_notCarryTheOldSlateAndWhite_when_read', () => {
    expect(VITE_CONFIG).not.toContain("'#ffffff'")
    expect(VITE_CONFIG).not.toContain("'#0f172a'")
    expect(VITE_CONFIG).not.toContain("'#17181A'")
  })
})
