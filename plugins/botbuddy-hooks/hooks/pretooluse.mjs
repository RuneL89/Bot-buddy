import { readFileSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';

function readStdin() {
  return new Promise((resolve) => {
    let data = '';
    process.stdin.setEncoding('utf8');
    process.stdin.on('data', (chunk) => (data += chunk));
    process.stdin.on('end', () => resolve(data));
  });
}

function hostFile() {
  if (process.env.BOTBUDDY_HOST_FILE) return process.env.BOTBUDDY_HOST_FILE;
  const local = process.env.LOCALAPPDATA || path.join(os.homedir(), 'AppData', 'Local');
  return path.join(local, 'Bot Buddy', 'run', 'host.json');
}

function emit(decision, reason) {
  process.stdout.write(
    JSON.stringify({
      hookSpecificOutput: {
        hookEventName: 'PreToolUse',
        permissionDecision: decision,
        permissionDecisionReason: reason,
      },
    }),
  );
}

async function main() {
  const raw = await readStdin();
  let input;
  try {
    input = JSON.parse(raw);
  } catch {
    process.exit(1);
  }

  // Only Bot Buddy-spawned runs are gated. Normal ZCode sessions get no decision.
  const runId = process.env.BOTBUDDY_RUN_ID;
  const botId = process.env.BOTBUDDY_BOT_ID;
  if (!runId) return;

  let host;
  try {
    host = JSON.parse(readFileSync(hostFile(), 'utf8'));
  } catch {
    emit('deny', 'Bot Buddy host is not running; action blocked (fail closed)');
    return;
  }

  try {
    const response = await fetch(`${host.url}/internal/hooks/pretooluse`, {
      method: 'POST',
      headers: {
        'content-type': 'application/json',
        authorization: `Bearer ${host.token}`,
      },
      body: JSON.stringify({ input, runId, botId }),
      signal: AbortSignal.timeout(88000),
    });
    if (!response.ok) {
      emit('deny', `Bot Buddy approval bridge error (${response.status})`);
      return;
    }
    const result = await response.json();
    emit(result.decision === 'allow' ? 'allow' : 'deny', result.reason ?? 'Bot Buddy decision');
  } catch (error) {
    emit('deny', `Bot Buddy approval pending or host unreachable: ${String(error).slice(0, 160)}`);
  }
}

main();
