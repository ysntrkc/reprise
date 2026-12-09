export type PresetId = 'night' | 'day' | 'contrast' | 'late' | 'okabe'

/**
 * Utility names are kept from phase 1 and rebound to Signal roles so existing call sites
 * survive the Signal redesign.
 * Each key is bound to a Signal role (`ground`←`bg`, `raise`←`raised`, `ink`←`text`,
 * `inkDim`←`text-muted`, `inkMute`←`text-subtle`, `accent`/`accentBg`←`signal`, `accentInk`←
 * `signal-ink`, `accentText`←`signal-text`, `accentTint`←`signal-tint`; the rest keep their name).
 * `accent`/`accentBg`/`accentInk` are one idiom in three parts:
 * `background: accentBg; color: accentInk; border-color: accent`.
 */
export type ChromeTokenKey =
  | 'ground'
  | 'surface'
  | 'raise'
  | 'line'
  | 'lineStrong'
  | 'ink'
  | 'inkDim'
  | 'inkMute'
  | 'warn'
  | 'accent'
  | 'accentBg'
  | 'accentInk'
  | 'accentText'
  | 'accentTint'

export type ChromeTokens = Readonly<Record<ChromeTokenKey, string>>

export type PlateMass = '25' | '20' | '15' | '10' | '5' | '2.5' | '1.25'

/** Mass → fill. The label ink is derived, never stored; see `labelInkFor`. */
export type PlateScale = Readonly<Record<PlateMass, string>>

export interface Preset {
  readonly id: PresetId
  /** Shown in the Appearance picker. */
  readonly label: string
  /** The one-phrase reason this preset exists, shown beside its name. */
  readonly note: string
  readonly chrome: ChromeTokens
  readonly plates: PlateScale
}
