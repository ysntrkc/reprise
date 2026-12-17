import { useId } from 'react'
import { TOUCH_MIN_CLASS } from '../../components/ui/touch'
import { muscleLabel } from '../balance/muscles'
import type { MuscleRecovery } from './recovery'
import RecoveryStatus, { STATE_LABELS } from './RecoveryStatus'

const WIDTH = 144
const HEIGHT = 264
const SILHOUETTE = `M61 37 C57 30 55 22 57 15 C59 6 65 3 72 3 C79 3 85 6 87 15 C89 22 87 30 83 37 L83 44
C87 48 94 49 102 52 C110 54 116 61 117 70 C118 77 120 86 123 95 C126 104 126 113 128 122
L133 146 Q138 154 137 160 L134 171 Q132 175 129 172 L130 165 Q125 170 123 168 L121 162 L122 150
C117 140 114 131 111 121 L107 101 L101 88 C100 100 98 109 99 114 C101 126 106 137 104 151
C103 167 96 179 96 190 C96 198 100 205 98 218 C96 232 91 241 92 249 Q96 256 96 258
Q93 263 81 260 Q77 259 79 253 L79 247 C78 234 75 225 76 212 C76 202 80 195 78 186
C76 174 74 166 72 156 C70 166 68 174 66 186 C64 195 68 202 68 212 C69 225 66 234 65 247
L65 253 Q67 259 63 260 Q51 263 48 258 Q48 256 52 249 C53 241 48 232 46 218 C44 205 48 198 48 190
C48 179 41 167 40 151 C38 137 43 126 45 114 C46 109 44 100 43 88 L37 101 L33 121
C30 131 27 140 22 150 L23 162 L21 168 Q19 170 14 165 L15 172 Q12 175 10 171 L7 160 Q6 154 11 146
L16 122 C18 113 18 104 21 95 C24 86 26 77 27 70 C28 61 34 54 42 52 C50 49 57 48 61 44 Z`

// Coordinates are in the frame's viewBox. Art is mirrored; the larger tap pads sit toward
// the available space around it. A precise tap on a painted region always wins over a pad.
type Region = readonly [muscle: string, x: number, y: number, path: string]
const FRONT: readonly Region[] = [
  ['neck', 72, 29, 'M61 37 Q67 41 70 53 Q63 50 58 46 Z'],
  ['shoulders', 120, 70, 'M42 53 Q35 54 31 59 Q27 65 27 75 Q32 71 37 76 Q41 72 43 67 L47 57 Z'],
  ['chest', 72, 77, 'M48 56 Q56 54 62 55 L70 59 L70 76 Q61 82 47 77 Q42 74 43 68 Z'],
  ['biceps', 24, 85, 'M35 76 Q30 73 27 79 L22 99 Q21 104 25 108 Q30 109 33 105 L40 88 Q41 80 35 76 Z'],
  ['forearms', 24, 134, 'M22 105 Q26 110 33 108 L30 124 Q27 135 22 147 L13 145 Q17 129 18 115 Z'],
  ['abdominals', 72, 126, 'M69 80 Q61 83 55 81 Q52 90 53 98 L55 117 Q60 125 70 130 L70 82 Z M52 83 L45 77 Q44 87 46 96 L47 112 L53 117 L51 100 Z'],
  ['abductors', 120, 130, 'M45 115 L52 122 Q47 132 49 145 L49 159 Q43 157 40 146 Q39 135 45 115 Z'],
  ['quadriceps', 24, 180, 'M55 122 Q67 129 63 149 Q59 163 59 181 Q50 185 48 170 Q45 158 47 143 Q49 131 55 122 Z'],
  ['adductors', 72, 175, 'M69 129 L72 139 L69 155 L64 176 L60 180 Q60 162 63 149 Q65 138 69 129 Z'],
  ['calves', 72, 226, 'M49 194 Q53 199 55 204 L61 233 L60 244 L54 245 Q50 225 47 218 Q45 205 49 194 Z'],
]
const BACK: readonly Region[] = [
  ['neck', 72, 29, 'M61 36 Q65 40 71 41 L71 49 L58 47 Z'],
  ['traps', 72, 77, 'M59 47 Q64 46 71 50 L71 86 Q61 71 45 58 Q44 55 45 52 Z'],
  ['shoulders', 120, 70, 'M43 53 Q32 54 28 64 L27 77 Q35 76 39 82 L43 72 L48 61 Z'],
  ['triceps', 24, 80, 'M27 79 Q32 76 38 83 L35 96 Q32 108 25 110 L21 102 Z'],
  ['middle back', 72, 126, 'M48 62 Q59 69 70 86 L69 103 Q60 98 52 88 L43 78 Z'],
  ['forearms', 24, 129, 'M21 106 Q26 111 33 109 Q31 124 23 146 L12 145 Q17 131 18 116 Z'],
  ['lats', 120, 119, 'M44 82 Q54 86 59 97 Q64 106 69 106 L66 119 Q57 120 47 109 Q43 96 44 82 Z'],
  ['lower back', 72, 175, 'M68 103 L71 102 L71 128 Q63 127 56 123 L48 115 L48 109 Q56 116 64 118 Z'],
  ['abductors', 24, 178, 'M46 117 L52 121 Q46 137 46 148 Q41 149 40 144 Q39 132 46 117 Z'],
  ['glutes', 120, 168, 'M53 120 Q63 125 70 131 L71 142 Q68 151 59 152 Q49 152 46 145 Q46 131 53 120 Z'],
  ['hamstrings', 24, 227, 'M43 148 Q56 155 69 146 Q67 161 62 179 L59 187 L50 184 L46 171 Q42 159 43 148 Z'],
  ['calves', 72, 226, 'M51 193 Q55 189 59 194 L64 202 Q70 215 61 238 L57 244 L52 233 Q47 221 46 210 Q46 199 51 193 Z'],
]
const MIRROR = `translate(${WIDTH} 0) scale(-1 1)`
const FRONT_GUIDE = 'M61 24Q65 21 67 24M77 24Q79 21 83 24M71 25l-2 6h4m-5 3h8'
const BACK_GUIDE = 'M61 37q11 6 22 0'

type MapProps = { muscles: readonly MuscleRecovery[]; selected: string; onSelect: (muscle: string) => void }

function BodyView({ view, muscles, selected, onSelect }: MapProps & { view: 'Front' | 'Back' }) {
  const id = useId()
  const parts = (view === 'Front' ? FRONT : BACK).map(([muscle, x, y, path]) => ({
    muscle, x, y, path, state: muscles.find((row) => row.muscle === muscle)!.state,
  }))
  return (
    <figure role="group" aria-label={view} className="mx-auto w-full max-w-[8.25rem]">
      <div className="relative isolate">
        {parts.map(({ muscle, x, y, state }) => <button
          key={muscle} type="button" aria-pressed={selected === muscle}
          aria-label={`${muscleLabel(muscle)}: ${STATE_LABELS[state]}`}
          onClick={() => onSelect(muscle)}
          className={`${TOUCH_MIN_CLASS} absolute z-0 -translate-1/2 focus-visible:z-20`}
          style={{ left: `${x / WIDTH * 100}%`, top: `${y / HEIGHT * 100}%` }}
        />)}
        <svg viewBox={`0 0 ${WIDTH} ${HEIGHT}`} aria-hidden="true" className="pointer-events-none relative z-10 w-full">
          <defs>
            <pattern id={`${id}-RECOVERED`} patternUnits="userSpaceOnUse" width="1" height="1">
              <rect width="1" height="1" className="fill-line-strong" />
            </pattern>
            <pattern id={`${id}-RECOVERING`} patternUnits="userSpaceOnUse" width="5" height="5">
              <rect width="5" height="5" className="fill-raise" />
              <path d="M-1 1L1-1 M-1 6L6-1 M4 6L6 4" className="stroke-ink-dim" />
            </pattern>
            <pattern id={`${id}-FATIGUED`} patternUnits="userSpaceOnUse" width="5" height="5">
              <rect width="5" height="5" className="fill-ink-dim" />
              <circle cx="2.5" cy="2.5" r="1" className="fill-ground" />
            </pattern>
          </defs>
          <path d={SILHOUETTE} className="fill-raise stroke-line-strong" />
          {parts.map(({ muscle, path, state }) => <g
            key={muscle} data-region={muscle} onClick={() => onSelect(muscle)}
            fill={`url(#${id}-${state})`} className="pointer-events-auto cursor-pointer stroke-ground"
          >
            <path d={path} /><path d={path} transform={MIRROR} />
          </g>)}
          {parts.filter(({ muscle }) => muscle === selected).map(({ muscle, path }) => <g
            key={muscle} className="fill-none stroke-accent stroke-2"
          >
            <path d={path} /><path d={path} transform={MIRROR} />
          </g>)}
          <path d={`${view === 'Front' ? FRONT_GUIDE : BACK_GUIDE} M10 155l4-4m120 4-4-4M57 249l-4 6m34-6 4 6`} className="fill-none stroke-line-strong" />
        </svg>
      </div>
      <figcaption className="text-center text-xs text-ink-dim">{view}</figcaption>
    </figure>
  )
}

export default function RecoveryBodyMap(props: MapProps) {
  const picked = props.muscles.find((row) => row.muscle === props.selected)!
  return (
    <section aria-label="Muscle recovery map" className="mb-3 border border-line bg-surface px-1 py-3">
      <div className="mx-auto grid max-w-[20rem] grid-cols-2 gap-1">
        <BodyView {...props} view="Front" />
        <BodyView {...props} view="Back" />
      </div>
      <ul aria-label="Recovery states" className="mt-2 flex flex-wrap justify-center gap-x-3 gap-y-1 text-xs text-ink-dim">
        <li><RecoveryStatus state="RECOVERED" /></li>
        <li><RecoveryStatus state="RECOVERING" /></li>
        <li><RecoveryStatus state="FATIGUED" /></li>
      </ul>
      <p role="status" className="mt-1 text-center text-sm font-semibold">{muscleLabel(picked.muscle)} · {STATE_LABELS[picked.state]}</p>
    </section>
  )
}
