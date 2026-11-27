import { readFileSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';

export function hostFile() {
  if (process.env.BOTBUDDY_HOST_FILE) return process.env.BOTBUDDY_HOST_FILE;
  const local = process.env.LOCALAPPDATA || path.join(os.homedir(), 'AppData', 'Local');
  return path.join(local, 'Bot Buddy', 'run', 'host.json');
}

export function hostInfo() {
  return JSON.parse(readFileSync(hostFile(), 'utf8'));
}

export async function hostRequest(endpoint, method = 'GET', body = undefined) {
  const host = hostInfo();
  const response = await fetch(`${host.url}${endpoint}`, {
    method,
    headers: {
      'content-type': 'application/json',
      authorization: `Bearer ${host.token}`,
    },
    body: body === undefined ? undefined : JSON.stringify(body),
    signal: AbortSignal.timeout(20000),
  });
  if (!response.ok) throw new Error(`host ${response.status}: ${await response.text()}`);
  return response.json();
}

export function context() {
  return {
    runId: process.env.BOTBUDDY_RUN_ID,
    botId: process.env.BOTBUDDY_BOT_ID,
  };
}

export function text(value) {
  return { content: [{ type: 'text', text: typeof value === 'string' ? value : JSON.stringify(value) }] };
}

export function fail(message) {
  return { isError: true, content: [{ type: 'text', text: message }] };
}
