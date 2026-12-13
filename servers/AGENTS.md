# servers

## Purpose

The stdio MCP servers the host registers into the ZCode CLI (`scripts/setup.mjs`): `botbuddy-browser`, `botbuddy-tasks`, `botbuddy-memory`, `botbuddy-gmail`, `botbuddy-calendar`, `botbuddy-desktop`, `botbuddy-vault`. These are the tools the agent actually calls.

## Ownership

Plain Node ESM, one `index.js` per server, tools registered inline via `server.tool(...)`. Shared plumbing: `servers/tasks/host-client.js` (`hostRequest()` + env).

## Local Contracts

- Host access via `LOCALAPPDATA\Bot Buddy\run\host.json` (loopback URL + bearer) through `hostRequest()`; run identity via env `BOTBUDDY_RUN_ID` / `BOTBUDDY_BOT_ID` / `BOTBUDDY_HOST_FILE`.
- **Secrets never reach the model**: credentials are filled by the server process only (`autofill_login`, `pay_with_saved_card`); card release requires the host's one-time `PaymentTokenVault` grant; screenshot masking (`markSensitive`) covers secret fields.
- Durable waits POST to `/internal/waits` and return `{status:'waiting'}` — the agent ends its turn; the host resumes.
- New servers are registered in `scripts/setup.mjs` (script edit only during loops — running it against the live CLI config is a release-phase action with backup).
- Non-JSON fences and unknown tools fail closed upstream (classifier A3) — servers don't self-approve.

## Work Guidance

- Follow the existing tool doc style (arg types + one-line descriptions); browser tools must re-check visible totals before submitting payments.
- Keep each server small; shared helpers belong in `servers/tasks/host-client.js`.

## Verification

Route-level coverage lives in the host tests; server-side behavior changes are exercised by scripted stdio E2E scripts (see `scripts/AGENTS.md`).

## Child DOX Index

(none — leaf doc covering all `servers/<name>/` subtrees)
