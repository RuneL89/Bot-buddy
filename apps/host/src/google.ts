import { createServer, type Server } from 'node:http';
import { randomBytes } from 'node:crypto';
import { google } from 'googleapis';
import type { Store } from './store.js';
import type { Vault } from './vault.js';
import { log } from './logger.js';
import { newId } from './store.js';

const SCOPES = [
  'https://www.googleapis.com/auth/gmail.modify',
  'https://www.googleapis.com/auth/gmail.send',
  'https://www.googleapis.com/auth/calendar.events',
];

const REDIRECT_PORT = 53682;
const REDIRECT_URI = `http://127.0.0.1:${REDIRECT_PORT}/oauth/callback`;

interface ClientConfig {
  clientId: string;
  clientSecret: string;
}

interface StoredTokens {
  access_token?: string | null;
  refresh_token?: string | null;
  expiry_date?: number | null;
  scope?: string;
  token_type?: string | null;
}

export class GoogleConnector {
  private pending: { state: string; server: Server } | null = null;

  constructor(
    private readonly store: Store,
    private readonly vault: Vault,
  ) {}

  clientConfig(): ClientConfig | null {
    const raw = this.vault.get('google/client');
    if (!raw) return null;
    try {
      const parsed = JSON.parse(raw) as ClientConfig;
      if (!parsed.clientId || !parsed.clientSecret) return null;
      return parsed;
    } catch {
      return null;
    }
  }

  setClientConfig(clientId: string, clientSecret: string): void {
    this.vault.put('google/client', JSON.stringify({ clientId, clientSecret }));
  }

  listAccounts(): any[] {
    return this.store.db.prepare("SELECT * FROM connectors WHERE kind = 'google'").all();
  }

  async startFlow(emailHint?: string): Promise<{ url: string }> {
    const config = this.clientConfig();
    if (!config) throw new Error('Google OAuth client is not configured (client id/secret missing)');

    if (this.pending) {
      try {
        this.pending.server.close();
      } catch {
        /* ignore */
      }
      this.pending = null;
    }

    const oauth = new google.auth.OAuth2(config.clientId, config.clientSecret, REDIRECT_URI);
    const state = randomBytes(16).toString('hex');
    const url = oauth.generateAuthUrl({
      access_type: 'offline',
      prompt: 'consent',
      scope: SCOPES,
      state,
      login_hint: emailHint,
    });

    const server = createServer((req, res) => {
      const requestUrl = new URL(req.url ?? '/', `http://127.0.0.1:${REDIRECT_PORT}`);
      if (requestUrl.pathname !== '/oauth/callback') {
        res.writeHead(404).end('not found');
        return;
      }
      const code = requestUrl.searchParams.get('code');
      const returnedState = requestUrl.searchParams.get('state');
      if (!code || returnedState !== state) {
        res.writeHead(400).end('OAuth state or code invalid');
        return;
      }
      void this.finishFlow(oauth, code)
        .then((email) => {
          res.writeHead(200, { 'content-type': 'text/html' });
          res.end(
            `<html><body style="font-family:Segoe UI;background:#0b0d12;color:#e9edf7;padding:40px"><h2>Bot Buddy connected</h2><p>${email} is ready. You can close this tab.</p></body></html>`,
          );
        })
        .catch((error) => {
          log.error({ error }, 'Google OAuth exchange failed');
          res.writeHead(500, { 'content-type': 'text/html' });
          res.end(`<h2>Connection failed</h2><pre>${String(error)}</pre>`);
        })
        .finally(() => {
          setTimeout(() => server.close(), 1000);
          this.pending = null;
        });
    });

    await new Promise<void>((resolve, reject) => {
      server.once('error', reject);
      server.listen(REDIRECT_PORT, '127.0.0.1', () => resolve());
    });
    this.pending = { state, server };
    return { url };
  }

  private async finishFlow(oauth: any, code: string): Promise<string> {
    const { tokens } = await oauth.getToken(code);
    oauth.setCredentials(tokens);
    const userinfo = await google.oauth2({ version: 'v2', auth: oauth }).userinfo.get();
    const email = userinfo.data.email ?? 'unknown';
    const id = newId('conn');
    const tokenRef = `google/${id}`;
    this.vault.put(
      tokenRef,
      JSON.stringify({
        access_token: tokens.access_token,
        refresh_token: tokens.refresh_token,
        expiry_date: tokens.expiry_date,
        scope: tokens.scope,
        token_type: tokens.token_type,
      }),
    );
    this.store.db
      .prepare(
        'INSERT INTO connectors (id, kind, email, auth_mode, scopes, token_ref, status, created_at, last_sync_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)',
      )
      .run(
        id,
        'google',
        email,
        'personal',
        SCOPES.join(' '),
        tokenRef,
        'connected',
        new Date().toISOString(),
        null,
      );
    this.store.appendAudit({ actor: 'owner', decision: 'connect', resultSummary: `Google account ${email}` });
    return email;
  }

  async accessToken(account?: string): Promise<{ accessToken: string; email: string; connector: any }> {
    const config = this.clientConfig();
    if (!config) throw new Error('Google OAuth client is not configured');
    const accounts = this.listAccounts();
    if (!accounts.length) throw new Error('No Google account connected');
    const connector = account
      ? accounts.find((row) => row.email === account || row.id === account)
      : accounts[0];
    if (!connector) throw new Error(`Google account not found: ${account}`);

    const raw = this.vault.get(connector.token_ref);
    if (!raw) throw new Error('Google token missing from vault');
    const tokens = JSON.parse(raw) as StoredTokens;
    const oauth = new google.auth.OAuth2(config.clientId, config.clientSecret, REDIRECT_URI);
    oauth.setCredentials(tokens);

    if (!tokens.access_token || !tokens.expiry_date || tokens.expiry_date < Date.now() + 60_000) {
      const refreshed = await oauth.getAccessToken();
      const next = { ...tokens, access_token: refreshed.token ?? tokens.access_token, expiry_date: Date.now() + 3500_000 };
      this.vault.put(connector.token_ref, JSON.stringify(next));
      this.store.db
        .prepare("UPDATE connectors SET status = 'connected', last_sync_at = ? WHERE id = ?")
        .run(new Date().toISOString(), connector.id);
      tokens.access_token = next.access_token;
    }

    if (!tokens.access_token) throw new Error('Google access token unavailable');
    return { accessToken: tokens.access_token, email: connector.email, connector };
  }

  remove(id: string): void {
    const row = this.store.db.prepare('SELECT * FROM connectors WHERE id = ?').get(id) as any;
    if (row) {
      this.vault.delete(row.token_ref);
      this.store.db.prepare('DELETE FROM connectors WHERE id = ?').run(id);
    }
  }
}

export { SCOPES, REDIRECT_URI };
