# Security policy

## Reporting a vulnerability

Please report security problems privately through GitHub:
**[Report a vulnerability](https://github.com/ysntrkc/reprise/security/advisories/new)** (the repository's *Security* tab →
*Report a vulnerability*). Do not open a public issue for a security problem.

Include what you found, how to reproduce it and what an attacker could do with it. Never include
real API tokens, passwords, or anyone's workout, body-measurement or symptom data; use made-up
values.

You should get a first answer within a week. Reprise is maintained by one person, so a fix may take
longer; you will hear what is planned.

## Supported versions

| Component | Supported |
|---|---|
| Server, web app (PWA) and MCP server | the current `main`, which is what is deployed |
| Android app | the latest release on the [Releases](https://github.com/ysntrkc/reprise/releases) page |

## Scope notes

- Symptom free text is encrypted at the application layer; structured fields are not.
- Personal API tokens and OAuth grants for AI assistants are scoped; symptom access is a separate
  scope that is off by default.
- The Android app installs updates only from this repository's releases, after checking the APK's
  SHA-256 against the release notes, and Android itself refuses an update signed with a different
  key.
