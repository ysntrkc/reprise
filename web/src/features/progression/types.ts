export type Rule = 'LINEAR' | 'DOUBLE' | 'TIME' | 'PYRAMID' | 'NONE'
export type MissCause =
  | { type: 'ZERO_SETS' }
  | { type: 'UNCOMPLETED'; setNumber: number }
  | { type: 'SHORT_SETS'; completed: number; target: number }
  | { type: 'REPS_BELOW'; setNumber: number; reps: number | null; target: number }
  | { type: 'DURATION_BELOW'; setNumber: number; seconds: number | null; target: number }
export type Verdict = { kind: 'HIT' } | { kind: 'MISS'; cause: MissCause } | { kind: 'UNJUDGED' }
export type StepSource =
  | { tier: 'RACK'; placeName: string; rung?: { value: number; unit: 'kg' | 'lb' } }
  | { tier: 'LEARNED'; sessions: number }
  | { tier: 'DEFAULT'; equipment: string | null; unit?: 'lb' }
export type Reason =
  | { code: 'LINEAR_UP'; fromKg: number; toKg: number; reps: number; date: string; source: StepSource }
  | { code: 'PYRAMID_UP'; fromKg: number[]; toKg: number[]; reps: number[]; date: string; source: StepSource }
  | { code: 'DOUBLE_REPS_UP'; from: number; to: number; lo: number; hi: number }
  | { code: 'DOUBLE_WEIGHT_UP'; fromKg: number; toKg: number; lo: number; hi: number; source: StepSource }
  | { code: 'TIME_UP'; fromSeconds: number; toSeconds: number }
  | { code: 'HOLD_MISS'; cause: MissCause; streak: number; atFloor?: boolean }
  | { code: 'DELOAD'; from: number; to: number; unit: 'kg' | 's'; source: StepSource | null }
  | { code: 'PYRAMID_DELOAD'; fromKg: number[]; toKg: number[]; source: StepSource | null }
  | { code: 'TOP_OF_RACK'; placeName: string }
  | { code: 'TOP_OF_RANGE_BODYWEIGHT' }
  | { code: 'UNJUDGED' }
  | { code: 'FIRST_TIME' }
  | { code: 'MIXED_WEIGHTS' }
  | { code: 'NO_RULE' }
  | { code: 'REPEATED_EXERCISE' }
export type Evidence = {
  lastSessionDate: string
  countedSets: { reps: number | null; weightKg: number | null; durationSeconds: number | null; completed: boolean }[]
  stepSource: StepSource | null
  missStreak: number
}
export type Prescription = {
  rule: Rule
  weightKg: number | null
  setWeightsKg: number[] | null
  reps: number | null
  durationSeconds: number | null
  reason: Reason
  evidence: Evidence | null
}
