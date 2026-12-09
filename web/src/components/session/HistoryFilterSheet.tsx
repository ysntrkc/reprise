import type { RefObject } from 'react'
import type { SessionCriteria } from '../../features/session/history'
import Button from '../ui/Button'
import BottomSheet from '../ui/BottomSheet'
import SessionFilters from './SessionFilters'

type Props = {
  criteria: SessionCriteria
  onChange: (next: SessionCriteria) => void
  returnFocus: RefObject<HTMLButtonElement | null>
  onClose: () => void
}

/** The History filters in a bottom sheet; the controls themselves are `SessionFilters`, unchanged. */
export default function HistoryFilterSheet({ criteria, onChange, returnFocus, onClose }: Props) {
  return <BottomSheet title="Filters" returnFocus={returnFocus} onClose={onClose}
    footer={<Button size="lg" className="w-full" onClick={onClose}>Show sessions</Button>}>
    <SessionFilters criteria={criteria} onChange={onChange} />
  </BottomSheet>
}
