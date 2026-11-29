@echo off
rem Bot Buddy launcher - cleans stale hosts, then starts the desktop app.
rem The desktop app spawns/adopts the host automatically (run\host.json).

cd /d "%~dp0"

rem --- Split-brain guard: kill Bot Buddy hosts not referenced by host.json ---
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\botbuddy-host-cleanup.ps1"

rem --- Start the app (electron-vite preview rebuilds, then launches Electron) ---
pnpm --filter @botbuddy/desktop start
