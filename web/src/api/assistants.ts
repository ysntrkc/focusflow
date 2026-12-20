import { apiRequest } from './client'
import type { components } from './types'
import { t } from '../i18n'

type Schemas = components['schemas']

export type AuthorizationRequest = Schemas['AuthorizationRequestResponse']
export type ApproveAuthorizationRequest = Schemas['ApproveRequest']
export type ConsentRedirect = Schemas['ConsentRedirectResponse']
export type OAuthGrant = Schemas['GrantResponse']
export type ApiToken = Schemas['ApiToken']
export type CreateApiTokenRequest = Schemas['CreateApiTokenRequest']
export type CreatedApiToken = Schemas['CreatedApiToken']

export const PERSONAL_TOKEN_PREFIX = 'ff_pat_'

const oauthRequestPath = (id: string) => `/oauth/requests/${encodeURIComponent(id)}`

export function getAuthorizationRequest(id: string, signal?: AbortSignal) {
  return apiRequest<AuthorizationRequest>(oauthRequestPath(id), { signal })
}

async function requestConsentRedirect(path: string, body?: ApproveAuthorizationRequest): Promise<string> {
  const response = await apiRequest<ConsentRedirect>(path, {
    method: 'POST',
    ...(body ? { body } : {}),
  })
  if (!response.redirectTo) {
    throw new Error(t('common.consentNoRedirect'))
  }
  return response.redirectTo
}

export function approveAuthorizationRequest(id: string, scopes: ApproveAuthorizationRequest['scopes']) {
  return requestConsentRedirect(`${oauthRequestPath(id)}/approve`, { scopes })
}

export function denyAuthorizationRequest(id: string) {
  return requestConsentRedirect(`${oauthRequestPath(id)}/deny`)
}

export function listOAuthGrants(signal?: AbortSignal) {
  return apiRequest<OAuthGrant[]>('/oauth/grants', { signal })
}

export function revokeOAuthGrant(id: string) {
  return apiRequest<void>(`/oauth/grants/${encodeURIComponent(id)}`, { method: 'DELETE' })
}

export function listApiTokens(signal?: AbortSignal) {
  return apiRequest<ApiToken[]>('/api-tokens', { signal })
}

export function createApiToken(body: CreateApiTokenRequest) {
  return apiRequest<CreatedApiToken>('/api-tokens', { method: 'POST', body })
}

export function revokeApiToken(id: string) {
  return apiRequest<void>(`/api-tokens/${encodeURIComponent(id)}`, { method: 'DELETE' })
}
