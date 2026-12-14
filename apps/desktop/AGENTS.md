# apps/desktop

## Purpose

The Electron desktop shell: spawns/respawns and supervises the host, tray + Windows notifications (with bot attribution), kill-switch hotkey, and the React UI (front-page Bots inventory, AI setup wizard, per-bot settings/files modal, multi-bot chat, approvals dock, tasks, routines, coding, activity, and settings incl. Vault manager and Skills & plugins).

## Ownership

Electron + React (electron-vite). Frequently intentionally untouched — a zero-diff desktop with typecheck-only gates is a legitimate loop outcome.

## Local Contracts

- Renderer is a single `App.tsx` plus extracted components in `src/renderer/src/components/` (`BotAvatar`, `BotInventory`, `BotWizard`, `BotSettingsModal`, `ModelSelect`, `VaultManager`, `SkillsPlugins`, etc.) — new screens/surfaces go to components, not back into the monolith.
- Host traffic only through the preload bridge (`api.request`, `api.requestDataUrl`, `api.uploadFiles`, `api.downloadFile`, `api.onEvent`); SSE events forwarded over IPC. Never issue raw `fetch()` to localhost from the renderer.
- Styling uses the `styles.css` token system (`--coral`, `--cyan`, `--panel*`, `settings-card`, `btn*`); approval/decision cards always render on pinned surfaces (approval dock / Approvals tab) — collapse logic may never hide them.
- No renderer test infrastructure: gates are `typecheck` + `build` (electron-vite). A zero-diff desktop needs only `tsc --noEmit`.

## Work Guidance

- Extract, don't grow `App.tsx`.
- Streaming text accumulates in `streamingMap` keyed by messageId; `run.finished` triggers `reloadMessages` — the host's persisted rows are the transcript truth.

## Verification

`pnpm --filter @botbuddy/desktop typecheck && pnpm --filter @botbuddy/desktop build`

## Child DOX Index

(none — this is a leaf doc)
