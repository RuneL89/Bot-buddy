# apps/host

## Purpose

The local Fastify host service: REST + SSE API, SQLite store, policy engine (A0–A5 action classes, approvals, waits), ZCode runner spawning, the Tailscale device listener, the vault (DPAPI secrets), the answer classifier, and the dual-wire provider client.

## Ownership

Deterministic TypeScript service. Changes go through a canon loop: contract in `docs/<FEATURE>_PLAN.md`, implementer build, cold verifier, one commit. No drive-by edits to policy, payments, or approvals.

## Local Contracts

- **Migrations**: only inside the `Store` constructor ladder (ALTER-in-try/catch + `schema_migrations` stamp). Current: v9 (v9 adds `messages.elevated` for queued Full Access sends; v8 clears `source='auto'` rules; v7 added bot tagline/avatar/is_primary + `sessions.persona_hash`).
- **Routes**: registered once in `registerApiRoutes` and shared by the loopback listener (desktop bearer) and the Tailscale listener. Device access is allow-only via `tailnet.ts` `ALLOWED` — every new rule needs an owner-review comment + a `devices.test.ts` assertion; `/internal/*` and `/hooks/*` are hard-404 for devices, always. The approval-rules routes (`GET/POST /rules`, `DELETE /rules/:id`) are tailnet-admitted (method+path-pinned; `PUT /rules` stays 403), and add/delete audits carry `owner` or `phone:<device-id>` via `vaultActor(req)`.
- **Policy**: A5/payments can never be auto-allowed — not by mode, rules, elevation, or tool-disable lists. `payments.ts` diff must stay empty in feature loops.
- **Approvals**: background-origin cards expire after 30 min; `chat`/`phone` origin never expire. Waits: `vault_request` mirrors the same doctrine.
- **Run/task lifecycle** (2026-12-19 stuck-chat fix): tasks finalize in `executeRun` only for `FINALIZE_ORIGINS` (`approvals.ts` — chat/phone/background/routine/trigger; `'phone'` was missing once and left capture tasks running forever); `executeRun` promotes `created` tasks to `running` when its run starts (elevated chat/queued sends create the task without a flip); a cancelled run's `run.finished` is broadcast exactly ONCE (by the interrupter) — executeRun's late resume must not re-broadcast it after the follow-up run's `run.started`, pinned in `run-finalize.test.ts`.
- **Secrets**: DPAPI via `Vault` class only; provider config (`~/.zcode/v2/provider_config.json`, resolved as `BOTBUDDY_ZCODE_DIR ?? ~/.zcode`) is read → used → never logged. Logs carry counts/latency/model/wire/outcome only — never keys or message contents. Model selection for a run is passed as an owner-only per-run copy via `ZCODE_PERSONAL_PROVIDER_CONFIG_FILE` (`createModelConfigForSpawn`), never by mutating the user's provider config; ZCode's strict schema accepts only `config.defaultModelSelection` (not top-level) and reads it several seconds after spawn.
- **D-V8 owner files**: `apps/host/src/google.ts` carries pre-existing owner changes — never modify, never stage, never commit (same for `servers/calendar/index.js`, `servers/gmail/index.js`).
- **Redaction**: audit args go through `canonicalJson`/`redactObject` (`packages/shared`); classification/validation must bias toward visibility (never hide content on failure).

## Work Guidance

- New routes: place next to their sibling group in `server.ts`; reuse `vaultActor(req)` for actor attribution; validate-then-write (zero partial writes on rejection).
- Model calls from the host go through `answer-classifier.ts`-style clients: dual-wire (openai-chat-completions / anthropic-messages), flat `CLASSIFIER_MAX_TOKENS` budget (1024 — row-count-scaled budgets under-provision reasoning models) with `thinking: {type:'disabled'}` on the anthropic wire (probe-verified against DeepSeek), 20 s timeout + one retry, unit-tested with injected fake fetch — tests never call real providers.
- Host restart is required for source changes to take effect; a running host does not hot-reload.

## Verification

`pnpm --filter @botbuddy/host typecheck && pnpm --filter @botbuddy/host test` — full suite green (29 files / 221+ tests). New routes need `devices.test.ts` allowlist assertions and route-shape pins; migration changes need fresh-DB and upgrade-path probes.

## Child DOX Index

(none — this is a leaf doc)
