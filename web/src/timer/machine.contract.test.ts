import { readdirSync, readFileSync } from 'node:fs'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { describe, expect, test } from 'vitest'
import type { TimerCommand } from '../api/timer'
import {
  applyTimerCommandLocal,
  expireTimer,
  initialTimerState,
  parseInstant,
  seenAt,
  snapshotAt,
  type StoredSession,
} from './machine'

interface ContractStep {
  at: string
  command?: TimerCommand
  expire?: boolean
  presence?: boolean
  expect: Record<string, unknown>
}

const currentDir = dirname(fileURLToPath(import.meta.url))
const contractDir = resolve(currentDir, '../../../contract/timer')
const caseFiles = readdirSync(contractDir)
  .filter((name) => name.endsWith('.json'))
  .sort()

function assertExpected(actual: unknown, expected: unknown, path: string): void {
  if (expected !== null && typeof expected === 'object' && !Array.isArray(expected)) {
    expect(actual, path).not.toBeNull()
    expect(typeof actual, path).toBe('object')
    const actualRecord = actual as Record<string, unknown>
    for (const [key, value] of Object.entries(expected as Record<string, unknown>)) {
      assertExpected(actualRecord[key], value, `${path}.${key}`)
    }
    return
  }

  if (Array.isArray(expected)) {
    expect(Array.isArray(actual), path).toBe(true)
    const actualArr = actual as unknown[]
    expect(actualArr.length, path).toBe(expected.length)
    for (let i = 0; i < expected.length; i += 1) {
      assertExpected(actualArr[i], expected[i], `${path}[${i}]`)
    }
    return
  }

  expect(actual, path).toEqual(expected)
}

describe('TimerStateMachine contract cases', () => {
  test('discovers all contract/timer/*.json files', () => {
    expect(caseFiles.length).toBeGreaterThan(0)
  })

  test.each(caseFiles)('matches contract/timer/%s', (fileName) => {
    const raw = readFileSync(join(contractDir, fileName), 'utf-8')
    const steps = JSON.parse(raw) as ContractStep[]

    let state = initialTimerState()
    const applied: string[] = []
    const appliedSet = new Set<string>()

    for (let index = 0; index < steps.length; index += 1) {
      const step = steps[index]!
      const nowMs = parseInstant(step.at)
      const stored: StoredSession[] = []

      const expiry = expireTimer(state, nowMs)
      state = expiry.state
      if (expiry.storedSession) {
        stored.push(expiry.storedSession)
      }

      let statusCode = step.presence ? 204 : 200
      let code: string | undefined
      if (step.command || step.presence) {
        state = seenAt(state, nowMs)
      }

      if (step.command) {
        if (!appliedSet.has(step.command.commandId)) {
          const result = applyTimerCommandLocal(state, step.command, nowMs, 4)
          state = result.state
          if (result.decision === 'CONFLICT') {
            statusCode = 409
          } else if (result.decision === 'APPLIED') {
            applied.push(step.command.commandId)
            appliedSet.add(step.command.commandId)
            if (applied.length > 200) {
              const oldest = applied.shift()
              if (oldest) appliedSet.delete(oldest)
            }
          } else if (result.decision !== 'UNCHANGED') {
            statusCode = 422
            code = result.decision
          }
          if (result.storedSession) {
            stored.push(result.storedSession)
          }
        }
      }

      const actual = {
        ...snapshotAt(state, nowMs),
        statusCode,
        code,
        storedSessions: stored,
      }

      assertExpected(actual, step.expect, `${fileName}, step ${index + 1}`)
    }
  })
})
