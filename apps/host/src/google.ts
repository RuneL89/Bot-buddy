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
  // calendar.events alone cannot enumerate calendars (calendarList.list returns
  // "insufficient authentication scopes"), which breaks the calendar MCP's
  // list_calendars tool.
  'https://www.googleapis.com/auth/calendar.readonly',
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
      // Wait for the old listener to actually release the port. close() is asynchronous and
      // Windows happily double-binds the same port, which used to send the new flow's
      // callback to the previous server (state mismatch) instead of this one.
      const previous = this.pending.server;
      this.pending = null;
      await new Promise<void>((resolve) => {
        let settled = false;
        const finish = () => {
          if (!settled) {
            settled = true;
            resolve();
          }
        };
        previous.once('close', finish);
        try {
          previous.close(finish);
        } catch {
          finish();
        }
        setTimeout(finish, 1500).unref?.();
      });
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
        // A rejected callback must release this listener. Leaking it kept port 53682 bound
        // forever, so every later consent redirect hit the wrong server and failed.
        try {
          server.close();
        } catch {
          /* ignore */
        }
        if (this.pending?.state === state) this.pending = null;
        return;
      }
      void this.finishFlow(config, code)
        .then((email) => {
          res.writeHead(200, { 'content-type': 'text/html' });
          res.end(
            `<html><body style="font-family:Segoe UI;background:#0b0d12;color:#e9edf7;padding:40px"><h2>Bot Buddy connected</h2><p>${email} is ready. You can close this tab.</p></body></html>`,
          );
        })
        .catch((error) => {
          const detail = error instanceof Error ? error.message : String(error);
          log.error({ detail }, 'Google OAuth exchange failed');
          res.writeHead(500, { 'content-type': 'text/html' });
          res.end(`<h2>Connection failed</h2><pre>${detail}</pre>`);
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

  /** OAuth token endpoint over plain fetch — googleapis 9.x proved unreliable here. */
  private async tokenEndpoint(params: Record<string, string>): Promise<any> {
    const resp = await fetch('https://oauth2.googleapis.com/token', {
      method: 'POST',
      headers: { 'content-type': 'application/x-www-form-urlencoded' },
      body: new URLSearchParams(params),
    });
    const body = await resp.json();
    if (!resp.ok) {
      throw new Error(`token endpoint returned HTTP ${resp.status}: ${JSON.stringify(body).slice(0, 300)}`);
    }
    return body;
  }

  private async finishFlow(config: { clientId: string; clientSecret: string }, code: string): Promise<string> {
    const tokens = await this.tokenEndpoint({
      code,
      client_id: config.clientId,
      client_secret: config.clientSecret,
      redirect_uri: REDIRECT_URI,
      grant_type: 'authorization_code',
    });
    const accessToken = String(tokens.access_token ?? '');
    if (!accessToken) {
      throw new Error(`token exchange returned no access token (fields: ${Object.keys(tokens).join(', ')})`);
    }
    // Safe metadata only — never the token value itself.
    log.info(
      { tokenPrefix: accessToken.slice(0, 5), tokenLen: accessToken.length, hasRefresh: Boolean(tokens.refresh_token) },
      'google token exchange ok',
    );
    let email = 'unknown';
    const gmailProfile = await fetch('https://gmail.googleapis.com/gmail/v1/users/me/profile', {
      headers: { authorization: `Bearer ${accessToken}` },
    });
    if (gmailProfile.ok) {
      const profile = (await gmailProfile.json()) as { emailAddress?: string };
      email = profile.emailAddress ?? email;
    } else {
      // userinfo is the conventional source; try it, but the Gmail profile above is
      // authoritative for the connected mailbox either way.
      const alt = await fetch('https://www.googleapis.com/oauth2/v2/userinfo', {
        headers: { authorization: `Bearer ${accessToken}` },
      });
      if (alt.ok) {
        const userinfo = (await alt.json()) as { email?: string };
        email = userinfo.email ?? email;
      } else {
        log.warn(
          { gmailStatus: gmailProfile.status, altStatus: alt.status },
          'could not read profile; storing account as unknown — check scopes',
        );
      }
    }
    const id = newId('conn');
    // Re-connecting an address must replace its previous grant. accessToken() picks the
    // first row matching the email, so a stale older row would shadow the new token and
    // every call would keep failing with invalid_grant.
    for (const existing of this.listAccounts().filter((row) => row.email === email)) {
      try {
        this.vault.delete(existing.token_ref);
      } catch {
        /* a missing vault entry must not block the new connection */
      }
      this.store.db.prepare('DELETE FROM connectors WHERE id = ?').run(existing.id);
    }
    const tokenRef = `google/${id}`;
    this.vault.put(
      tokenRef,
      JSON.stringify({
        access_token: accessToken,
        refresh_token: tokens.refresh_token,
        expiry_date: Date.now() + (Number(tokens.expires_in ?? 3500) - 60) * 1000,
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

    if (!tokens.access_token || !tokens.expiry_date || tokens.expiry_date < Date.now() + 60_000) {
      if (!tokens.refresh_token) throw new Error('Google refresh token missing from vault');
      const refreshed = await this.tokenEndpoint({
        client_id: config.clientId,
        client_secret: config.clientSecret,
        refresh_token: tokens.refresh_token,
        grant_type: 'refresh_token',
      });
      const next = {
        ...tokens,
        access_token: String(refreshed.access_token ?? tokens.access_token),
        expiry_date: Date.now() + (Number(refreshed.expires_in ?? 3500) - 60) * 1000,
      };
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
