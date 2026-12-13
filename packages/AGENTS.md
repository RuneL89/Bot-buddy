# packages

## Purpose

`packages/shared` — the code shared by host and servers: chat types, the action classifier (A0–A5 + `HARD_DENY_PATTERNS`), and redaction.

## Ownership

Deterministic TypeScript; pure only (no I/O). Both `apps/host` and `servers/*` depend on it — changes here are cross-cutting and need a stated reason.

## Local Contracts

- `action-classes.ts`: `classifyToolCall` is fail-closed (unknown → A3); `HARD_DENY_PATTERNS` are unbypassable; A5/payments can never be auto-allowed.
- `types.ts`: shared wire types (`ChatMessage`, audit actor union incl. `phone:<device-id>`); widening the actor union or changing wire types is a contract-level change — pin with tests.
- `redact.ts`: `canonicalJson` (sorted keys, drops undefined) and `redactObject`/`redactText` (PANs, Bearer tokens, secret keys) — all audit-arg paths must route through these.

## Work Guidance

- Anything imported by servers must stay dependency-light and Node-only.
- Classifier changes require host `classifier.test.ts` updates and a named negative test per new pattern.

## Verification

Covered by the host test suite (`pnpm --filter @botbuddy/host test` pulls shared sources via the workspace).

## Child DOX Index

(none — leaf doc)
