# Grok Bot 1.3.0 — harness teardown (REA dossier)

Status: evidence-based, 2026-11-26. Private local study; no code or assets are redistributed.
Subject: `C:\Program Files\Grok Bot\resources\app.asar` (61,214,795 bytes; 903 packed files).
Companion: `docs/GROK_BOT_HARNESS_SPEC.md` (what Bot Buddy must implement).

## 1. Method and evidence

1. **Inventory/extraction** — parsed the ASAR header (JSON 257,774 bytes, data offset 257,792), listed 903 files, extracted 98 JS bundles that contain approval, automation, vault, skills, memory, connector and harness code to `.state/grokbot/extracted/`.
2. **REA application analysis** — `analyze_javascript_application` on the extracted root with 5 priority sources:
   - `chunk-sand-auto-review-instructions-DXOelqG9.js`
   - `chunk-automation-detail-panel-CuXU-M80.js`
   - `chunk-automation-webhook-fields-Denxf3Hv.js`
   - `chunk-grok-bot-vault-list-model-CC2D02Rp.js`
   - `chunk-bot-configure-skills-VNAEhW7z.js`
   Result: 41,559 text bytes parsed, 15,374 AST nodes, 199 findings, 0 parse failures. Parent Evidence `ev_d441349f1352713babf1905dd4df71282f94bd478094c772a070137ddefee646`; coverage complete-within-view; 93 unsigned sources left outside analysis (explicit unknowns).
3. **REA feature trace** — `allowInstructions` produced two semantic property-slot matches but no application-graph paths (`ev_8f9cd13c6a600abf5c6fe4d451abbf9357c0196436560340114bcee2607a9801`). `trace_javascript_semantics` on node `jsrg_node_7151bf4e…` returned the property slot `/allowInstructions` at `dist/renderer/assets/chunk-sand-auto-review-instructions-DXOelqG9.js` (`ev_06eaa7eb272bf60d5d982c7e945a6cdced18c0058229bb934ce6be64a513b8df`).
4. **Supporting static reads** — exact constants and enum literals read from the extracted bundles (offsets recorded in `.state/grokbot/facts.txt` and `.state/grokbot/search.txt`). JavaScript/HTML is parsed as inert text; nothing was executed, and no cloud prompts were accessible.

Limitations: the client bundle has no local system prompt; cloud-side rule evaluation, approval TTL, and connector OAuth scopes remain unobserved unless stated.

## 2. Harness architecture (confirmed)

- **Execution backends per bot** — harness kind code returns `all-temporal`, `has-box-agent`, or `unknown`; a bot runs either on a cloud agent/box or locally. The local side owns `local-exec-daemon`, a supervised stdio MCP runtime, and a `node-agent-coordinator`.
- **Tool registry** — ~230 tool names in `main-core.cjs` / `local-exec-daemon/main.cjs`, including `Computer`, `Read`, `Screenshot`, `Shell`, `Skill`, `Vault` as the core local set, plus connectors (Gmail/Calendar/Slack/Teams/GitHub/Linear/Sentry/PagerDuty), commerce, office, meetings, memory, subagents and MCP administration.
- **Tool-call normalization** — the client handles several provider shapes (`toolCallId`, `tool_call_id`, `function_call`, `tool_use`, `tool_result`) and streams typed `SandMessage` events over Connect/protobuf. Bot Buddy's stream normalizer follows the same idea (normalize provider events, persist raw + typed).
- **Connectors** — stdio MCP child processes with reconnect supervision (`stdioConnectFailuresAreNonRetryable`, `retryNonRetryableOnWake`, `retryNonRetryableAutomatically`, `liveJitterMs`, `stabilityThresholdMs`), OAuth account binding, custom MCP, team allowlist/denylist, per-server tool policy.
- **Handoff** — explicit desktop↔box handoff protocol (`box-handoff/stale`, `GrokBotBoxHandBackTrigger`); desktop approvals are per-run, cloud work continues without the laptop.

## 3. Approvals and Auto Review (confirmed, with exact constants)

### Modes
`run_everything | read_only | auto_review` (`GrokBotApprovalMode`; serialized as the same strings). The rule helper returns:
`isEnabled && approvalMode !== 'run_everything'`, with `read_only` preserved as a mode.

### Rule engine
From `chunk-sand-auto-review-instructions-DXOelqG9.js`:

```js
var o=1e3;                       // max characters per instruction
function s(e){ let t=e.trim(); ... t.length<=1e3 ? t : a(t,o) }
function c(e){                   // normalize list: trim, drop empty, dedupe, cap 20
  ... if (n.has(e)) continue; n.add(e); t.push(e); if (t.length>=20) break;
}
function f(e,t,n){               // append allow instruction
  ... let i=[...e.allowInstructions, r];
  let a = i.length<=20 ? i : i.slice(-20);   // evict oldest
  return u({...e, allowInstructions:a});
}
```

- Fields: `allowInstructions: string[]`, `blockInstructions: string[]`, `isEnabled`, `approvalMode`.
- 1,000-character cap per rule; 20-rule cap per list; dedupe + trim; last-20 eviction.
- Team policy can **add** or **replace** rules (`TEAM_ADDS`, `TEAM_REPLACES`); `rulesInEffect` can be `none | adds | replaces | unknown`.
- Rules are scoped per MCP server (`{kind:'mcp-server', serverId, serverName}`) in addition to bot/team scope.
- `autoReviewTeamEnforced`, `autoReviewTeamRules`, `connectorWritesNeedApproval`, `connectorWriteTrustedUrls` are separate policy inputs.

### Per-tool tri-state (more precise than instructions)
`chunk-automation-detail-panel-CuXU-M80.js` and `main-app.cjs`:

```
GrokBotToolPermission = UNSPECIFIED | ALWAYS_ALLOW | NEEDS_APPROVAL | BLOCKED
serialized:        auto_review | always_allow | needs_approval | blocked
rank:              always_allow=0, needs_approval=1, blocked=2
scope:             { tools?: Record<tool, mode>, reads?: mode, writes?: mode }
```

- A higher rank wins (`fVn`); `blocked` dominates, then `needs_approval`, then `always_allow`.
- Tool groups declare `inherits`, `replaces` and `allowCoveredBy`; read-only targets can be derived from server/tool metadata.
- A machine/team **local tool permission ceiling** exists (`setLocalToolPermissionCeiling`, `getLocalToolPermissionCeiling`).
- Per-server tools can be renamed/aliased by hosted connectors; the permission check follows the renamed tool.

### Local-computer approvals
Strings from `local-exec-daemon`/renderer:
- Kinds: `run-command`, `send-input`, `write-file`.
- **One approval covers one run**; a repeated action must ask again.
- A refusal is **final for that task**; later permission changes do not authorize it.
- Too-long-to-show actions are refused rather than silently run.
- Unanswered requests do not run.
- Approval cannot be requested in group contexts; the bot must explain.
- Settings expose `Never` / `Always allow` for local execution.

### Pending requests / TTL
A pending-request registry exists with sweep status `expired` for `local-tool-permission`, `cookie-origin-approval`, `virtual-card-approval` and spend approval. **The approval TTL value was not recovered.** A `1800*1e3` constant appears near messaging/Statsig code, not tied to approvals; do not treat it as the approval TTL.

## 4. Routines, triggers and autonomy

Trigger type literals (exact set found in the trigger union):

```
cron, email, gmail, webhook, slack, github, microsoftTeams, linear,
sentry, pagerduty, origin, event_source, mcpEvent, group
```

- **Cron** schema: `{type:"cron", schedule, firesAt?, window?:{earlyMinutes,lateMinutes}, timing?:"exact"|"flexible"}`.
- **mcpEvent**: `{type:"mcpEvent", server, accountKey?, event, arguments?, wakeAt?}` — routines can be triggered by an MCP server event.
- **event_source** exists as a generic event source; `origin` is the local/desktop origin trigger.
- **Webhook**: URL + secret key, shown as `Authorization: Bearer <key>`.
- **Group** triggers combine triggers; at least two are required.
- Routines have `agentId`, `instructions`, actions, run history (`ListRoutineRuns`), `UpdateRoutine`, `TestRoutineFilter`.
- **Routine purchase grant**: "Allow this routine to purchase".
- **Auto-pause**: routines pause after repeated unread results — "kept running without anyone reading the results… paused to avoid unnecessary spend".
- Routine email remains a draft; sends are gated.

## 5. Vault, credentials and spend

- Credential kinds: `login | card | contact`; card brands amex/visa/mastercard/discover; `managedBy` team ownership; card rows render brand + last4.
- 1Password service-account integration (`RequestOnePasswordConnect`, `RequestOnePasswordLogins`, `GetCredentialProviderStatus`, encrypted token, vault-scoped).
- Secure fill is a privileged path (`BrowserSecureFill`, `FillCredential`, `ListAvailableSecureValues`), separate from model-visible tools.
- Virtual cards: `RequestVirtualCard`, `resolveVirtualCardApproval` with `approved|denied|failed|expired`, `payAnotherWay`, `paymentMethodId`, network id, attestation.
- Spend ceremony: `SpendApprovalCeremonyMode` (ASSERT/REGISTER), `PasskeyCeremonyStatus` (PENDING/COMPLETED/FAILED/EXPIRED), `sand-webauthn-signer.exe`; copy: "This purchase needs your passkey to approve."
- Vault also stores contacts; one contact kind is the bot's own email.

## 6. Skills, memory, subagents

- **Skills** are objects `{name, description, content, files?}` with add/update/remove APIs:
  - `updateGrokBotAgentSkill({agentId, name, content, description?, files?, expected?})`.
  - `expected` supports content/description diff checks; UI has a skill-change diff.
  - Tools `ProposeSkills`, `UpdateSkill`, `Skill`; skills are learnable by demonstration and shared per bot.
- **Memory**: `RecallMemory`, `UpdateMemory`, `SortMemories`; per-bot memory plus team memory.
- **Subagents**: `CreateAgent`, `MessageSubagent`, `StopSubagent`, `CheckSubagent`, `SendToAgent`, `WakeParent`, `HandOffToOwnerBot`; subagent lifecycle is part of the harness, not a connector.
- **Playbooks/automations**: routines can be suggested (`Suggested routine`) and saved after a successful run (`SaveToLibrary`).

## 7. Commerce and multi-app workflows

- Commerce tools: `ProductSearch`, `SendShoppingProducts`, `ViewCart`, `UpdateCart`, `PayTextedOrder`, `RequestVirtualCard`, `OfferAutomationPurchase`, flight/hotel/car/restaurant tools.
- Office: `WriteDocument`, `ReadDocument`, `EditCanvas`, `WriteDocumentAsset`.
- Email/calendar: `SendEmail`, `SearchEmailThreads`, `ReadEmailThread`, `ReadEmailAttachment`, `DraftExternalMessage`, `DraftCalendarInvite`, `FindMeeting`.
- The workflow shape is chat → tool calls → approvals → durable routine/wait; the harness, not the model, owns approvals, credentials and async continuation.

## 8. Observability, control and safety

- Activity surfaces: tool calls/results, terminal, browser screenshots, desktop screenshots, `UiMap`, `SetEffort`, computer screen preview, element-pick overlay.
- Take control is a first-class action for local computer/browser handoff.
- Safety: command denylist enforcement killswitch, admin network controls, connector allow/deny lists, `workspace_hooks_blocked_untrusted`-style trust, refusal strings that instruct the model to adapt rather than bypass.

## 9. Confirmed vs unconfirmed

| Fact | State |
|---|---|
| Approval modes, rule fields, 1,000-char/20-rule caps, dedupe, last-20 eviction | Confirmed (code constants) |
| Per-tool tri-state, scopes tools/reads/writes, rank, inheritance/coverage, ceiling | Confirmed |
| Per-run local approvals; refusal final; too-long/unanswered behavior | Confirmed (UI/daemon strings) |
| Trigger literal set; cron window/timing; mcpEvent schema; webhook bearer | Confirmed |
| Routine auto-pause; routine purchase grant; routine email draft | Confirmed |
| Vault kinds, 1Password, secure fill, virtual cards, passkey ceremony | Confirmed (API/UI surfaces) |
| Skills object shape, update diff, propose/update tools | Confirmed |
| Memory and subagent tool names | Confirmed |
| **Approval TTL value** | Not recovered; 30 min is Bot Buddy policy |
| Exact rule-evaluation prompt/precedence beyond the caps | Not recovered (cloud-side) |
| Cloud system prompts, per-connector OAuth scopes, cloud VM spec | Not recovered (cloud-side) |
| Windows screen-control permission model | Not recovered |

## 10. Deltas applied to Bot Buddy

1. Rule engine: 20-rule cap, 1,000-char label cap, dedupe, oldest-eviction (`Store.insertRule` + tests).
2. Per-tool tri-state: `toolPermissions` map with `blocked > needs_approval > always_allow`, scoped `server/tool`, `server/*`, `*/tool`, `*/*`; API and policy enforcement.
3. Approval modes: `auto_review | read_only | run_everything` with payments always carded and hard deny always enforced.
4. Refusal-final: a denied call is remembered per run/args hash and is not re-asked.
5. Cron: optional `window {earlyMinutes, lateMinutes}` and `timing exact|flexible`; missed-window skip is audited.
6. Webhook routines: one-time token URL, bearer accepted, routine run on POST.
7. MCP/event-source routines: `POST /internal/emit` matches `mcpEvent`/`event_source` triggers.
8. Skills: store, API, prompt digest, Settings UI; 20+ harness tests pass.
9. Subagent/planning tools (`Agent`, `Task`, `Todo*`) are classified as harness-internal and auto-allowed; their tool calls remain gated.
10. Gaps kept explicit: approval TTL parity, cloud prompt, passkey/virtual cards/1Password, routine purchase grants (payments stay carded by owner policy), email/Gmail trigger polling, full Take-control UI.
