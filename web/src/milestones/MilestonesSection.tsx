import { ChevronDown, ChevronRight, Plus } from 'lucide-react'
import { useState } from 'react'
import { getErrorMessage } from '../api/client'
import type { ForecastStatus, Milestone } from '../api/milestones'
import type { Project, Task } from '../api/phase1'
import { useMilestonesQuery, useUpdateMilestoneMutation } from '../api/queries'
import { formatWordCount } from '../api/wordCounts'
import { ThinProgressBar } from '../history/WeeklyGoalBar'
import { formatFocusedSeconds, formatShortCalendarDate } from '../lib/date'
import { projectDisplayColor } from '../tasks/projectSwatches'
import { Button } from '../ui/Button'
import { formatMilestoneStatusLine } from './forecast'
import { MilestoneSheet } from './MilestoneSheet'
import { t } from '../i18n'

export interface MilestonesSectionProps {
  project: Project | null
  projects?: Project[]
  openProjectTasks: Task[]
  initialMilestoneId?: string | null
  onInitialMilestoneHandled?: () => void
}

function statusClassName(status: ForecastStatus): string {
  switch (status) {
    case 'OVERDUE':
    case 'BEHIND':
      return 'text-danger'
    case 'AHEAD':
    case 'ON_TRACK':
    case 'COMPLETE':
      return 'text-dab'
    case 'OVER_ESTIMATE':
    case 'NO_ESTIMATE':
    case 'DONE':
      return 'text-ink-soft'
  }
}

function milestoneProgress(milestone: Milestone): { label: string; value: number; max: number } | null {
  const { forecast } = milestone
  const focusedLabel = formatFocusedSeconds(forecast.focusedSeconds) || t('today.zeroMinutes')
  if (milestone.estimateHours !== null) {
    return {
      label: t('milestone.hoursProgress', { focused: focusedLabel, hours: milestone.estimateHours }),
      value: forecast.focusedSeconds,
      max: milestone.estimateHours * 3600,
    }
  }
  if (forecast.basis === 'TASKS' && forecast.remainingSeconds !== null) {
    const totalSeconds = forecast.focusedSeconds + forecast.remainingSeconds
    if (totalSeconds > 0) {
      return {
        label: `${focusedLabel} / ${formatFocusedSeconds(totalSeconds) || t('today.zeroMinutes')}`,
        value: forecast.focusedSeconds,
        max: totalSeconds,
      }
    }
  }
  return null
}

export function MilestonesSection({
  project,
  projects = [],
  openProjectTasks,
  initialMilestoneId,
  onInitialMilestoneHandled,
}: MilestonesSectionProps) {
  const [sheetState, setSheetState] = useState<
    { mode: 'closed' } | { mode: 'create' } | { mode: 'edit'; id: string }
  >({ mode: 'closed' })
  const [dismissedInitialId, setDismissedInitialId] = useState<string | null>(null)
  const [showDone, setShowDone] = useState(false)

  const milestonesQuery = useMilestonesQuery(project?.id ?? null, project ? 'all' : 'open')
  const updateMilestone = useUpdateMilestoneMutation()

  const projectById = new Map(projects.map((item) => [item.id, item]))
  const milestones = milestonesQuery.data ?? []
  const openMilestones = milestones.filter((m) => m.doneAt === null)
  const doneMilestones = project ? milestones.filter((m) => m.doneAt !== null) : []

  const autoOpenMilestone =
    sheetState.mode === 'closed'
    && initialMilestoneId
    && initialMilestoneId !== dismissedInitialId
      ? milestones.find((m) => m.id === initialMilestoneId) ?? null
      : null
  const sheetOpen = sheetState.mode !== 'closed' || autoOpenMilestone !== null
  const editingMilestone =
    sheetState.mode === 'edit'
      ? milestones.find((m) => m.id === sheetState.id) ?? null
      : autoOpenMilestone

  function openCreate() {
    setSheetState({ mode: 'create' })
  }

  function openEdit(milestone: Milestone) {
    setSheetState({ mode: 'edit', id: milestone.id })
  }

  function closeSheet() {
    setSheetState({ mode: 'closed' })
    if (initialMilestoneId) {
      setDismissedInitialId(initialMilestoneId)
      onInitialMilestoneHandled?.()
    }
  }

  const renderMilestoneItem = (milestone: Milestone) => {
    const progress = milestoneProgress(milestone)
    const focusedOnly = formatFocusedSeconds(milestone.forecast.focusedSeconds)
    const isDone = milestone.doneAt !== null
    const milestoneProject = !project ? projectById.get(milestone.projectId) : undefined
    const words = milestone.forecast.words
    return (
      <li key={milestone.id} className="space-y-2 py-3">
        <div className="flex flex-wrap items-baseline justify-between gap-2">
          <div className="flex flex-wrap items-center gap-2">
            <button
              type="button"
              onClick={() => openEdit(milestone)}
              className={[
                'min-h-11 text-left text-[1rem] leading-[1.4] wrap-anywhere hover:underline lg:min-h-0',
                isDone ? 'text-ink-soft line-through' : 'font-semibold text-ink',
              ].join(' ')}
            >
              {milestone.title}
            </button>
            {milestoneProject && (
              <span className="inline-flex items-center gap-1.5 rounded-full border border-line px-2 py-0.5 text-[0.75rem] text-ink-soft">
                <span
                  className="h-2 w-2 shrink-0 rounded-full"
                  style={{ backgroundColor: projectDisplayColor(milestoneProject.color) }}
                  aria-hidden="true"
                />
                <span>{milestoneProject.name}</span>
              </span>
            )}
          </div>
          <time dateTime={milestone.dueOn} className="text-[0.875rem] text-ink-soft">
            {formatShortCalendarDate(milestone.dueOn, true)}
          </time>
        </div>

        {progress ? (
          <div className="space-y-1.5">
            <div
              role="progressbar"
              aria-label={t('milestone.progressOf', { title: milestone.title })}
              aria-valuemin={0}
              aria-valuemax={progress.max}
              aria-valuenow={Math.min(progress.max, progress.value)}
              aria-valuetext={progress.label}
            >
              <ThinProgressBar value={progress.value} max={progress.max} />
            </div>
            <div className="flex items-baseline justify-between gap-2 text-[0.875rem]">
              <span className={statusClassName(milestone.forecast.status)}>
                {formatMilestoneStatusLine(milestone.forecast)}
              </span>
              <span className="duration-num shrink-0 text-ink-soft">{progress.label}</span>
            </div>
          </div>
        ) : (
          <div className="flex items-baseline justify-between gap-2 text-[0.875rem]">
            <span className={statusClassName(milestone.forecast.status)}>
              {formatMilestoneStatusLine(milestone.forecast)}
            </span>
            {focusedOnly && <span className="duration-num shrink-0 text-ink-soft">{focusedOnly}</span>}
          </div>
        )}

        {words && words.latest !== undefined && words.target !== undefined && (
          <p className="duration-num text-[0.875rem] text-ink-soft">
            {t('milestone.words', { latest: formatWordCount(words.latest), target: formatWordCount(words.target) })}
          </p>
        )}

        {milestone.forecast.status === 'COMPLETE' && (
          <div>
            <Button
              variant="ghost"
              disabled={updateMilestone.isPending}
              onClick={() => {
                updateMilestone.mutate({
                  id: milestone.id,
                  version: milestone.version,
                  patch: { done: true },
                })
              }}
            >
              {t('milestone.markDone')}
            </Button>
          </div>
        )}
      </li>
    )
  }

  const sheetProjectId = editingMilestone?.projectId ?? project?.id ?? ''
  const sheetOpenTasks = sheetProjectId
    ? openProjectTasks.filter((task) => task.projectId === sheetProjectId)
    : []

  if (!project && milestonesQuery.isSuccess && openMilestones.length === 0) {
    if (projects.every((item) => item.archived)) return null
    return (
      <p className="muted text-[0.875rem]">
        {t('milestone.pickProject')}
      </p>
    )
  }

  return (
    <section aria-label={t('milestone.sectionTitle')} className="space-y-3 border-t border-b border-line py-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h2 className="text-[1rem] font-semibold text-ink">{t('milestone.sectionTitle')}</h2>
        {project ? (
          <Button variant="ghost" onClick={openCreate}>
            <Plus className="h-4 w-4" aria-hidden="true" />
            <span>{t('milestone.add')}</span>
          </Button>
        ) : (
          <span className="muted text-[0.8125rem]">{t('milestone.pickToAdd')}</span>
        )}
      </div>

      {milestonesQuery.isPending && (
        <p role="status" className="muted">{t('milestone.loading')}</p>
      )}

      {milestonesQuery.isError && (
        <div role="alert" className="space-y-2">
          <p className="error">
            {getErrorMessage(milestonesQuery.error, t('milestone.loadFailed'))}
          </p>
          <Button onClick={() => { void milestonesQuery.refetch() }}>{t('common.retry')}</Button>
        </div>
      )}

      {milestonesQuery.isSuccess && openMilestones.length === 0 && (
        <p className="muted">{t('milestone.noneOpen')}</p>
      )}

      {milestonesQuery.isSuccess && openMilestones.length > 0 && (
        <ul className="divide-y divide-line border-t border-line">
          {openMilestones.map(renderMilestoneItem)}
        </ul>
      )}

      {milestonesQuery.isSuccess && doneMilestones.length > 0 && (
        <div className="space-y-2">
          <button
            type="button"
            aria-expanded={showDone}
            onClick={() => setShowDone((open) => !open)}
            className="inline-flex min-h-11 items-center gap-1.5 text-[0.875rem] font-semibold text-ink-soft hover:text-ink lg:min-h-8"
          >
            {showDone ? (
              <ChevronDown className="h-4 w-4" aria-hidden="true" />
            ) : (
              <ChevronRight className="h-4 w-4" aria-hidden="true" />
            )}
            <span>{t('milestone.done')}</span>
            <span className="duration-num">({doneMilestones.length})</span>
          </button>
          {showDone && (
            <ul className="divide-y divide-line border-t border-line">
              {doneMilestones.map(renderMilestoneItem)}
            </ul>
          )}
        </div>
      )}

      {sheetProjectId && (
        <MilestoneSheet
          open={sheetOpen}
          projectId={sheetProjectId}
          milestone={editingMilestone}
          openProjectTasks={sheetOpenTasks}
          onClose={closeSheet}
        />
      )}
    </section>
  )
}
