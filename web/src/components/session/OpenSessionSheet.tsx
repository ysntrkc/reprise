import { useRef, type RefObject } from 'react'
import BottomSheet from '../ui/BottomSheet'
import Button from '../ui/Button'

type Props = {
  name: string; onResume: () => void; onStartAnyway: () => void
  onClose?: () => void; returnFocus?: RefObject<HTMLButtonElement | null>
}

export default function OpenSessionSheet({ name, onResume, onStartAnyway, onClose, returnFocus }: Props) {
  const fallbackFocus = useRef<HTMLButtonElement>(null)
  return <BottomSheet title={`${name} is still open`} returnFocus={returnFocus ?? fallbackFocus} onClose={onClose ?? (() => {})}
    footer={<div className="flex flex-col gap-3"><Button size="lg" onClick={onResume}>Resume {name}</Button>
      <Button variant="secondary" onClick={onStartAnyway}>Start anyway</Button></div>}>
    {onClose && <Button variant="ghost" onClick={onClose}>Cancel</Button>}
  </BottomSheet>
}
