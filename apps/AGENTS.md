# apps

## Purpose

The three Bot Buddy clients: `host` (local Fastify service — the brain's backbone), `desktop` (Electron shell + chat UI), `mobile` (Android phone client). Pnpm workspace members — always build/test through filters.

## Ownership

- `apps/host` — deterministic Node/TS service; changes go through the canon loop (plan doc → implementer → cold verifier).
- `apps/desktop` — Electron/React; often intentionally untouched (zero-diff typecheck-only gates are legitimate).
- `apps/mobile` — Kotlin + Compose; gradle invocations must be serialized across agents.

## Local Contracts

- Build/test via `pnpm --filter @botbuddy/<name> <script>`; never bare `npm`/`yarn`.
- `apps/host` runs on system Node 24 with built-in `node:sqlite`.
- `apps/mobile` is a single Gradle module (`apps/mobile/app`), minSdk 34, release-signed via `apps/mobile/keystore/` (gitignored).
- Cross-cutting repo rules (never commit the D-V8 trio, no secrets in logs, canon-loop discipline) live in the root AGENTS.md.

## Work Guidance

- Host route/store/policy work and phone UI work are separate territories — parallel implementers must stay on their declared side of `apps/host` vs `apps/mobile`.
- Desktop changes require a stated reason; "desktop untouched" is the default posture for phone/host features.

## Verification

- Host: `pnpm --filter @botbuddy/host typecheck && pnpm --filter @botbuddy/host test`
- Desktop: `pnpm --filter @botbuddy/desktop typecheck && pnpm --filter @botbuddy/desktop build`
- Mobile: `./gradlew testReleaseUnitTest --rerun-tasks && ./gradlew assembleRelease` (from `apps/mobile`)

## Child DOX Index

- `apps/host/AGENTS.md` — the Fastify host service: store, routes, policy, tailnet, runner, classifier.
- `apps/mobile/AGENTS.md` — the Android client: Compose UI, JVM tests, release staging.
- `apps/desktop/AGENTS.md` — the Electron shell: renderer chat, tray, notifications, host lifecycle.
