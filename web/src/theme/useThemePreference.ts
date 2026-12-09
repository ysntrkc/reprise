import { useCallback, useState } from 'react'
import { readStoredPreset, selectPreset } from './apply'
import { readEffortEnabled, setEffortEnabled } from './preferences'
import type { PresetId } from './types'

/**
 * The preferences are device-local and single-writer — one Settings screen, no sync path, no
 * cross-tab requirement — so component state over the storage read is the whole mechanism. There
 * is no context provider because there is nothing to provide: the paint happens through
 * `data-theme` on `<html>`, not through React.
 */
export function useThemePreference(): {
  presetId: PresetId
  choose: (id: PresetId) => void
} {
  const [presetId, setPresetId] = useState<PresetId>(readStoredPreset)

  const choose = useCallback((id: PresetId) => {
    selectPreset(id)
    setPresetId(id)
  }, [])

  return { presetId, choose }
}

export function useEffortPreference(): {
  enabled: boolean
  setEnabled: (value: boolean) => void
} {
  const [enabled, setEnabledState] = useState<boolean>(readEffortEnabled)

  const setEnabled = useCallback((value: boolean) => {
    setEffortEnabled(value)
    setEnabledState(value)
  }, [])

  return { enabled, setEnabled }
}
