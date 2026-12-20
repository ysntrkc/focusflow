import { useId, useState, type ReactNode } from 'react'
import { Link } from 'react-router'
import { getErrorMessage } from '../api/client'
import { useTodayDate, useWeekQuery } from '../api/queries'
import type { Week } from '../api/week'
import { formatWordCount, formatWordDelta } from '../api/wordCounts'
import { ThinProgressBar, WeeklyGoalBar } from '../history/WeeklyGoalBar'
import {
  formatCalendarDateHeading,
  formatShortCalendarDate,
  formatFocusedSeconds,
  safeExternalHref,
  shiftCalendarDate,
  weekStartDate,
} from '../lib/date'
import { formatTaskProgress, formatWeekEstimateAccuracy } from '../milestones/forecast'
import { writeClipboardText } from '../native'
import { Button } from '../ui/Button'
import { ExternalAnchor } from '../ui/ExternalLink'

function SummaryRows({ title, empty, children }: {
  title: string
  empty?: string
  children?: ReactNode
}) {
  const titleId = useId()
  return (
    <section aria-labelledby={titleId} className="space-y-2">
      <h2 id={titleId}>{title}</h2>
      {empty ? <p className="muted">{empty}</p> : (
        <ul className="divide-y divide-line border-y border-line">{children}</ul>
      )}
    </section>
  )
}

function Hours({ seconds }: { seconds: number }) {
  // Same units as the weekly total ("3 dk", "1 sa 20 dk"): tenths of an hour hide short sessions.
  return <span className="duration-num shrink-0 text-dab">{formatFocusedSeconds(seconds) || '0 dk'}</span>
}

function WeekSummary({ week }: { week: Week }) {
  const [copy, setCopy] = useState<{ markdown: string; status: 'copying' | 'copied' | 'error' } | null>(null)
  const maxDailySeconds = Math.max(0, ...week.days.map((day) => day.focusedSeconds ?? 0))
  const estimateAccuracy = formatWeekEstimateAccuracy(week.tasksDone)
  const copyStatus = copy?.markdown === week.markdown ? copy.status : null
  if (copy && copy.status !== 'copying' && copy.markdown !== week.markdown) setCopy(null)

  async function copyMarkdown() {
    const { markdown } = week
    setCopy({ markdown, status: 'copying' })
    try {
      await writeClipboardText(markdown)
      setCopy({ markdown, status: 'copied' })
    } catch {
      setCopy({ markdown, status: 'error' })
    }
  }

  return (
    <>
      <WeeklyGoalBar label="Haftalık odak" focusedSeconds={week.focusedSeconds} goalSeconds={week.goalSeconds} />
      {estimateAccuracy && <p className="muted">{estimateAccuracy}</p>}

      <SummaryRows title="Günler">
        {week.days.map((day, index) => {
          const date = day.date ?? shiftCalendarDate(week.weekStart, index)
          const seconds = day.focusedSeconds ?? 0
          return (
            <li key={date} className="space-y-2 py-3">
              <div className="flex items-baseline justify-between gap-3">
                <time dateTime={date}>{formatCalendarDateHeading(date)}</time>
                <Hours seconds={seconds} />
              </div>
              <ThinProgressBar value={seconds} max={maxDailySeconds} />
            </li>
          )
        })}
      </SummaryRows>

      <SummaryRows title="Projelere göre" empty={week.byProject.length === 0 ? 'Bu hafta odak süresi kaydedilmedi.' : undefined}>
        {week.byProject.map((project) => (
          <li key={project.projectId ?? 'unassigned'} className="flex items-baseline justify-between gap-3 py-2.5">
            <span className="min-w-0 wrap-anywhere">{project.name}</span>
            <Hours seconds={project.seconds ?? 0} />
          </li>
        ))}
      </SummaryRows>

      <SummaryRows title="Etiketlere göre" empty={week.byTag.length === 0 ? 'Bu hafta etiketli odak süresi yok.' : undefined}>
        {week.byTag.map((tag, index) => (
          <li key={tag.tagId ?? index} className="flex items-baseline justify-between gap-3 py-2.5">
            <span className="min-w-0 wrap-anywhere">{tag.name}</span>
            <Hours seconds={tag.seconds ?? 0} />
          </li>
        ))}
      </SummaryRows>

      {week.wordCounts && week.wordCounts.length > 0 && (
        <SummaryRows title="Yazım">
          {week.wordCounts.map((item) => (
            <li key={item.projectId} className="flex flex-wrap items-baseline justify-between gap-3 py-2.5">
              <span className="min-w-0 wrap-anywhere">{item.name}</span>
              <span className="duration-num shrink-0 text-dab">
                {formatWordDelta(item.delta ?? 0, Boolean(item.fromFirst))}
                {' '}
                <span className="text-ink-soft">({formatWordCount(item.latestWords ?? 0)})</span>
              </span>
            </li>
          ))}
        </SummaryRows>
      )}

      <SummaryRows title="Tamamlanan görevler" empty={week.tasksDone.length === 0 ? 'Bu hafta tamamlanan görev yok.' : undefined}>
        {week.tasksDone.map((task, index) => {
          const progress = formatTaskProgress(task.focusedSeconds ?? 0, task.estimateMinutes ?? null)
          return (
            <li key={task.id ?? index} className="flex items-baseline justify-between gap-3 py-2.5">
              <span className="min-w-0 wrap-anywhere">{task.title}</span>
              {progress && <span className="duration-num shrink-0 text-dab">{progress}</span>}
            </li>
          )
        })}
      </SummaryRows>

      <SummaryRows title="Bekleniyor" empty={week.waitingOn.length === 0 ? 'Takip edilecek görev yok.' : undefined}>
        {week.waitingOn.map((task, index) => (
          <li key={task.id ?? index} className="space-y-1 py-2.5 wrap-anywhere">
            <p className="font-semibold">{task.title}</p>
            {task.waitingOn && <p className="muted">{task.waitingOn}</p>}
            {task.followUpOn && (
              <p className="muted">
                takip: <time dateTime={task.followUpOn}>
                  {formatShortCalendarDate(task.followUpOn, task.followUpOn.slice(0, 4) !== week.weekStart.slice(0, 4))}
                </time>
              </p>
            )}
          </li>
        ))}
      </SummaryRows>

      <SummaryRows title="Kaldığın yer" empty={week.resumeNotes.length === 0 ? 'Bu haftaya ait dönüş notu yok.' : undefined}>
        {week.resumeNotes.map((note, index) => {
          const href = safeExternalHref(note.returnLink)
          return (
            <li key={note.taskId ?? index} className="space-y-1 py-2.5 wrap-anywhere">
              <p className="font-semibold">{note.title}</p>
              {note.resumeNote && <p className="whitespace-pre-wrap">{note.resumeNote}</p>}
              {href ? (
                <ExternalAnchor className="inline-flex min-h-11 items-center text-[0.875rem] lg:min-h-9" href={href}>
                  Dönüş bağlantısı
                </ExternalAnchor>
              ) : note.returnLink && <p className="muted">{note.returnLink}</p>}
            </li>
          )
        })}
      </SummaryRows>

      <div className="flex flex-wrap items-center gap-3">
        <Button variant="primary" disabled={copy?.status === 'copying'} onClick={() => { void copyMarkdown() }}>
          Markdown'u kopyala
        </Button>
        <p role="status" className="muted">{copyStatus === 'copied' ? 'Kopyalandı' : ''}</p>
        {copyStatus === 'error' && (
          <p role="alert" className="error">Markdown kopyalanamadı. Pano iznini kontrol edip tekrar dene.</p>
        )}
      </div>
    </>
  )
}

export function WeekPage() {
  const { date, settings } = useTodayDate()
  const currentWeek = weekStartDate(date)
  const [selectedWeek, setSelectedWeek] = useState<string | null>(null)
  const weekStart = currentWeek ? selectedWeek ?? currentWeek : ''
  const week = useWeekQuery(weekStart)
  const error = settings.error ?? week.error

  return (
    <div className="space-y-7">
      <header className="space-y-3">
        <h1>Haftalık özet</h1>
        <Link to="/history" className="inline-flex min-h-11 items-center text-[0.875rem] font-semibold lg:min-h-9">
          Geçmiş
        </Link>
        {weekStart && (
          <>
            <p className="muted" aria-live="polite">
              {formatShortCalendarDate(weekStart, true)} – {formatShortCalendarDate(shiftCalendarDate(weekStart, 6), true)}
            </p>
            <div role="group" aria-label="Hafta seç" className="flex flex-wrap items-center gap-2">
              <Button onClick={() => setSelectedWeek(shiftCalendarDate(weekStart, -7))}>Önceki</Button>
              <Button onClick={() => setSelectedWeek(null)} disabled={weekStart === currentWeek}>Bu hafta</Button>
              <Button onClick={() => setSelectedWeek(shiftCalendarDate(weekStart, 7))}>Sonraki</Button>
            </div>
          </>
        )}
      </header>

      {!error && (settings.isPending || week.isPending) && <p role="status" className="muted">Haftalık özet yükleniyor…</p>}
      {error && (
        <div className="space-y-2">
          <p role="alert" className="error">
            {getErrorMessage(error, 'Haftalık özet yüklenemedi. Tekrar dene.')}
          </p>
          <Button onClick={() => { void (settings.isError ? settings.refetch() : week.refetch()) }}>
            Tekrar dene
          </Button>
        </div>
      )}
      {week.data && <WeekSummary key={weekStart} week={week.data} />}
    </div>
  )
}
