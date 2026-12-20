import type { TimerMode, TimerPhase } from '../api/timer'

/** Phase colours (design §2.6): focus hema, flow eosin, breaks sage. */
export type PhaseTone = 'hema' | 'eosin' | 'sage'

export function phaseTone(phase: TimerPhase, mode?: TimerMode | null): PhaseTone {
  if (phase !== 'FOCUS') return 'sage'
  return mode === 'FLOW' ? 'eosin' : 'hema'
}

export const toneText: Record<PhaseTone, string> = {
  hema: 'text-hema',
  eosin: 'text-eosin',
  sage: 'text-sage',
}

export const toneBg: Record<PhaseTone, string> = {
  hema: 'bg-hema',
  eosin: 'bg-eosin',
  sage: 'bg-sage',
}

export const toneWash: Record<PhaseTone, string> = {
  hema: 'timer-wash timer-wash-focus',
  eosin: 'timer-wash timer-wash-flow',
  sage: 'timer-wash timer-wash-break',
}
