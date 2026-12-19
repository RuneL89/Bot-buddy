import { spawn, execFileSync, type ChildProcess } from 'node:child_process';
import { appendFileSync, existsSync, mkdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import path from 'node:path';
import {
  BrowserWindow,
  Menu,
  MenuItem,
  Notification,
  Tray,
  app,
  dialog,
  globalShortcut,
  ipcMain,
  nativeImage,
  shell,
} from 'electron';

interface HostInfo {
  url: string;
  token: string;
  pid: number;
  version?: string;
}

let mainWindow: BrowserWindow | null = null;
let tray: Tray | null = null;
let pendingItem: MenuItem | null = null;
let pauseItem: MenuItem | null = null;
let hostChild: ChildProcess | null = null;
let hostInfo: HostInfo | null = null;
let hostStarting: Promise<HostInfo> | null = null;
let sseAbort: AbortController | null = null;
let quitting = false;
let respawnTimer: NodeJS.Timeout | null = null;

const localAppData = process.env.LOCALAPPDATA ?? path.join(process.env.USERPROFILE ?? '.', 'AppData', 'Local');
const hostInfoPath = path.join(localAppData, 'Bot Buddy', 'run', 'host.json');
const docsHome = process.env.BOTBUDDY_DOCS ?? path.join(process.env.USERPROFILE ?? '.', 'Documents', 'Bot Buddy');

function resolveNode(): string {
  const candidates: string[] = [
    process.env.BOTBUDDY_NODE ?? '',
    'C:/Users/atavi/AppData/Local/zcode-tools/node-v24.22.1-win-x64/node.exe',
    'C:/Users/atavi/AppData/Local/Programs/nodejs/node-v24.22.0-win-x64/node.exe',
  ].filter(Boolean);
  try {
    const found = execFileSync('where', ['node'], { encoding: 'utf8', windowsHide: true })
      .split(/\r?\n/)
      .map((line) => line.trim())
      .filter(Boolean);
    candidates.push(...found);
  } catch {
    /* ignore */
  }
  return candidates.find((candidate) => existsSync(candidate)) ?? 'node';
}

function resolveHostDir(): string {
  const candidates = [
    app.isPackaged ? path.join(process.resourcesPath, 'host') : '',
    path.resolve(process.cwd(), '../host'),
    path.resolve(process.cwd(), 'apps/host'),
    path.resolve(__dirname, '../../../host'),
  ].filter(Boolean);
  return candidates.find((dir) => existsSync(path.join(dir, 'package.json'))) ?? candidates[0];
}

function readHostInfo(): HostInfo | null {
  try {
    return JSON.parse(readFileSync(hostInfoPath, 'utf8')) as HostInfo;
  } catch {
    return null;
  }
}

async function health(info: HostInfo): Promise<boolean> {
  try {
    const response = await fetch(`${info.url}/health`, { signal: AbortSignal.timeout(2000) });
    return response.ok;
  } catch {
    return false;
  }
}

/**
 * Serialize host starts. At boot, a failed start (for example SQLite briefly locked by a
 * previous instance) must not let a respawn timer launch a second host in parallel:
 * duplicate hosts race the DB and one ends up on port 8787 without the tailnet listener,
 * leaving the phone unable to connect. One start attempt at a time.
 */
function ensureHost(): Promise<HostInfo> {
  if (hostStarting) return hostStarting;
  hostStarting = startHostOnce().finally(() => {
    hostStarting = null;
  });
  return hostStarting;
}

async function startHostOnce(): Promise<HostInfo> {
  const existing = readHostInfo();
  if (existing && (await health(existing))) return existing;

  const hostDir = resolveHostDir();
  const entry = app.isPackaged ? path.join(hostDir, 'dist/index.js') : path.join(hostDir, 'src/index.ts');
  const args = app.isPackaged ? [entry] : ['--import', 'tsx', entry];
  const node = resolveNode();
  const child = spawn(node, args, {
    cwd: hostDir,
    env: { ...process.env, BOTBUDDY_DOCS: docsHome },
    windowsHide: true,
    stdio: 'ignore',
  });
  hostChild = child;
  child.on('exit', () => {
    // A restart detaches the child first — only unexpected deaths respawn.
    if (hostChild !== child) return;
    hostChild = null;
    // While a start attempt is waiting, let it reject and its caller retry with backoff.
    if (!hostStarting) scheduleRespawn();
  });

  const deadline = Date.now() + 40_000; // cold tsx boots can be slow under load
  while (Date.now() < deadline) {
    await delay(400);
    if (hostChild !== child) throw new Error('Bot Buddy host exited during startup');
    const info = readHostInfo();
    if (info && (await health(info))) return info;
  }
  // A wedged startup must not leave an orphan holding SQLite/8787 for the next attempt.
  if (hostChild === child) hostChild = null;
  if (child.pid) killProcessTree(child.pid);
  throw new Error('Bot Buddy host did not start');
}

/** Bring the host back if it dies while the app is running. */
function scheduleRespawn(attempt = 0): void {
  if (quitting || respawnTimer || hostStarting) return;
  const backoff = Math.min(60_000, 2000 * 2 ** Math.min(attempt, 5));
  respawnTimer = setTimeout(() => {
    respawnTimer = null;
    if (quitting) return;
    void ensureHost()
      .then((info) => {
        hostInfo = info;
        mainWindow?.webContents.send('host:ready', { version: info.version ?? '', respawned: true });
        void connectEvents(info);
      })
      .catch(() => scheduleRespawn(attempt + 1));
  }, backoff);
}

function delay(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

let hostRestarting = false;

/** /health echoes its own pid — verifies a host.json pid is really a Bot Buddy host
 *  before killing it (pids get reused; never kill a stranger). */
async function verifiedHostPid(info: HostInfo): Promise<number | null> {
  try {
    const response = await fetch(`${info.url}/health`, { signal: AbortSignal.timeout(1500) });
    if (!response.ok) return null;
    const body = (await response.json()) as { pid?: number };
    return typeof body.pid === 'number' ? body.pid : null;
  } catch {
    return null;
  }
}

/**
 * Kill a host and everything it spawned. On Windows process.kill terminates only the
 * host, orphaning in-flight ZCode CLI turns; taskkill /T takes the whole tree.
 */
function killProcessTree(pid: number): void {
  try {
    execFileSync('taskkill', ['/PID', String(pid), '/T', '/F'], { windowsHide: true, stdio: 'ignore' });
  } catch {
    try {
      process.kill(pid);
    } catch {
      /* already gone */
    }
  }
}

/**
 * Kill the local engine and boot a fresh one. Resolves after the new host is listening,
 * so the caller (button / tray item) can report success or the failure reason.
 */
async function restartHost(): Promise<{ ok: boolean; version?: string; error?: string }> {
  if (hostRestarting) return { ok: false, error: 'A restart is already running' };
  if (hostStarting) return { ok: false, error: 'The host is still starting' };
  hostRestarting = true;
  try {
    sseAbort?.abort();
    sseAbort = null;
    if (respawnTimer) {
      clearTimeout(respawnTimer);
      respawnTimer = null;
    }

    const child = hostChild;
    const existing = readHostInfo();
    const pid = child?.pid ?? (existing ? await verifiedHostPid(existing) : null);

    // Detach before killing: the exit handler must not schedule a competing respawn.
    hostChild = null;
    hostInfo = null;
    if (pid) killProcessTree(pid);
    try {
      rmSync(hostInfoPath, { force: true });
    } catch {
      /* ignore */
    }

    await delay(700); // let the old process release its ephemeral port and the SQLite write lock
    hostInfo = await ensureHost();
    mainWindow?.webContents.send('host:ready', { version: hostInfo.version ?? '', respawned: true });
    void connectEvents(hostInfo);
    void refreshTray();
    return { ok: true, version: hostInfo.version ?? '' };
  } catch (error) {
    scheduleRespawn();
    return { ok: false, error: String(error) };
  } finally {
    hostRestarting = false;
  }
}

async function connectEvents(initial: HostInfo): Promise<void> {
  sseAbort?.abort();
  sseAbort = new AbortController();
  const signal = sseAbort.signal;
  let info = initial;

  while (!quitting) {
    try {
      const response = await fetch(`${info.url}/events`, {
        headers: { authorization: `Bearer ${info.token}` },
        signal,
      });
      if (!response.ok || !response.body) throw new Error(`SSE ${response.status}`);
      const reader = response.body.getReader();
      const decoder = new TextDecoder();
      let buffer = '';
      while (!quitting) {
        const { done, value } = await reader.read();
        if (done) break;
        buffer += decoder.decode(value, { stream: true });
        let index = buffer.indexOf('\n\n');
        while (index >= 0) {
          const block = buffer.slice(0, index);
          buffer = buffer.slice(index + 2);
          let eventName = 'message';
          const dataLines: string[] = [];
          for (const line of block.split('\n')) {
            if (line.startsWith('event:')) eventName = line.slice(6).trim();
            else if (line.startsWith('data:')) dataLines.push(line.slice(5).trim());
          }
          if (dataLines.length) {
            try {
              const data = JSON.parse(dataLines.join('\n'));
              mainWindow?.webContents.send('host:event', { event: eventName, data });
              if (eventName === 'approval.created') notifyApproval(data);
              else if (eventName === 'vault.requested') notifyVaultRequest(data);
              else if (eventName === 'run.finished') notifyRunFinished(data);
            } catch {
              /* ignore malformed */
            }
          }
          index = buffer.indexOf('\n\n');
        }
      }
    } catch {
      if (quitting) return;
      // The host rotates its bearer token on every boot — re-read host.json before
      // retrying so a respawned host is picked up instead of spinning on a stale token.
      const fresh = readHostInfo();
      if (fresh) info = fresh;
      await delay(1500);
    }
  }
}

function botDisplayName(data: any): string {
  return typeof data?.botName === 'string' && data.botName.trim() ? data.botName.trim() : 'Bot Buddy';
}

function notifyApproval(data: any): void {
  if (!Notification.isSupported()) return;
  const botName = botDisplayName(data);
  const notification = new Notification({
    title: `${botName} needs approval`,
    body: data?.risk_summary ?? 'An action is waiting for your decision.',
  });
  notification.on('click', () => {
    showMainWindow();
    mainWindow?.webContents.send('navigate', 'approvals');
  });
  notification.show();
}

function notifyRunFinished(data: any): void {
  if (!Notification.isSupported()) return;
  if (data?.status === 'cancelled') return;
  if (mainWindow?.isVisible() && mainWindow?.isFocused()) return;
  const botName = botDisplayName(data);
  const failed = data?.status === 'failed';
  const notification = new Notification({
    title: failed ? `${botName} hit an error` : `${botName} finished`,
    body: failed
      ? String(data?.error ?? 'A run failed — open Bot Buddy for details.').slice(0, 160)
      : 'Reply is ready in Bot Buddy.',
  });
  notification.on('click', () => {
    showMainWindow();
    mainWindow?.webContents.send('navigate', 'chat');
  });
  notification.show();
}

/**
 * V-07: the agent hit a vault gap mid-task and is parked on a vault_request wait. The
 * toast carries the request title only — never field names or values. Click-through
 * opens the chat tab (navigate target 'vault'; the renderer maps it to chat where the
 * capture card sits in the approval dock). De-dup convention matches approvals: the
 * host's desktopForeground report (HW-8) keeps the phone quiet; this toast mirrors
 * notifyApproval, which also shows regardless of window focus.
 */
function notifyVaultRequest(data: any): void {
  if (!Notification.isSupported()) return;
  const botName = botDisplayName(data);
  const title = String(data?.title ?? '').slice(0, 140);
  const notification = new Notification({
    title: `${botName} needs information to continue`,
    body: title || 'A task is waiting for vault information.',
  });
  notification.on('click', () => {
    showMainWindow();
    mainWindow?.webContents.send('navigate', 'vault');
  });
  notification.show();
}

function hostApi(endpoint: string, method = 'GET', body?: unknown): Promise<any> {
  if (!hostInfo) return Promise.reject(new Error('host not ready'));
  return fetch(`${hostInfo.url}${endpoint}`, {
    method,
    headers: { authorization: `Bearer ${hostInfo.token}`, 'content-type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body),
    signal: AbortSignal.timeout(5000),
  }).then(async (response) => {
    const text = await response.text();
    if (!response.ok) throw new Error(text || `HTTP ${response.status}`);
    return text ? JSON.parse(text) : null;
  });
}

async function setAutonomyPaused(paused: boolean): Promise<void> {
  try {
    if (paused) await hostApi('/runs/cancel-all', 'POST').catch(() => undefined);
    await hostApi('/autonomy/pause', 'POST', { paused });
    if (pauseItem) pauseItem.checked = paused;
    const notification = new Notification({
      title: 'Bot Buddy',
      body: paused
        ? 'Autonomy paused — triggers stop, writes refused. Resume from the tray.'
        : 'Autonomy resumed.',
    });
    notification.show();
  } catch {
    /* host may be restarting */
  }
}

function registerKillHotkey(): void {
  try {
    globalShortcut.register('Control+Alt+B', () => {
      void (async () => {
        await setAutonomyPaused(true);
        if (!Notification.isSupported()) return;
        new Notification({
          title: 'Bot Buddy — kill switch',
          body: 'All runs cancelled and autonomy paused (Ctrl+Alt+B).',
        }).show();
      })();
    });
  } catch {
    /* registration can fail if another app owns the combo */
  }
}

function createTray(): void {
  const candidates = [
    path.join(__dirname, '../../resources/tray.png'),
    path.join(process.resourcesPath ?? '', 'tray.png'),
  ];
  const iconPath = candidates.find((candidate) => existsSync(candidate));
  const icon = iconPath
    ? nativeImage.createFromPath(iconPath).resize({ width: 16, height: 16 })
    : nativeImage.createEmpty();
  tray = new Tray(icon);
  tray.setToolTip('Bot Buddy');
  const menu = Menu.buildFromTemplate([
    {
      label: 'Open Bot Buddy',
      click: () => showMainWindow(),
    },
    new MenuItem({ label: 'Pending approvals: 0', enabled: false }),
    new MenuItem({
      label: 'Pause autonomy',
      type: 'checkbox',
      checked: false,
      click: (item) => void setAutonomyPaused(item.checked),
    }),
    { type: 'separator' },
    {
      label: 'Restart engine',
      click: () => {
        // Safety valve for a wedged host — works even when the window is hidden or broken.
        void restartHost().then((result) => {
          if (result.ok || !Notification.isSupported()) return;
          new Notification({ title: 'Bot Buddy', body: `Engine restart failed: ${result.error}` }).show();
        });
      },
    },
    {
      label: 'Quit',
      click: () => {
        quitting = true;
        app.quit();
      },
    },
  ]);
  pendingItem = menu.items[1] ?? null;
  pauseItem = menu.items[2] ?? null;
  tray.setContextMenu(menu);
  tray.on('click', () => showMainWindow());
}

async function refreshTray(): Promise<void> {
  if (!tray || !hostInfo) return;
  try {
    const response = await fetch(`${hostInfo.url}/state`, {
      headers: { authorization: `Bearer ${hostInfo.token}` },
      signal: AbortSignal.timeout(2500),
    });
    if (!response.ok) return;
    const state = (await response.json()) as { pendingApprovals?: number };
    const pending = state.pendingApprovals ?? 0;
    if (pendingItem) pendingItem.label = `Pending approvals: ${pending}`;
    let paused = false;
    try {
      const autonomy = await hostApi('/autonomy');
      paused = Boolean(autonomy?.paused);
    } catch {
      /* ignore */
    }
    if (pauseItem) pauseItem.checked = paused;
    tray.setToolTip(
      paused
        ? 'Bot Buddy — autonomy PAUSED'
        : pending
          ? `Bot Buddy — ${pending} approval${pending === 1 ? '' : 's'} waiting`
          : 'Bot Buddy',
    );
  } catch {
    /* ignore */
  }
}

/**
 * Bring the window back, recreating it if it was closed. Tray apps that keep running with
 * no window must be able to reopen themselves: a relaunch only fires `second-instance`.
 */
function showMainWindow(): void {
  if (!mainWindow) {
    createWindow();
    return;
  }
  if (mainWindow.isMinimized()) mainWindow.restore();
  mainWindow.show();
  mainWindow.focus();
}

function createWindow(): void {
  mainWindow = new BrowserWindow({
    width: 1380,
    height: 880,
    minWidth: 1040,
    minHeight: 680,
    backgroundColor: '#0b0d12',
    show: false,
    autoHideMenuBar: true,
    webPreferences: {
      preload: path.join(__dirname, '../preload/index.cjs'),
      contextIsolation: true,
      sandbox: true,
      nodeIntegration: false,
    },
  });

  mainWindow.on('ready-to-show', () => mainWindow?.show());
  // A recreated window loads after the host is already up: tell it so it leaves the splash.
  mainWindow.webContents.on('did-finish-load', () => {
    if (hostInfo) {
      mainWindow?.webContents.send('host:ready', { version: hostInfo.version ?? '' });
    }
  });
  mainWindow.webContents.on('console-message', (_event, level, message, line, sourceId) => {
    try {
      appendFileSync(
        path.join(localAppData, 'Bot Buddy', 'logs', 'renderer.log'),
        `${new Date().toISOString()} [${level}] ${message} (${sourceId}:${line})\n`,
      );
    } catch {
      /* ignore */
    }
  });
  mainWindow.webContents.setWindowOpenHandler(({ url }) => {
    if (url.startsWith('http://') || url.startsWith('https://')) void shell.openExternal(url);
    return { action: 'deny' };
  });
  mainWindow.webContents.on('will-navigate', (event) => event.preventDefault());

  // HW-8: report this window's foreground state to the host (fire-and-forget from the
  // main process). The phone reads it from GET /state and keeps its approval
  // notification quiet while the desktop card/toast is already in front of the owner
  // (NTF-07 de-dup). Never surfaced as an error: a missed report only delays the de-dup.
  const reportForeground = (value: boolean): void => {
    void hostApi('/internal/desktop-foreground', 'POST', { value }).catch(() => undefined);
  };
  mainWindow.on('focus', () => reportForeground(true));
  mainWindow.on('blur', () => reportForeground(false));
  // Hide-to-tray blurs only when the window had focus; report it explicitly either way.
  mainWindow.on('hide', () => reportForeground(false));

  if (process.env.ELECTRON_RENDERER_URL) {
    void mainWindow.loadURL(process.env.ELECTRON_RENDERER_URL);
  } else {
    void mainWindow.loadFile(path.join(__dirname, '../renderer/index.html'));
  }

  mainWindow.on('close', (event) => {
    // Tray app: X hides the window instead of destroying it, so the tray icon and a
    // relaunch can bring back the exact same view. Real quits go through `quitting`.
    if (quitting) return;
    event.preventDefault();
    mainWindow?.hide();
  });

  mainWindow.on('closed', () => {
    mainWindow = null;
  });
}

function registerIpc(): void {
  ipcMain.handle('app:info', () => ({
    version: app.getVersion(),
    electron: process.versions.electron,
    node: process.versions.node,
    platform: process.platform,
    docsHome,
  }));

  ipcMain.handle('host:restart', () => restartHost());

  ipcMain.handle('host:request', async (_event, payload: { path: string; method?: string; body?: unknown }) => {
    if (!hostInfo) throw new Error('host not ready');
    const doFetch = (info: HostInfo) =>
      fetch(`${info.url}${payload.path}`, {
        method: payload.method ?? 'GET',
        headers: {
          authorization: `Bearer ${info.token}`,
          // content-type only with a body — Fastify rejects empty JSON bodies (DELETE!)
          ...(payload.body === undefined ? {} : { 'content-type': 'application/json' }),
        },
        body: payload.body === undefined ? undefined : JSON.stringify(payload.body),
      });
    const response = await doFetch(hostInfo);
    if (response.status === 401) {
      // host.json was rewritten (host restarted) — retry once with fresh discovery info.
      const fresh = readHostInfo();
      if (fresh) {
        hostInfo = fresh;
        const retry = await doFetch(hostInfo);
        const retryText = await retry.text();
        if (!retry.ok) throw new Error(retryText || `HTTP ${retry.status}`);
        return retryText ? JSON.parse(retryText) : null;
      }
    }
    const text = await response.text();
    if (!response.ok) throw new Error(text || `HTTP ${response.status}`);
    return text ? JSON.parse(text) : null;
  });

  ipcMain.handle('host:fileDataUrl', async (_event, file: string) => {
    if (!hostInfo) throw new Error('host not ready');
    if (!/^[\w.-]+\.(png|jpg)$/i.test(String(file))) throw new Error('bad filename');
    const response = await fetch(`${hostInfo.url}/screenshots/${encodeURIComponent(String(file))}`, {
      headers: { authorization: `Bearer ${hostInfo.token}` },
    });
    if (!response.ok) throw new Error(`HTTP ${response.status}`);
    const buffer = Buffer.from(await response.arrayBuffer());
    return `data:image/${String(file).endsWith('.jpg') ? 'jpeg' : 'png'};base64,${buffer.toString('base64')}`;
  });

  /** Binary/image GET over the preload bridge (e.g. /bots/:id/avatar, /bots/wizard/mascot/:jobId). */
  ipcMain.handle('host:requestDataUrl', async (_event, endpointPath: string) => {
    if (!hostInfo) throw new Error('host not ready');
    const raw = String(endpointPath ?? '');
    if (!raw.startsWith('/') || raw.startsWith('//') || /[\r\n]/.test(raw)) {
      throw new Error('invalid host path');
    }
    const doFetch = (info: HostInfo) =>
      fetch(`${info.url}${raw}`, {
        headers: { authorization: `Bearer ${info.token}` },
      });
    let response = await doFetch(hostInfo);
    if (response.status === 401) {
      const fresh = readHostInfo();
      if (fresh) {
        hostInfo = fresh;
        response = await doFetch(hostInfo);
      }
    }
    if (response.status === 404) return null;
    if (!response.ok) throw new Error(`HTTP ${response.status}`);
    const mime = (response.headers.get('content-type') ?? 'image/png').split(';')[0].trim() || 'image/png';
    const buffer = Buffer.from(await response.arrayBuffer());
    return `data:${mime};base64,${buffer.toString('base64')}`;
  });

  /** Native file picker + multipart POST to host (e.g. POST /bots/:id/files). */
  ipcMain.handle('host:uploadFiles', async (_event, endpointPath: string) => {
    if (!hostInfo) throw new Error('host not ready');
    const raw = String(endpointPath ?? '');
    if (!/^\/bots\/[^/?#]+\/files$/.test(raw)) throw new Error('invalid upload path');
    const picked = await dialog.showOpenDialog({ properties: ['openFile', 'multiSelections'] });
    if (picked.canceled || !picked.filePaths.length) return { canceled: true, files: [] };

    const buildForm = () => {
      const form = new FormData();
      for (const filePath of picked.filePaths) {
        const bytes = readFileSync(filePath);
        form.append('file', new Blob([bytes]), path.basename(filePath));
      }
      return form;
    };
    const doUpload = (info: HostInfo) =>
      fetch(`${info.url}${raw}`, {
        method: 'POST',
        headers: { authorization: `Bearer ${info.token}` },
        body: buildForm(),
      });
    let response = await doUpload(hostInfo);
    if (response.status === 401) {
      const fresh = readHostInfo();
      if (fresh) {
        hostInfo = fresh;
        response = await doUpload(hostInfo);
      }
    }
    const text = await response.text();
    if (!response.ok) throw new Error(text || `HTTP ${response.status}`);
    const parsed = text ? JSON.parse(text) : {};
    return { canceled: false, files: parsed?.files ?? [] };
  });

  /** Download a bot workspace file via host bridge — either open in default app or save via dialog. */
  ipcMain.handle(
    'host:downloadFile',
    async (_event, payload: { path: string; suggestedName: string; mode?: 'save' | 'open' }) => {
      if (!hostInfo) throw new Error('host not ready');
      const raw = String(payload?.path ?? '');
      if (!raw.startsWith('/bots/') || raw.startsWith('//') || /[\r\n]/.test(raw)) {
        throw new Error('invalid download path');
      }
      const doFetch = (info: HostInfo) =>
        fetch(`${info.url}${raw}`, {
          headers: { authorization: `Bearer ${info.token}` },
        });
      let response = await doFetch(hostInfo);
      if (response.status === 401) {
        const fresh = readHostInfo();
        if (fresh) {
          hostInfo = fresh;
          response = await doFetch(hostInfo);
        }
      }
      if (!response.ok) {
        const errText = await response.text().catch(() => '');
        throw new Error(errText || `HTTP ${response.status}`);
      }
      const buffer = Buffer.from(await response.arrayBuffer());
      const safeName =
        path
          .basename(String(payload?.suggestedName ?? 'file'))
          .replace(/[<>:"/\\|?*\x00-\x1f]/g, '_') || 'file';

      if (payload?.mode === 'open') {
        const tmpDir = path.join(app.getPath('temp'), 'botbuddy-files');
        mkdirSync(tmpDir, { recursive: true });
        const dest = path.join(tmpDir, `${Date.now()}-${safeName}`);
        writeFileSync(dest, buffer);
        const openError = await shell.openPath(dest);
        if (openError) throw new Error(openError);
        return { canceled: false, savedPath: dest };
      }

      const save = await dialog.showSaveDialog({ defaultPath: safeName });
      if (save.canceled || !save.filePath) return { canceled: true };
      writeFileSync(save.filePath, buffer);
      return { canceled: false, savedPath: save.filePath };
    },
  );

  ipcMain.handle('dialog:pickFolder', async () => {
    const result = await dialog.showOpenDialog({ properties: ['openDirectory', 'createDirectory'] });
    return result.canceled ? null : result.filePaths[0];
  });

  ipcMain.on('window:minimize', () => mainWindow?.minimize());
  ipcMain.on('window:maximize', () => {
    if (!mainWindow) return;
    if (mainWindow.isMaximized()) mainWindow.unmaximize();
    else mainWindow.maximize();
  });
  ipcMain.on('window:close', () => mainWindow?.hide());
}

app.setAppUserModelId('com.botbuddy.app');

const gotLock = app.requestSingleInstanceLock();
if (!gotLock) {
  app.quit();
} else {
  app.on('second-instance', () => {
    showMainWindow();
  });

  app.whenReady().then(async () => {
    Menu.setApplicationMenu(null);
    registerIpc();
    createWindow();
    createTray();
    registerKillHotkey();
    setInterval(() => {
      void refreshTray();
      // Health watch: catches hosts killed externally (no child exit event fires then).
      void (async () => {
        if (quitting || hostChild || !hostInfo) return;
        if (!(await health(hostInfo))) scheduleRespawn();
      })();
    }, 20_000);
    try {
      hostInfo = await ensureHost();
      mainWindow?.webContents.send('host:ready', { version: hostInfo.version ?? '' });
      void connectEvents(hostInfo);
      void refreshTray();
    } catch (error) {
      mainWindow?.webContents.send('host:error', String(error));
      scheduleRespawn();
    }
  });

  app.on('will-quit', () => {
    try {
      globalShortcut.unregisterAll();
    } catch {
      /* ignore */
    }
  });

  app.on('window-all-closed', () => {
    // Tray app: keep running on Windows until quit.
    if (process.platform !== 'win32') app.quit();
  });

  app.on('before-quit', () => {
    quitting = true;
    sseAbort?.abort();
    // Whole tree: in-flight ZCode turns must not outlive the app.
    if (hostChild?.pid) killProcessTree(hostChild.pid);
  });
}
