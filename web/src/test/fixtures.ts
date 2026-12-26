import { http, HttpResponse } from 'msw'
import type { Milestone, MilestoneForecast } from '../api/milestones'
import type { Project, Task, UserSettings } from '../api/phase1'
import type { TokenPairResponse, UserResponse } from '../api/schema'
import type { Run } from '../api/runs'
import type { SessionResponse, TimerSnapshot } from '../api/timer'
import type { Week } from '../api/week'
import { shiftCalendarDate } from '../lib/date'

export const user: UserResponse = {
  id: 'user-1',
  email: 'deniz@example.com',
  displayName: 'Deniz',
  role: 'USER',
}

export const tokens: TokenPairResponse = {
  accessToken: 'test-access-token',
  expiresIn: 900,
  user,
}

export const defaultSettings: UserSettings = {
  focusMinutes: 25,
  shortBreakMinutes: 5,
  longBreakMinutes: 15,
  longBreakEvery: 4,
  weeklyGoalHours: 10,
  timeZone: 'Europe/Istanbul',
}

export function makeProject(overrides: Partial<Project> = {}): Project {
  return {
    id: '01940000-0000-7000-8000-000000000001',
    name: 'Yüksek lisans tezi',
    color: '#3D3A8C',
    archived: false,
    version: 1,
    createdAt: '2026-12-10T09:00:00Z',
    updatedAt: '2026-12-10T09:00:00Z',
    ...overrides,
  }
}

export function makeTask(overrides: Partial<Task> = {}): Task {
  return {
    id: '01940000-0000-7000-8000-000000000101',
    title: 'Bölüm 3.2 taslağı',
    notes: null,
    projectId: null,
    status: 'TODO',
    nextStep: null,
    link: null,
    dueOn: null,
    focusMinutes: null,
    estimateMinutes: null,
    milestoneId: null,
    resumeNote: null,
    returnLink: null,
    focusedSeconds: 0,
    completedAt: null,
    waitingOn: null,
    followUpOn: null,
    checklist: [],
    tagIds: [],
    version: 1,
    createdAt: '2026-12-14T08:00:00Z',
    updatedAt: '2026-12-14T08:00:00Z',
    ...overrides,
  }
}

export function makeMilestoneForecast(overrides: Partial<MilestoneForecast> = {}): MilestoneForecast {
  return {
    status: 'ON_TRACK',
    basis: 'MILESTONE',
    partial: false,
    focusedSeconds: 0,
    remainingSeconds: 18000,
    demandSeconds: 18000,
    capacitySeconds: 20000,
    gapSeconds: 2000,
    paceSeconds: 18000,
    paceSource: 'GOAL',
    daysLeft: 7,
    linkedTasks: 1,
    openTasks: 1,
    unestimatedOpenTasks: 0,
    overEstimateOpenTasks: 0,
    words: null,
    ...overrides,
  }
}

export function makeMilestone(overrides: Partial<Milestone> = {}): Milestone {
  return {
    id: '01940000-0000-7000-8000-000000000501',
    projectId: '01940000-0000-7000-8000-000000000001',
    title: 'Bölüm 3',
    dueOn: '2026-12-28',
    estimateHours: 10,
    targetWords: null,
    doneAt: null,
    version: 0,
    createdAt: '2026-12-10T09:00:00Z',
    updatedAt: '2026-12-10T09:00:00Z',
    forecast: makeMilestoneForecast(),
    ...overrides,
  }
}

export function makeRun(overrides: Partial<Run> = {}): Run {
  return {
    id: '01940000-0000-7000-8000-000000000701',
    name: 'train-model',
    status: 'SUCCEEDED',
    startedAt: '2026-12-15T06:00:00Z',
    finishedAt: '2026-12-15T08:30:00Z',
    lastHeartbeatAt: '2026-12-15T08:25:00Z',
    projectId: null,
    taskId: null,
    host: 'gpu-box',
    note: null,
    metrics: { val_ssim: 0.71 },
    version: 0,
    createdAt: '2026-12-15T06:00:00Z',
    updatedAt: '2026-12-15T08:30:00Z',
    ...overrides,
  }
}

export function makeWeek(weekStart: string, overrides: Partial<Week> = {}): Week {
  return {
    weekStart,
    focusedSeconds: 0,
    goalSeconds: 36000,
    days: Array.from({ length: 7 }, (_, offset) => ({
      date: shiftCalendarDate(weekStart, offset),
      focusedSeconds: 0,
    })),
    byProject: [],
    byTag: [],
    tasksDone: [],
    waitingOn: [],
    resumeNotes: [],
    wordCounts: [],
    markdown: '',
    ...overrides,
  }
}

export function makeTimerSnapshot(overrides: Partial<TimerSnapshot> = {}): TimerSnapshot {
  return {
    version: 1,
    status: 'IDLE',
    phase: 'FOCUS',
    mode: 'TIMED',
    sessionId: null,
    taskId: null,
    startedAt: null,
    endsAt: null,
    pausedRemainingSeconds: null,
    pausedRemainingMillis: null,
    focusedSeconds: 0,
    cycleIndex: 0,
    suggestedNextPhase: 'FOCUS',
    suggestedBreakSeconds: null,
    lastCompletedSessionId: null,
    segments: [],
    segmentStartedAt: null,
    intent: null,
    longBreakEvery: null,
    lastFocusedAt: null,
    serverTime: new Date().toISOString(),
    ...overrides,
  }
}

export function makeSession(overrides: Partial<SessionResponse> = {}): SessionResponse {
  return {
    id: '01940000-0000-7000-8000-000000000901',
    startedAt: '2026-12-15T07:00:00Z',
    endedAt: '2026-12-15T07:25:00Z',
    outcome: 'COMPLETED',
    mode: 'TIMED',
    intent: null,
    resumeNote: null,
    returnLink: null,
    rating: null,
    distractions: null,
    focusedSeconds: 1500,
    segments: [
      {
        taskId: '01940000-0000-7000-8000-000000000101',
        startedAt: '2026-12-15T07:00:00Z',
        endedAt: '2026-12-15T07:25:00Z',
      },
    ],
    version: 0,
    attendedUntil: null,
    overlaps: false,
    source: 'LIVE',
    ...overrides,
  }
}

export function createIdleEventsResponse(snapshot: TimerSnapshot = makeTimerSnapshot()): Response {
  const encoder = new TextEncoder()
  const stream = new ReadableStream<Uint8Array>({
    start(controller) {
      controller.enqueue(encoder.encode(`event: timer\ndata: ${JSON.stringify(snapshot)}\n\n`))
    },
  })
  return new Response(stream, {
    status: 200,
    headers: { 'Content-Type': 'text/event-stream' },
  })
}

export function defaultTimerHandlers(snapshotOverrides: Partial<TimerSnapshot> = {}) {
  return [
    http.get(apiUrl('/timer'), () => HttpResponse.json(makeTimerSnapshot(snapshotOverrides))),
    http.get(apiUrl('/events'), () => createIdleEventsResponse(makeTimerSnapshot(snapshotOverrides))),
    http.post(apiUrl('/timer/presence'), () => new HttpResponse(null, { status: 204 })),
    http.get(apiUrl('/sessions'), () => HttpResponse.json([])),
    http.get(apiUrl('/milestones'), () => HttpResponse.json([])),
    http.get(apiUrl('/runs'), () => HttpResponse.json([])),
    http.get(apiUrl('/insights'), () =>
      HttpResponse.json({
        heatmap: [],
        weeks: [],
        byProject: [],
        estimateAccuracy: null,
      }),
    ),
    http.get(apiUrl('/projects/:id/word-counts'), ({ params }) =>
      HttpResponse.json({
        projectId: String(params.id),
        points: [],
        baselineBeforeFrom: null,
        change: null,
      }),
    ),
  ]
}

export function apiUrl(path: string) {
  return `${window.location.origin}/api/v1${path}`
}
