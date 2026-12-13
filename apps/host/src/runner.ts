import { execFileSync, spawn, type ChildProcess } from 'node:child_process';
import { copyFileSync, existsSync, mkdirSync, statSync } from 'node:fs';
import path from 'node:path';
import readline from 'node:readline';
import { appHome, hostFile } from './paths.js';
import { log } from './logger.js';
import { applyModelForSpawn, parseModelRef } from './models.js';

export interface RunnerOptions {
  runId: string;
  botId: string;
  cwd: string;
  prompt: string;
  mode: string;
  resumeSessionId?: string;
  disallowedTools?: string[];
  /** `provider/model` or `provider/model$level`; applied via a short-lived default-model write. */
  model?: string;
  timeoutMs?: number;
  onEvent: (event: { type: string; payload: any }) => void;
  onSpawn?: (pid: number) => void;
}

export interface RunnerResult {
  sessionId?: string;
  response?: string;
  usage?: unknown;
  model?: string;
  exitCode: number | null;
  timedOut: boolean;
  stderrTail: string;
}

const DEFAULT_NODE = 'C:/Users/atavi/AppData/Local/zcode-tools/node-v24.22.1-win-x64/node.exe';
const DEFAULT_ZCODE = 'C:/Program Files/ZCode/resources/glm/zcode.cjs';

export function resolveNode(): string {
  const candidates = [
    process.env.BOTBUDDY_NODE,
    DEFAULT_NODE,
    process.execPath,
  ].filter(Boolean) as string[];
  for (const candidate of candidates) {
    try {
      if (existsSync(candidate)) return candidate;
    } catch {
      /* ignore */
    }
  }
  return 'node';
}

export function resolveZcode(): string {
  const candidates = [process.env.BOTBUDDY_ZCODE_CLI, DEFAULT_ZCODE].filter(Boolean) as string[];
  for (const candidate of candidates) {
    if (existsSync(candidate)) return candidate;
  }
  return DEFAULT_ZCODE;
}

/**
 * The CLI resolves its built-in provider config relative to ITS OWN entry dir:
 * `<entryDir>/provider/zcode-builtin.json`, then `<entryDir>/../../../../../config/provider/…`.
 * The Dec-2026 ZCode app update moved zcode.cjs two levels shallower AND the provider
 * config from `glm/provider/` to `resources/config/provider/`, breaking both candidates
 * for every spawn ("无法定位 CLI ZCode Built-in Provider Config").
 *
 * Fix: mirror the entry + provider config into a user-writable dir so candidate 1 hits.
 * Program Files is not writable, so the mirror is the only admin-free option. Re-syncs
 * whenever the source bundle changes (app updates), and falls back to the source entry
 * on any mirror failure so a broken mirror can never make things worse.
 */
export function findBuiltinProviderConfig(entryPath: string): string | null {
  const entryDir = path.dirname(path.resolve(entryPath));
  const candidates = [
    path.join(entryDir, 'provider', 'zcode-builtin.json'),
    path.join(entryDir, '..', 'config', 'provider', 'zcode-builtin.json'),
  ];
  for (const candidate of candidates) {
    try {
      if (existsSync(candidate)) return candidate;
    } catch {
      /* ignore */
    }
  }
  return null;
}

export function resolveZcodeSpawnEntry(sourceEntry = resolveZcode(), mirrorDir = path.join(appHome, 'zcode-cli')): string {
  try {
    if (existsSync(path.join(path.dirname(path.resolve(sourceEntry)), 'provider', 'zcode-builtin.json'))) {
      return sourceEntry; // original layout — the CLI can find its own config
    }
    const builtin = findBuiltinProviderConfig(sourceEntry);
    if (!builtin) return sourceEntry; // nothing to fix; let the CLI report its own error
    const entryDir = path.dirname(path.resolve(sourceEntry));
    mkdirSync(path.join(mirrorDir, 'provider'), { recursive: true });
    const mirrorEntry = path.join(mirrorDir, 'zcode.cjs');
    const source = statSync(sourceEntry);
    const stale =
      !existsSync(mirrorEntry) ||
      statSync(mirrorEntry).size !== source.size ||
      statSync(mirrorEntry).mtimeMs !== source.mtimeMs;
    if (stale) copyFileSync(sourceEntry, mirrorEntry);
    copyFileSync(builtin, path.join(mirrorDir, 'provider', 'zcode-builtin.json'));
    // Sibling asset dirs (packages/, node-runtime/) may be loaded relative to the entry.
    // Junction them (no admin required) so the mirror tracks app updates for free.
    for (const name of ['packages', 'node-runtime']) {
      const link = path.join(mirrorDir, name);
      const target = path.join(entryDir, name);
      if (existsSync(target) && !existsSync(link)) {
        try {
          execFileSync('cmd.exe', ['/c', 'mklink', '/J', link, target], { windowsHide: true, stdio: 'ignore' });
        } catch (error) {
          log.warn({ error, name }, 'zcode cli mirror junction failed');
        }
      }
    }
    return mirrorEntry;
  } catch (error) {
    log.warn({ error }, 'zcode cli mirror failed; spawning the source entry');
    return sourceEntry;
  }
}

function killTree(pid: number | undefined): void {
  if (!pid) return;
  try {
    spawn('taskkill', ['/PID', String(pid), '/T', '/F'], { windowsHide: true, stdio: 'ignore' });
  } catch {
    try {
      process.kill(pid);
    } catch {
      /* already gone */
    }
  }
}

/**
 * The CLI invocation for one run — extracted so tests can pin the flag wiring
 * (HW-13: a bot's disabled-tool list must land in --disallowed-tools verbatim).
 */
export function buildSpawnArgs(
  options: Pick<RunnerOptions, 'prompt' | 'cwd' | 'mode' | 'resumeSessionId' | 'disallowedTools'>,
  zcode: string = resolveZcodeSpawnEntry(),
): string[] {
  const args = [
    zcode,
    '--prompt',
    options.prompt,
    '--cwd',
    options.cwd,
    '--mode',
    options.mode,
    '--output-format',
    'stream-json',
    '--no-color',
    '--locale',
    'en-US',
  ];
  if (options.resumeSessionId) args.push('--resume', options.resumeSessionId);
  if (options.disallowedTools?.length) args.push('--disallowed-tools', options.disallowedTools.join(','));
  return args;
}

export class ZcodeRunner {
  private active = new Map<string, ChildProcess>();
  /** Serializes model write → spawn → restore so concurrent spawns cannot interleave defaults. */
  private spawnChain: Promise<unknown> = Promise.resolve();

  private queueSpawn<T>(fn: () => Promise<T>): Promise<T> {
    const next = this.spawnChain.then(fn, fn);
    this.spawnChain = next.then(
      () => undefined,
      () => undefined,
    );
    return next;
  }

  isRunning(runId: string): boolean {
    return this.active.has(runId);
  }

  cancel(runId: string): void {
    const child = this.active.get(runId);
    if (child) {
      killTree(child.pid);
      this.active.delete(runId);
    }
  }

  cancelAll(): void {
    for (const [, child] of this.active) killTree(child.pid);
    this.active.clear();
  }

  async run(options: RunnerOptions): Promise<RunnerResult> {
    const node = resolveNode();
    const zcode = resolveZcodeSpawnEntry();
    const args = buildSpawnArgs(options, zcode);

    const env: NodeJS.ProcessEnv = {
      ...process.env,
      BOTBUDDY_RUN_ID: options.runId,
      BOTBUDDY_BOT_ID: options.botId,
      BOTBUDDY_HOST_FILE: hostFile,
      NO_COLOR: '1',
    };

    // Spawn under the model mutex: write the requested default model, start the child,
    // restore the original provider config once the child produced output (the CLI reads
    // the default before its first stdout line) or 2 s elapsed.
    const child = await this.queueSpawn(async () => {
      let restore = (): void => {};
      if (options.model) {
        const ref = parseModelRef(options.model);
        if (ref) restore = applyModelForSpawn(ref);
        else log.warn({ model: options.model }, 'unparseable model ref; using CLI default');
      }
      const proc = spawn(node, args, {
        cwd: options.cwd,
        env,
        windowsHide: true,
        stdio: ['ignore', 'pipe', 'pipe'],
      });
      this.active.set(options.runId, proc);
      if (proc.pid) options.onSpawn?.(proc.pid);
      await new Promise<void>((resolve) => {
        let done = false;
        const finish = (): void => {
          if (done) return;
          done = true;
          restore();
          resolve();
        };
        const timer = setTimeout(finish, 2000);
        proc.stdout?.once('data', () => {
          clearTimeout(timer);
          finish();
        });
        proc.once('error', () => {
          clearTimeout(timer);
          finish();
        });
        proc.once('close', () => {
          clearTimeout(timer);
          finish();
        });
      });
      return proc;
    });

    let stderr = '';
    let resultSessionId: string | undefined;
    let resultResponse: string | undefined;
    let usage: unknown;
    let turnResponse: string | undefined;
    let resultModel: string | undefined;
    let timedOut = false;
    let seq = 0;
    const emit = (type: string, payload: any) => {
      seq += 1;
      options.onEvent({ type, payload: { v: 1, seq, runId: options.runId, ts: new Date().toISOString(), type, ...payload } });
    };

    const timeoutMs = options.timeoutMs ?? 15 * 60 * 1000;
    const timer = setTimeout(() => {
      timedOut = true;
      killTree(child.pid);
    }, timeoutMs);

    child.stderr?.setEncoding('utf8');
    child.stderr?.on('data', (chunk: string) => {
      stderr += chunk;
      if (stderr.length > 200_000) stderr = stderr.slice(-200_000);
    });

    const rl = readline.createInterface({ input: child.stdout!, crlfDelay: Infinity });
    rl.on('line', (line) => {
      const trimmed = line.trim();
      if (!trimmed) return;
      let event: any;
      try {
        event = JSON.parse(trimmed);
      } catch {
        log.debug({ runId: options.runId, line: trimmed.slice(0, 200) }, 'unparsed zcode line');
        return;
      }
      const type = String(event.type ?? '');
      const payload = event.payload ?? {};

      if (type === 'result') {
        resultSessionId = event.sessionId ?? resultSessionId;
        resultResponse = event.response ?? resultResponse;
        usage = event.usage ?? usage;
        resultModel =
          (typeof event.model === 'string' && event.model) ||
          (typeof event.modelInfo?.id === 'string' && event.modelInfo.id) ||
          resultModel;
        return;
      }
      if (type === 'model.streaming') {
        const kind = String(payload.kind ?? '');
        const delta = String(payload.delta ?? '');
        if (kind === 'text_delta' && delta) emit('assistant.delta', { text: delta });
        else if (kind === 'reasoning_delta' && delta) emit('reasoning.delta', { text: delta });
        return;
      }
      if (type === 'tool.updated') {
        const kind = String(payload.kind ?? '');
        if (kind === 'scheduled' || kind === 'started') {
          emit('tool.use', {
            toolCallId: payload.toolCallId,
            name: payload.toolName ?? 'tool',
            input: payload.input ?? {},
          });
        } else if (kind === 'result') {
          emit('tool.result', {
            toolCallId: payload.toolCallId,
            name: payload.toolName,
            ok: Boolean(payload.result?.success ?? !payload.result?.error),
            summary: String(payload.result?.content ?? payload.result?.error ?? '').slice(0, 800),
          });
        }
        return;
      }
      if (type === 'turn.completed') {
        turnResponse = payload.response ?? turnResponse;
        resultSessionId = event.sessionId ?? resultSessionId;
        return;
      }
      if (type === 'session.updated') {
        const sel = payload.modelSelection;
        if (sel && typeof sel.providerId === 'string' && typeof sel.modelId === 'string') {
          resultModel = `${sel.providerId}/${sel.modelId}`;
        }
        if (payload.status === 'error') {
          emit('error', { code: 'session_error', message: String(payload.error ?? 'session error') });
        }
      }
    });

    const exitCode = await new Promise<number | null>((resolve) => {
      child.on('error', (error) => {
        stderr += `\nspawn error: ${error.message}`;
      });
      child.on('close', (code) => resolve(code));
    });
    clearTimeout(timer);
    rl.close();
    this.active.delete(options.runId);

    return {
      sessionId: resultSessionId,
      response: resultResponse ?? turnResponse,
      usage,
      model: resultModel ?? options.model,
      exitCode,
      timedOut,
      stderrTail: stderr.slice(-4000),
    };
  }
}
