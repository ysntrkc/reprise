# Reprise documentation

Grouped by what you are trying to do. The root [README](../README.md) has the product overview;
[CLAUDE.md](../CLAUDE.md) is the engineering brief (conventions, commands, test gates) for anyone
changing code, human or assistant.

## Use and self-host Reprise

| Document | Read it when |
|---|---|
| [Requirements](reprise-requirements.md) | You want to know what Reprise does: features, business rules, privacy controls and what is out of scope |
| [Environment and Configuration](reprise-environment-config.md) | You run Reprise locally or in production: profiles, properties, every environment variable, the local development stack |
| [CI/CD](reprise-cicd.md) | You deploy it: images, the production Compose stack, Caddy, secrets, backups and restores, Android releases |

## Integrate with Reprise

| Document | Read it when |
|---|---|
| [API Endpoints](reprise-api-endpoints.md) | You call the REST API: every route, payloads, errors, sync protocol, OAuth endpoints |
| [OpenAPI document](openapi.json) | You generate a client; all three clients (web, MCP, Android) are generated from it |
| [MCP Server](reprise-mcp-server.md) | You connect an AI assistant: hosted and local setup, scopes, tools and their previews |

## Contribute

| Document | Read it when |
|---|---|
| [Specification](reprise-specification.md) | You need the architecture: layers, patterns, security, the PWA modules and the Android app |
| [Database Schema](reprise-database-schema.md) | You change persistence: tables, indexes, migrations, retention and purge jobs |
| [Folder Structure](reprise-folder-structure.md) | You add a class or file and need to know where it belongs and what to call it |
| [Testing Strategy](reprise-testing-strategy.md) | You write or run tests: the pyramid, fixtures, coverage gates, e2e and Android journeys |
| [Toolchain](reprise-toolchain.md) | You set up a machine or chase an IDE or build warning: JDK, Android SDK, PostgreSQL 18 |
| [Shared rule cases](../contract/README.md) | You change a rule both clients implement; the cases in `contract/` pin web and Android to the same behaviour |
| [Design system](design-system/README.md) | You build UI: the Signal tokens, type, colour, assets and component previews |

A newcomer's reading order: Requirements → Specification → Database Schema → API Endpoints →
Folder Structure.
