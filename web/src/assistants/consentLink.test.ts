import { describe, expect, test } from 'vitest'
import { consentPath, isConsentId, loginPathFor } from './consentLink'

const VALID_ID = 'AbC-_123456789012345xy'

describe('consentLink', () => {
  test('should_validateExact22CharBase64UrlIds', () => {
    expect(isConsentId(VALID_ID)).toBe(true)
    expect(isConsentId('A'.repeat(21))).toBe(false)
    expect(isConsentId('A'.repeat(23))).toBe(false)
    expect(isConsentId('A'.repeat(21) + '=')).toBe(false)
    expect(isConsentId('../evil')).toBe(false)
    expect(isConsentId('https://evil.example')).toBe(false)
    expect(isConsentId('')).toBe(false)
    expect(isConsentId(null)).toBe(false)
    expect(isConsentId(undefined)).toBe(false)
  })

  test('should_carryOnlyValidatedRequestId_when_buildingLoginPath', () => {
    expect(loginPathFor(VALID_ID)).toBe(`/login?consent=${VALID_ID}`)
    expect(loginPathFor('../evil')).toBe('/login')
    expect(loginPathFor('https://evil.example/oauth')).toBe('/login')
    expect(loginPathFor('')).toBe('/login')
    expect(loginPathFor(null)).toBe('/login')
  })

  test('should_buildConsentPath_when_givenId', () => {
    expect(consentPath(VALID_ID)).toBe(`/oauth/consent?request=${VALID_ID}`)
  })
})
