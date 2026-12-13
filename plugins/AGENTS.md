# plugins

## Purpose

The local ZCode plugin `botbuddy-hooks` (the approval bridge) and its marketplace definition (`marketplace.json`, installed from marketplace `botbuddy-local`).

## Ownership

Plugin source + manifest. Installed into the user's ZCode CLI as a trusted local plugin.

## Local Contracts

- `hooks/hooks.json`: PreToolUse matcher `*`, `timeoutMs: 90000`, `onError: deny` (fail-closed).
- `hooks/pretooluse.mjs`: no-ops unless `BOTBUDDY_RUN_ID` is set (normal ZCode sessions are ungated); reads `run\host.json`; POSTs to `/internal/hooks/pretooluse` with an 88 s timeout; any failure → deny.
- The plugin is the ONLY approval path — policy changes never bypass it, and hooks are not tools (they can't be disabled via `--disallowed-tools`).

## Work Guidance

- Changes to hook behavior must keep the fail-closed posture and are contract-level (plan doc) changes.

## Verification

Covered indirectly by host tests (`approvals.test.ts`, policy tests); hook timeouts are exercised by flake-sensitive suites (see `apps/host/AGENTS.md`).

## Child DOX Index

(none — leaf doc)
