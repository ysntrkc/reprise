import type { ButtonHTMLAttributes, HTMLAttributes, ReactNode } from 'react';

export type ButtonVariant = 'primary' | 'secondary' | 'ghost';
/** One `primary` per screen. `type` defaults to "button" so nothing submits by accident. */
export interface ButtonProps extends ButtonHTMLAttributes<HTMLButtonElement> {
  variant?: ButtonVariant;
  /** `lg` = the 56px footer action (`touch-primary`). */
  size?: 'md' | 'lg';
  children: ReactNode;
}
export declare function Button(props: ButtonProps): JSX.Element;

export interface PanelProps extends HTMLAttributes<HTMLDivElement> {
  as?: 'div' | 'section' | 'li';
  /** The live set / current exercise: `signal-tint` fill and a 4px `signal` edge. One per screen. */
  live?: boolean;
  children: ReactNode;
}
export declare function Panel(props: PanelProps): JSX.Element;

export interface FieldRenderProps { id: string; describedBy: string | undefined }
export interface FieldProps {
  label: string;
  hint?: string;
  error?: string;
  children: (props: FieldRenderProps) => ReactNode;
}
export declare function Field(props: FieldProps): JSX.Element;

export interface NumericFieldProps {
  label: string;
  /** `null` is absent — never zero. */
  value: number | null;
  onValueChange: (value: number | null) => void;
  hint?: string;
  error?: string;
  min?: number;
  max?: number;
  step?: number;
  /** Short unit shown inside the box, e.g. "kg". */
  unit?: string;
  ariaLabel?: string;
}
export declare function NumericField(props: NumericFieldProps): JSX.Element;

export interface EmptyStateProps { title: string; action?: ReactNode }
export declare function EmptyState(props: EmptyStateProps): JSX.Element;

export interface SkeletonProps { label?: string; rows?: number }
export declare function Skeleton(props: SkeletonProps): JSX.Element;

export type PlateMass = '25' | '20' | '15' | '10' | '5' | '2.5' | '1.25';
export interface PlateChipProps { mass: PlateMass | number; count?: number; selected?: boolean; className?: string }
export declare function PlateChip(props: PlateChipProps): JSX.Element;

export declare function parseValue(raw: string): number | null;

export type IconName = 'train' | 'history' | 'exercises' | 'stats' | 'settings' | 'check' | 'plates' | 'timer' | 'offline';
export declare function Icon(props: { name: IconName; size?: number; className?: string }): JSX.Element;

export type SetState = 'done' | 'live' | 'pending';
export interface SetRowProps { index: number; weightKg: number | null; reps: number | null; state?: SetState; onComplete?: () => void; readOnly?: boolean }
export declare function SetRow(props: SetRowProps): JSX.Element;

export interface ExerciseCardSet { weightKg: number | null; reps: number | null; done?: boolean }
export interface ExerciseCardProps { name: string; sets: ExerciseCardSet[]; eyebrow?: string; target?: string; note?: string; live?: boolean; onComplete?: (index: number) => void; onAddSet?: () => void }
export declare function ExerciseCard(props: ExerciseCardProps): JSX.Element;

export interface RestTimerBarProps { remaining: number; total?: number; running?: boolean; next?: string; onAdjust?: (deltaSeconds: number) => void; onStop: () => void; stopLabel?: string }
export declare function RestTimerBar(props: RestTimerBarProps): JSX.Element | null;

export type ChipState = 'USED' | 'CURRENT' | 'NEXT' | 'REACHABLE';
export interface WeightEntryProps { value: number | null; onChange: (value: number | null) => void; label?: string; unit?: string; chips?: { kg: number; state: ChipState }[]; caption?: string; readOnly?: boolean }
export declare function WeightEntry(props: WeightEntryProps): JSX.Element;

export interface PlateCalculatorProps { targetKg: number; barKg?: number; perSide: (PlateMass | number)[]; tray?: (PlateMass | number)[]; remainderKg?: number }
export declare function PlateCalculator(props: PlateCalculatorProps): JSX.Element;

export interface RecordListProps { records: { label: string; meta?: string; value: string | number; unit?: string; href?: string }[]; title?: string; dimmed?: boolean }
export declare function RecordList(props: RecordListProps): JSX.Element | null;

export interface OfflineIndicatorProps { online: boolean; pending: number | undefined }
export declare function OfflineIndicator(props: OfflineIndicatorProps): JSX.Element | null;

export interface NavBarProps { active: string; onSelect?: (id: string) => void; items?: { id: string; label: string; icon?: IconName; href?: string }[] }
export declare function NavBar(props: NavBarProps): JSX.Element;
