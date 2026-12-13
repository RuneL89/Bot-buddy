# apps/desktop

## Purpose

The Electron desktop shell: spawns/respawns and supervises the host, tray + Windows notifications, kill-switch hotkey, and the React chat UI (chat, approvals dock, tasks, settings incl. Vault manager and Skills & plugins).

## Ownership

Electron + React (electron-vite). Frequently intentionally untouched — a zero-diff desktop with typecheck-only gates is a legitimate loop outcome.

## Local Contracts

- Renderer is a single `App.tsx` plus extracted components in `src/renderer/src/components/` — new screens/surfaces go to components, not back into the monolith.
- Host traffic only through the preload bridge (`api.request`, `api.onEvent`); SSE events forwarded over IPC.
- Styling uses the `styles.css` token system (`--coral`, `--cyan`, `--panel*`, `settings-card`, `btn*`); approval/decision cards always render on pinned surfaces (approval dock / Approvals tab) — collapse logic may never hide them.
- No renderer test infrastructure: gates are `typecheck` + `build` (electron-vite). A zero-diff desktop needs only `tsc --noEmit`.

## Work Guidance

- Extract, don't grow `App.tsx`.
- Streaming text accumulates in `streamingMap` keyed by messageId; `run.finished` triggers `reloadMessages` — the host's persisted rows are the transcript truth.

## Verification

`pnpm --filter @botbuddy/desktop typecheck && pnpm --filter @botbuddy/desktop build`

## Child DOX Index

(none — this is a leaf doc)
