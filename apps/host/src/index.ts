import { randomBytes } from 'node:crypto';
import { EventEmitter } from 'node:events';
import { existsSync, readdirSync, rmSync, statSync, writeFileSync } from 'node:fs';
import path from 'node:path';
import { ApprovalManager } from './approvals.js';
import { GoogleConnector } from './google.js';
import { createGmailClient, GmailWatcher } from './gmail-watch.js';
import { log } from './logger.js';
import { backupsDir, botsRoot, ensureDirs, hostFile, screenshotsDir, version } from './paths.js';
import { PolicyEngine } from './policy.js';
import { ZcodeRunner } from './runner.js';
import { HostServer } from './server.js';
import { Store } from './store.js';
import { Vault } from './vault.js';
import { ensureBotWorkspace } from './workspace.js';

/** Boot housekeeping: daily DB backup (keep 7) + 30-day screenshot retention. */
function housekeeping(store: Store): void {
  try {
    const stamp = new Date().toISOString().slice(0, 10);
    const target = path.join(backupsDir, `botbuddy-${stamp}.sqlite`);
    if (!existsSync(target)) store.backupTo(target);
    const backups = readdirSync(backupsDir)
      .filter((file) => /^botbuddy-\d{4}-\d{2}-\d{2}\.sqlite$/.test(file))
      .sort();
    while (backups.length > 7) {
      const victim = backups.shift();
      if (victim) rmSync(path.join(backupsDir, victim), { force: true });
    }
  } catch (error) {
    log.warn({ error }, 'db backup failed');
  }
  try {
    const cutoff = Date.now() - 30 * 24 * 3600_000;
    for (const file of readdirSync(screenshotsDir)) {
      const full = path.join(screenshotsDir, file);
      try {
        if (statSync(full).mtimeMs < cutoff) rmSync(full, { force: true });
      } catch {
        /* racing with a write */
      }
    }
  } catch {
    /* no screenshots dir yet */
  }
}

async function main(): Promise<void> {
  ensureDirs();
  const store = new Store();
  store.recoverInterrupted();
  housekeeping(store);
  const bot = store.ensurePrimaryBot(path.join(botsRoot, 'primary'));
  ensureBotWorkspace(bot);

  const runner = new ZcodeRunner();
  const policy = new PolicyEngine(store);
  const approvals = new ApprovalManager(store, policy, new EventEmitter());
  const vault = new Vault();
  const googleConnector = new GoogleConnector(store, vault);
  const token = randomBytes(32).toString('hex');

  const server = new HostServer({
    store,
    runner,
    policy,
    approvals,
    google: googleConnector,
    vault,
    token,
  });
  const { port } = await server.listen();

  writeFileSync(
    hostFile,
    JSON.stringify(
      {
        url: `http://127.0.0.1:${port}`,
        token,
        pid: process.pid,
        version,
        startedAt: new Date().toISOString(),
      },
      null,
      2,
    ),
    { encoding: 'utf8', mode: 0o600 },
  );

  log.info({ port, hostFile }, 'Bot Buddy host listening');

  // Paired phone clients (Tailscale-only, device tokens, route allowlist).
  const tailnet = await server.listenTailnet();
  if (tailnet) log.info({ host: tailnet.host, ip: tailnet.ip, port: tailnet.port }, 'tailnet device listener up');
  try {
    const stale = store.revokeStaleDevices();
    if (stale.length) log.info({ devices: stale }, 'auto-revoked devices not seen in 90 days');
  } catch (error) {
    log.warn({ error }, 'device sweep failed');
  }

  const sweep = setInterval(() => approvals.sweep(), 30_000);
  sweep.unref();
  const tick = setInterval(() => {
    try {
      server.tick();
    } catch (error) {
      log.error({ error }, 'tick failed');
    }
  }, 10_000);
  tick.unref();

  const watcher = new GmailWatcher({
    store,
    accounts: () =>
      googleConnector
        .listAccounts()
        .map((row: any) => String(row.email ?? ''))
        .filter(Boolean),
    clientFactory: (account) => createGmailClient(googleConnector, account),
    paused: () => store.getSetting<boolean>('autonomyPaused', false) === true,
    onMessages: (account, messages) => {
      void server
        .handleGmailMessages(account, messages)
        .catch((error) => log.error({ error }, 'gmail message handling failed'));
    },
  });
  const pollSeconds = Math.max(30, Number(store.getSetting<number>('gmail.pollSeconds', 120)) || 120);
  const poller = setInterval(() => {
    void watcher.pollAll().catch((error) => log.error({ error }, 'gmail poll failed'));
  }, pollSeconds * 1000);
  poller.unref();

  const shutdown = async (signal: string) => {
    log.info({ signal }, 'shutting down host');
    clearInterval(sweep);
    clearInterval(tick);
    clearInterval(poller);
    runner.cancelAll();
    try {
      rmSync(hostFile, { force: true });
    } catch {
      /* ignore */
    }
    await server.close();
    store.close();
    process.exit(0);
  };

  process.on('SIGINT', () => void shutdown('SIGINT'));
  process.on('SIGTERM', () => void shutdown('SIGTERM'));
  process.on('uncaughtException', (error) => {
    log.error({ error }, 'uncaught exception');
  });
  process.on('unhandledRejection', (error) => {
    log.error({ error }, 'unhandled rejection');
  });
}

void main().catch((error) => {
  console.error(error);
  log.error({ error }, 'host failed to start');
  process.exit(1);
});
