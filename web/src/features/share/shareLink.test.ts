import { describe, expect, it } from 'vitest'
import { absoluteShareUrl, isShareToken, loginPathForShare, sharePath, SHARE_TOKEN, tokenFromPaste } from './shareLink'

const token = 'a'.repeat(41) + '_-'
describe('share links', () => {
  it('should_acceptOnly43Base64urlCharacters', () => {
    expect(SHARE_TOKEN.test(token)).toBe(true)
    expect(isShareToken(token)).toBe(true)
    for (const invalid of [null, undefined, 'a'.repeat(42), 'a'.repeat(44), '+'.repeat(43), '/'.repeat(43)]) {
      expect(isShareToken(invalid)).toBe(false)
      expect(loginPathForShare(invalid)).toBe('/login')
    }
  })
  it('should_buildShareAndLoginPathsAndAbsoluteUrls', () => {
    expect(sharePath(token)).toBe(`/share/${token}`)
    expect(loginPathForShare(token)).toBe(`/login?share=${token}`)
    expect(absoluteShareUrl(sharePath(token))).toBe(`${window.location.origin}/share/${token}`)
  })
})

const pasteCases = [
  { name: 'bareToken', text: token, expected: token },
  { name: 'trimmedToken', text: ` \n${token}\t`, expected: token },
  { name: 'httpsLink', text: `https://app.test/share/${token}`, expected: token },
  { name: 'anyHostWithQueryAndFragment', text: ` https://other.test:8443/share/${token}?from=mail#preview `, expected: token },
  { name: 'uppercaseScheme', text: `HTTPS://app.test/share/${token}`, expected: token },
  { name: 'uppercasePath', text: `https://app.test/SHARE/${token}`, expected: null },
  { name: 'ipv6Host', text: `https://[::1]:8443/share/${token}#preview`, expected: token },
  { name: 'credentialsInUrl', text: `https://user:pass@app.test/share/${token}`, expected: token },
  { name: 'byteOrderMarkWhitespace', text: `\uFEFF ${token} \uFEFF`, expected: token },
  { name: 'invalidPort', text: `https://app.test:65536/share/${token}`, expected: null },
  { name: 'invalidHost', text: `https://bad host/share/${token}`, expected: null },
  { name: 'encodedToken', text: `https://app.test/share/%61${token.slice(1)}`, expected: null },
  { name: 'httpLink', text: `http://app.test/share/${token}`, expected: null },
  { name: 'relativeLink', text: `/share/${token}`, expected: null },
  { name: 'wrongPath', text: `https://app.test/routines/${token}`, expected: null },
  { name: 'extraSegment', text: `https://app.test/share/${token}/more`, expected: null },
  { name: 'trailingSlash', text: `https://app.test/share/${token}/`, expected: null },
  { name: 'shortToken', text: 'a'.repeat(42), expected: null },
  { name: 'invalidLinkToken', text: `https://app.test/share/${'+'.repeat(43)}`, expected: null },
  { name: 'emptyPaste', text: '', expected: null },
  { name: 'plainText', text: 'this is not a link', expected: null },
  { name: 'missingHost', text: `https:///share/${token}`, expected: null },
]

describe('tokenFromPaste', () => {
  it.each(pasteCases)('should_parseTheTokenOrRefuse_when_$name', ({ text, expected }) => {
    // Given / When / Then
    expect(tokenFromPaste(text)).toBe(expected)
  })
})
