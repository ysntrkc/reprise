import { useRef, useState, type PointerEvent } from 'react'

type Drag = { from: number; insertion: number; pointer: number } | null

export function usePointerReorder(count: number, move: (from: number, to: number) => void) {
  const [drag, setDrag] = useState<Drag>(null)
  const dragRef = useRef<Drag>(null)
  const elements = useRef<(HTMLElement | null)[]>([])
  const updateDrag = (next: Drag) => { dragRef.current = next; setDrag(next) }
  const cancelDrag = () => updateDrag(null)
  const handleProps = (from: number) => ({
    onPointerDown: (event: PointerEvent<HTMLElement>) => {
      if (event.button !== 0) return
      event.currentTarget.setPointerCapture?.(event.pointerId)
      updateDrag({ from, insertion: from, pointer: event.pointerId })
    },
    onPointerMove: (event: PointerEvent<HTMLElement>) => {
      const active = dragRef.current
      if (active == null || event.pointerId !== active.pointer) return
      const insertion = Array.from({ length: count }).findIndex((_block, index) => {
        const rect = elements.current[index]?.getBoundingClientRect()
        return rect != null && event.clientY < rect.top + rect.height / 2
      })
      updateDrag({ ...active, insertion: insertion < 0 ? count : insertion })
    },
    onPointerUp: (event: PointerEvent<HTMLElement>) => {
      const active = dragRef.current
      if (active == null || event.pointerId !== active.pointer) return
      updateDrag(null)
      const to = active.insertion > active.from ? active.insertion - 1 : active.insertion
      if (to !== active.from) move(active.from, to)
      if (event.currentTarget.hasPointerCapture?.(event.pointerId)) event.currentTarget.releasePointerCapture(event.pointerId)
    },
    onPointerCancel: cancelDrag,
    onLostPointerCapture: cancelDrag,
  })
  return { drag, elements, cancelDrag, handleProps }
}
