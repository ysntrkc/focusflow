import type { components } from './types'

type Schemas = components['schemas']

export type UserResponse = Schemas['UserResponse']
export type Role = UserResponse['role']
export type TokenPairResponse = Schemas['TokenPairResponse']
export type InviteResponse = Schemas['InviteResponse']
export type InviteSummaryResponse = Schemas['InviteSummaryResponse']
export type InviteStatus = InviteSummaryResponse['status']

export interface ProblemDetail {
  code?: string
  title?: string
  detail?: string
  status?: number
  errors?: { field: string; message: string }[]
  traceId?: string
  serverVersion?: number
}
