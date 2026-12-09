import { useSyncExternalStore, type ReactNode } from 'react'
import { useAccountProfile } from '../account/queries'
import { readWeightUnit, UNITS_STORAGE_KEY } from '../../theme/preferences'
import type { WeightUnit } from './units'

function subscribe(listener: () => void) {
  window.addEventListener(UNITS_STORAGE_KEY, listener)
  window.addEventListener('storage', listener)
  return () => {
    window.removeEventListener(UNITS_STORAGE_KEY, listener)
    window.removeEventListener('storage', listener)
  }
}

export function useWeightUnit(): WeightUnit {
  return useSyncExternalStore(subscribe, readWeightUnit)
}

export default function UnitProvider({ children }: { children: ReactNode }) {
  useAccountProfile()
  return children
}
