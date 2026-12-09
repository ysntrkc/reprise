export const BODY_REGIONS = [
  'HEAD', 'NECK',
  'SHOULDER_LEFT', 'SHOULDER_RIGHT',
  'UPPER_ARM_LEFT', 'UPPER_ARM_RIGHT',
  'ELBOW_LEFT', 'ELBOW_RIGHT',
  'FOREARM_LEFT', 'FOREARM_RIGHT',
  'WRIST_HAND_LEFT', 'WRIST_HAND_RIGHT',
  'CHEST', 'ABDOMEN', 'UPPER_BACK', 'LOWER_BACK',
  'HIP_LEFT', 'HIP_RIGHT',
  'GLUTE_LEFT', 'GLUTE_RIGHT',
  'THIGH_LEFT', 'THIGH_RIGHT',
  'KNEE_LEFT', 'KNEE_RIGHT',
  'CALF_LEFT', 'CALF_RIGHT',
  'ANKLE_FOOT_LEFT', 'ANKLE_FOOT_RIGHT',
  'OTHER',
] as const

export type BodyRegion = typeof BODY_REGIONS[number]

export function regionLabel(value: string): string {
  if (!BODY_REGIONS.includes(value as BodyRegion)) return value
  if (value === 'OTHER') return 'Other'
  const side = value.endsWith('_LEFT') ? 'Left ' : value.endsWith('_RIGHT') ? 'Right ' : ''
  const part = value.replace(/_(LEFT|RIGHT)$/, '').toLowerCase().replaceAll('_', ' ')
  return (side + part).replace(/^./, (letter) => letter.toUpperCase())
}
