import { TOUCH_MIN_CLASS } from '../ui/touch'
import { PRESETS, PRESET_IDS } from '../../theme/presets'
import { useThemePreference } from '../../theme/useThemePreference'

/**
 * The colour-profile picker.
 *
 * A native radio group rather than a custom control: it is one choice from six, which is exactly
 * what radios are, and it arrives keyboard-operable and screen-reader-correct for free.
 *
 * The row is a wrapping `<label>` again — a plain `<div>` here would leave only the radio and its
 * short name text clickable, well under the 44px row the touch floor requires. But the name is NOT
 * left to the wrapping label's own text content: an `aria-labelledby` pointing at a name-only span
 * takes precedence over that (per the accname algorithm), so the note stays out of the accessible
 * name. Without it, "Okabe" would announce as "Okabe colourblind-safe plates" and — because
 * "plates" contains "late" — a radio lookup for one preset could match another. The note is still
 * associated, as a description, via `aria-describedby`.
 */
export default function AppearanceSection() {
  const { presetId, choose } = useThemePreference()

  return (
    <section className="mb-6">
      <h2 className="px-5 pb-2 font-condensed text-[13px] font-semibold uppercase tracking-widest text-ink-dim">Appearance</h2>
      <div role="radiogroup" aria-label="Colour profile" className="flex flex-col border-t border-line">
        {PRESET_IDS.map((id) => {
          const preset = PRESETS[id]
          return (
            <label
              key={id}
              className={`grid grid-cols-[24px_minmax(0,1fr)_auto_40px] items-center gap-3 border-b border-line bg-surface px-5 py-3 text-base ${TOUCH_MIN_CLASS}`}
            >
              <input
                type="radio"
                className="size-[22px] accent-accent"
                name="colour-profile"
                value={id}
                checked={presetId === id}
                onChange={() => choose(id)}
                aria-labelledby={`preset-name-${id}`}
                aria-describedby={`preset-note-${id}`}
              />
              <span id={`preset-name-${id}`} className="font-semibold text-ink">
                {preset.label}
              </span>
              <span id={`preset-note-${id}`} className="text-xs text-ink-dim">
                {preset.note}
              </span>
              {/*
                The swatch is the actual decision: the names mean little, and this is the one place
                a preset can be judged without wearing it. Painted from the token table so it can
                never disagree with what choosing it does.
              */}
              <span
                data-preset-swatch={id}
                aria-hidden="true"
                className="h-6 w-10 rounded-control border"
                style={{
                  backgroundColor: preset.chrome.ground,
                  borderColor: preset.chrome.line,
                  color: preset.chrome.ink,
                  boxShadow: `inset -14px 0 0 ${preset.chrome.ink}`,
                }}
              />
            </label>
          )
        })}
      </div>
    </section>
  )
}
