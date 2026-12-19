# apps/mobile

## Purpose

The Android phone client (Kotlin + Compose, single module `app`, minSdk 34): chat with SSE, approvals/tasks/routines/vault/skills screens, foreground service notifications, in-app updates.

## Ownership

Kotlin/Compose client. UI changes follow `docs/MOBILE_UX_PLAN.md` §5; features go through a canon loop with a plan doc, JVM tests, and a staged release.

## Local Contracts

- **Gradle is serialized**: only one agent runs gradle at a time; gates run from `apps/mobile` with `--rerun-tasks` for test truth.
- **Version**: `versionCode`/`versionName` live in `app/build.gradle.kts` with a comment pinning the last released code. Bump + stage `botbuddy-<code>-<name>.apk` to `Documents\Bot Buddy\apks\` only at a loop's release phase.
- **Tests are pure JVM** (`app/src/test/...`, no Android framework): business logic lives in `data/` classes so it stays unit-testable. House style: `FinalEarlierTest.kt`, `VaultTest.kt`, `ClassificationCacheTest.kt`.
- **Visibility bias**: classification/unavailable/offline failures must never hide content — rows render visible until a confirmed label folds them.
- **Approval/decision cards always render on pinned surfaces** above the composer — collapse/fold logic must never make an ask unreachable (AC-CU-3 pattern).
- **Bottom navigation is exactly 4 tabs** (`Bots · Chat · Tasks · Hub`, landing on `Bots`): new screens live inside a tab as sub-screens — never a fifth tab.
- Secrets, tokens, env values: masked or names-only in UI; never logged; never persisted.
- `X-BB-Device` + Bearer headers ride `ApiClient.request` for every device call; the host allowlist is the security boundary — the phone never assumes a route exists.
- **SSE liveness contract** (2026-12-19 stuck-chat fix): `LiveConnection`'s client carries a 75 s read timeout (`SSE_HEARTBEAT_TIMEOUT_MS`) against the host's 25 s `: hb` frames — never change it back to `readTimeout(0)`, a half-open socket then blocks forever and every run looks endless while HTTP still works. Transcript truth is also defended in depth: the chat screen reloads `/messages` on `ChatStore.runFinishedTick` (bumped per open-session `run.finished`, even when `run.started` was missed) and reconciles pending rows via `AppGraph.reconcileSession` on entry/reconnect.

## Work Guidance

- New screens: destination constant in `Destinations.kt` + `NavTargets.kt` wiring + a branch inside MainActivity's `SaveableStateProvider`; follow the VaultScreen/SkillsScreen sub-screen pattern.
- Pure logic goes in `data/` with JVM tests; Compose stays thin.
- Bottom-safe navigation and the offline/autonomy banners are shell-owned — do not bypass.

## Verification

`./gradlew testReleaseUnitTest --rerun-tasks` and `./gradlew assembleRelease` from `apps/mobile` — full suite green (480+ tests), release build succeeds. Evidence tails with EXIT CODE markers under `.state/evidence/`.

## Child DOX Index

(none — this is a leaf doc)
