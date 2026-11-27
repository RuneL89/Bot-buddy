# Phase 0 spike — evidence and verdict

Date: 2026-11-26
Scope: headless ZCode, stream-json, sessions, hooks/approval bridge, Chrome CDP, desktop capture, REA.
Status: **conditional GO** — the critical gates pass; ArtCraft/Google/payment gates are deferred to their build phases (P3/P4/P7) because they require product code or owner consent.

## Verdict summary

| Gate | Result | Evidence |
|---|---|---|
| G0.1 CLI/runtime | PASS | `node zcode.cjs version` → `0.18.0` (CLI; desktop app 4.0.0). Node v24.22.1. `--help` captured. |
| G0.2 stream-json | PASS | 20-event NDJSON corpus captured; `result`, `model.streaming`, `tool.updated`, `turn.completed` shapes known. |
| G0.3 session/resume | PASS | `sess_be39…` captured; `--resume` returned `PONG` with context retained. |
| G0.4 hook trust | PARTIAL → WORKAROUND | Workspace hooks are compiled off in this CLI build (`workspace_hooks_feature_disabled`), even after `hooks trust grant`. **Plugin hooks run.** Installed local plugin `botbuddy-hooks@botbuddy-local` and verified it blocks/permits. |
| G0.5 PreToolUse contract | PASS | Plugin hook `deny` blocked Bash with the exact reason; `allow` let Read return file contents; `onError: deny` blocked when the hook crashed. |
| G0.6 approval bridge | PASS | Host approval card created for an A4 Bash write; API approval executed it and created `gate_test.txt`; deny path blocked creation entirely. Late-approval resume is implemented in the host (re-verify in P2). |
| G0.7 MCP precedence | DEFERRED (P1/P7) | User-scope precedence documented; server registration happens in P1/P3/P7. |
| G0.8 ArtCraft | DEFERRED (P7) | Root reconfiguration and five-app read-back happen in P7. |
| G0.9 Chrome CDP | PASS | Chrome 157 launched with `--user-data-dir` + `--remote-debugging-port`; `/json/version` returned the CDP websocket. |
| G0.10 desktop capture | PARTIAL | PowerShell `CopyFromScreen` produced a 180 KB PNG. Input/stop tests move to P5. |
| G0.11 Google OAuth | DEFERRED (P3) | Owner consent required; mock flow + real Personal-mode client built in P3. |
| G0.12 REA | PARTIAL | `npx -y rea-agents@6.10.1 --version` → `6.10.1`; registration/teardown in P9. |
| G0.13 model selection | PASS (fallback) | No `--model`; provider default resolved to `deepseek-flash` (`modelSelection` in `turn.started`). Per-bot model is not available; global default documented. |
| G0.14 payment mock | DEFERRED (P4) | Token/CVV mechanics built with the browser server. |
| G0.15 deny classifier | BUILT | `packages/shared/src/action-classes.ts`; tests in P2. |

## Critical finding: workspace hooks are disabled

`zcode hooks trust status` reports `trusted_persistent`, but the runtime logs
`workspace_hook.feature_disabled` / `workspace_hooks_feature_disabled` and skips the hook.
Plugin hooks are active (the official `design` plugin's SessionStart hook runs), so the approval
bridge is packaged as a **local plugin** (`plugins/botbuddy-hooks`) with a PreToolUse hook.

The hook only gates runs that carry `BOTBUDDY_RUN_ID` (set by the Bot Buddy host). Normal ZCode
sessions get no decision, so the workbench is unaffected. If the host is down during a Bot Buddy
run, the hook fails closed.

`args` in the plugin hook entry is ignored by this build; the command must be a single inline
shell command with quoted paths. `${CLAUDE_PLUGIN_ROOT}` expands correctly.

## Stream-json shape (observed)

Top-level event: `{eventId, payload, seq, sessionId, timestamp, traceId, turnId, type}`.
Types observed: `session.updated`, `session.titleUpdated`, `turn.started`, `model.streaming`
(`kind: start|reasoning_*|text_start|text_delta|text_end|finish`, plus `delta`), `tool.updated`
(`kind: scheduled|started|progress|result|batch`), `turn.completed`, `result` (top-level
`sessionId`, `response`, `usage`).

## Approval E2E evidence

- Card: `tool=Bash`, `class=A4`, risk `overwrite via redirect — echo GATE_OK > gate_test.txt`.
- Allow → run completed, `Bots/primary/gate_test.txt` contains `GATE_OK`.
- Deny → model reported the denial, file absent, no retry.
- Audit chain rows written for allow/deny.

## Stop-gate decision

The plan said "stop if hooks cannot deny." Hooks *can* deny — via a plugin, not workspace config.
Proceed with the plugin bridge; this deviation is recorded here and in the plugin source. The
preflight in the host refuses Bot Buddy runs if the plugin is not installed/enabled.
