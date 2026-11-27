import type { Store } from './store.js';

/**
 * Durable `page` waits. The tasks MCP server registers a wait like
 * "wait until a browser page reaches a state"; this poller (driven from the host tick)
 * re-attaches to the Bot Buddy Chrome profile over CDP and fires the wait when a page
 * matches — surviving MCP server restarts, unlike the in-run browser tools.
 */

export interface PageProbe {
  url(): string;
  text(): Promise<string>;
  hasSelector(selector: string): Promise<boolean>;
}

export interface ParsedPredicate {
  urlMatch?: RegExp;
  text?: string;
  selector?: string;
}

/** Parse a watch_page spec ({url, predicate}) into matchable conditions. */
export function parsePredicate(spec: any): ParsedPredicate {
  const out: ParsedPredicate = {};
  const url = String(spec?.url ?? '').trim();
  if (url) {
    try {
      out.urlMatch = new RegExp(url);
    } catch {
      out.urlMatch = undefined;
    }
  }
  const raw = String(spec?.predicate ?? '').trim();
  const textMatch = raw.match(/^text\s+(.+?)\s+appears$/i);
  const selectorMatch = raw.match(/^selector\s+(.+?)\s+appears$/i);
  if (selectorMatch) out.selector = selectorMatch[1];
  else if (textMatch) out.text = textMatch[1];
  else if (raw) out.text = raw;
  return out;
}

export async function evaluatePredicate(parsed: ParsedPredicate, probe: PageProbe): Promise<boolean> {
  try {
    if (parsed.urlMatch && !parsed.urlMatch.test(probe.url())) return false;
    if (parsed.selector && !(await probe.hasSelector(parsed.selector))) return false;
    if (parsed.text) {
      const body = (await probe.text()).toLowerCase();
      if (!body.includes(parsed.text.toLowerCase())) return false;
    }
    // No conditions at all → never matches (avoid spurious fires).
    return Boolean(parsed.urlMatch || parsed.selector || parsed.text);
  } catch {
    return false;
  }
}

export interface PageWaitPollerOpts {
  pages: () => Promise<PageProbe[]>;
  fire: (wait: any, detail: string) => void;
  paused?: () => boolean;
}

export class PageWaitPoller {
  private polling = false;

  constructor(
    private readonly store: Store,
    private readonly opts: PageWaitPollerOpts,
  ) {}

  async poll(): Promise<void> {
    if (this.polling || this.opts.paused?.()) return;
    const waits = this.store.listPendingWaits().filter((wait) => wait.kind === 'page');
    if (!waits.length) return;
    this.polling = true;
    try {
      let probes: PageProbe[];
      try {
        probes = await this.opts.pages();
      } catch {
        return; // Chrome not running; try again next tick
      }
      for (const wait of waits) {
        let spec: any = {};
        try {
          spec = JSON.parse(wait.spec_json ?? '{}');
        } catch {
          spec = {};
        }
        const task = this.store.getTask(wait.task_id);
        if (!task || ['cancelled', 'done', 'failed'].includes(task.status)) continue;
        const parsed = parsePredicate(spec);
        for (const probe of probes) {
          if (await evaluatePredicate(parsed, probe)) {
            this.store.fireWait(wait.id);
            this.store.updateTask(wait.task_id, { status: 'running' });
            this.opts.fire(
              wait,
              `Page state reached: ${spec.predicate ?? spec.url ?? 'condition met'} (on ${probe.url()})`,
            );
            break;
          }
        }
      }
    } finally {
      this.polling = false;
    }
  }
}
