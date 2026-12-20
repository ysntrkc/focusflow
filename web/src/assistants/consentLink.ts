/** An authorization request id issued by the backend: 16 random bytes as unpadded base64url. */
export const CONSENT_ID = /^[A-Za-z0-9_-]{22}$/

export function isConsentId(value: string | null | undefined): value is string {
  return value != null && CONSENT_ID.test(value)
}

export function consentPath(id: string): string {
  return `/oauth/consent?request=${id}`
}

/** Sign-in path that returns to a consent request; any malformed id is dropped. */
export function loginPathFor(id: string | null | undefined): string {
  return isConsentId(id) ? `/login?consent=${id}` : '/login'
}

/** Full browser navigation to an external OAuth redirect callback. */
export function leaveTo(url: string): void {
  window.location.assign(url)
}
