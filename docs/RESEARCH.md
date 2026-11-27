# Research notes — Grok Bot, ZCode 4.0.0, ArtCraft, REA, Chrome, DeepSeek

Verified 2026-11-25 during requirements discovery. Treat as starting facts; confirm live during Phase 0.

## 1. Grok Bot (xAI)

- Cloud product: each account gets a shared, persistent **cloud computer** (browser, filesystem, terminal); bots keep working with the laptop closed.
- **Bots**: named, persistent, one job each; primary bot + specialists; Marketplace; chat is the main interface; mobile/Slack/Teams/Meet/Zoom clients.
- **Connectors**: MCP-based, account-wide; OAuth tokens stay on the connector backend. Includes Gmail, Google Calendar, Drive, Slack, Notion, Teams, Granola.
- **Approvals**: Auto Review on by default; Allow once / Always allow / Deny; up to 20 allow + 20 ask-first rules, ask-first wins; chat cards wait, background/routine cards expire after 30 min; routine-triggered email waits as a draft.
- **Skills & routines**: skills = reusable instructions; routines = schedules (>=5 min apart, 50/bot) and event triggers; skills learnable by demonstration.
- **Vault**: logins fill without the model seeing passwords; Secure Forms; Take control for SSO/CAPTCHA/banking.
- **Desktop client on this PC**: `C:\Program Files\Grok Bot`, v1.3.0, Electron built on the Cursor/Anysphere codebase (internal name `sand`). No local connector manifests; MCP/connector logic is compiled in and cloud-side.
- Sources: docs.x.ai/grok-bot, x.ai/bot.

## 2. REA (github.com/morluto/Rea)

- MIT, TypeScript. "Reverse engineer anything with agents" — an **MCP toolset + CLI** for binaries, Electron/JS apps, websites, .NET, Android, firmware, runtime recordings.
- Installs into agents (Claude Code, Codex, Cursor, Gemini CLI, etc.) as a local MCP server plus an optional skill; it is **not** a runtime harness and has no Gmail/Calendar/UI.
- Decision: register it as a built-in MCP toolset available per bot.

## 3. ZCode (local harness)

- Desktop app **4.0.0** at `C:\Program Files\ZCode`; Electron (`@zcode/desktop`).
- Bundled agent CLI: `C:\Program Files\ZCode\resources\glm\zcode.cjs` (Node shebang); `zcode-runtime-host.exe` also present. No `zcode` on PATH; no separate CLI install found.
- CLI docs (GitHub zai-org/zcode): `--prompt/-p`, `--cwd`, `--mode plan|build|edit|yolo|guarded`, `--output-format text|json|stream-json`, `--resume <sessionId>`, `--continue`, `--disallowed-tools`, `--workflow-mode`; JSON result includes `sessionId`. **Version parity with 4.0.0 must be verified.**
- Permissions: in headless runs a tool marked "ask" fails without an approval client. `PreToolUse` hooks can return `allow`/`ask`/`deny`/`updatedInput`/`additionalContext`; exit code 2 blocks. `PermissionRequest` is a declared hook event but under-documented. Hook trust is per workspace (`zcode hooks trust ...`).
- Sessions: SQLite at `~/.zcode/cli/db/db.sqlite`; resume with explicit session IDs; `--continue` = most recent in cwd.
- MCP: `mcp.servers` (stdio/http/sse); config at user `C:\Users\atavi\.zcode\cli\config.json` and workspace `<project>\.zcode\config.json` (or `zcode.json`); plugin servers can collide with same names; docs conflict on user-vs-workspace precedence — verify in Phase 0.
- Config/providers: `~/.zcode/v2/provider_config.json` (`openai-chat-completions`, `baseUrl`, `apiKey`), `~/.zcode/v2/config.json`, `~/.zcode/v2/credentials.json` (OS-key encrypted). Provider files contain **plaintext keys** — never log.
- Risks: coding-agent-shaped tools/prompts; external version drift; desktop app and CLI state shared (single user, no per-bot credential isolation); ZCode's own AGENTS.md/memory/skills apply.

## 4. ArtCraft suite (installed)

- Registered native MCP servers in `~/.zcode/cli/config.json`:
  - `pdfcraft`: `C:\Program Files\PdfCraft\pdfcraft-cli.exe mcp --root C:\Users\atavi\Documents\ArtCraftWorkspace --compact`
  - `photocraft`: `...\photocraft-cli.exe mcp --automation-read-root <ArtCraftWorkspace> --automation-write-root <ArtCraftWorkspace>`
  - `wordcraft`: same pattern with `wordcraft-cli.exe`
  - `deckcraft`: same pattern with `deckcraft-cli.exe`
  - `gridcraft`: `gridcraft-cli.exe mcp` (**no root args — unrestricted**)
- Installed apps under `C:\Program Files\`: PdfCraft, WordCraft, GridCraft, DeckCraft, PhotoCraft. Launcher: `%LOCALAPPDATA%\Programs\ArtCraft Launcher`; data `%APPDATA%\ai.storyteller.artcraft-launcher\data\app.ron`.
- Name collision: panel plugins `pdfcraft@zcode-plugins-official` and `photocraft@zcode-plugins-official` are enabled and declare same-name MCP servers (Node/WASM, need MCP Apps UI). Observed running processes were the native `*-cli.exe` servers; confirm winner in Phase 0.
- Capabilities (from `C:\Users\atavi\.agents\skills\artcraft-mcp\SKILL.md`):
  - GridCraft: sheets, live formulas, native charts, `.xlsx`; headless screenshot refused; HTML export loses charts.
  - DeckCraft: decks, native charts, PNG/JPEG/PDF export; no axis min/max; no document list.
  - WordCraft: long-form docs, image embedding, PDF export; HTML paste drops local images; placeholder + `insert.picture` pattern.
  - PdfCraft: text extraction, page rendering to PNG, merge/split; root-confined.
  - PhotoCraft: crop, tone, resize, format conversion; root-confined.
- Doctrine: goal + plan + user approval before MCP work; runtime discovery via `list_commands`; never parallelize calls to the same server; verify every artifact; headless builds may silently drop capabilities.
- **Gap:** template filling / mail-merge is not documented. Validate in Phase 0; fallback local document MCP if needed.
- No license/account/auth found in configs or launcher data.

## 5. Chrome

- Chrome 136+ ignores `--remote-debugging-port`/`--remote-debugging-pipe` when using the default user-data directory. Use a dedicated `--user-data-dir` profile (or Chrome for Testing). This is why Bot Buddy uses its own profile.
- Everyday Chrome sessions cannot be attached; logins must be established in the Bot Buddy profile (vault autofill or human handoff).

## 6. Models

- DeepSeek API: OpenAI-compatible at `https://api.deepseek.com`; models `deepseek-flash` and `deepseek-v4-pro`; thinking toggle; official OpenAI SDK works via `base_url`.
- ZCode provider config supports `openai-chat-completions`, `openai-responses`, `anthropic-messages`.
- No per-call model flag in ZCode CLI; per-bot model needs workspace config/default selection (verify).

## 7. Environment

- Windows 10/11 (win32 10.0.26300 x64); Git installed at `C:\Program Files\Git`.
- The session that produced this research had a broken Bash tool (`bash.exe ENOENT`) because its working directory pointed at the deleted `chrome navigator` folder. Open new sessions at `Bot Buddy`.
- Node runtime location not confirmed; needed for the bundled `zcode.cjs`, Gmail/Calendar MCP servers, and REA. Resolve in Phase 0.

## 8. Phase 0 must verify

1. Headless ZCode 4.0.0 invocation: exact launcher, flags, sessionId/resume, stream-json events, MCP startup, hook trust.
2. Approval bridge: PreToolUse `allow` satisfies permissions; if not, PermissionRequest or another mechanism.
3. MCP precedence and native-vs-plugin collision for pdfcraft/photocraft.
4. ArtCraft template fill + write ops on all five apps, headless.
5. Chrome CDP with dedicated profile.
6. Computer-use plugin headless (or fallback MCP).
7. Google OAuth loopback with a personal Cloud client.
