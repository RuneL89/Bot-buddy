/**
 * Key-facts extraction for approval cards (sprint 7, R2-04; plan §4.4) — the desktop
 * port of the phone's `data/ApprovalFacts.kt`. Same families, same order, same fallback
 * so both surfaces of one decision read alike: command, recipient + subject, file path,
 * merchant + amount, site, operation, target; unknown tools fall back to the first ≤4
 * flat string arguments. Values arrive already redacted by the host (`args_redacted_json`),
 * so whatever survives here is safe to render.
 */

const FACT_VALUE_MAX = 140;
const FALLBACK_MAX = 4;

/** The action class as words, never a code (APPR-03). */
export function classInWords(actionClass: string): string {
  switch (actionClass) {
    case 'A5':
      return 'Payment';
    case 'A4':
      return 'Delete or security change';
    case 'A3':
      return 'Send or publish';
    default:
      return 'Everyday action';
  }
}

/** The card's loudest tone: payments and deletes get the red pill everywhere. */
export function isHighStakes(actionClass: string): boolean {
  return actionClass === 'A5' || actionClass === 'A4';
}

/** mcp__server__tool → [server, tool]; bare and dotted names pass through. */
function splitTool(tool: string): [string, string] {
  let cleaned = String(tool ?? '').trim();
  let server = '';
  if (cleaned.startsWith('mcp__')) {
    cleaned = cleaned.slice('mcp__'.length);
    const split = cleaned.lastIndexOf('__');
    if (split >= 0) {
      server = cleaned.slice(0, split);
      cleaned = cleaned.slice(split + 2);
    }
  }
  return [server.toLowerCase(), cleaned.split('.').pop()!.toLowerCase()];
}

function arg(obj: Record<string, unknown>, ...keys: string[]): string | null {
  for (const key of keys) {
    const value = obj[key];
    if (value === null || value === undefined) continue;
    const text = String(value).trim();
    if (text.length > 0) return text.slice(0, FACT_VALUE_MAX);
  }
  return null;
}

function argList(obj: Record<string, unknown>, key: string): string | null {
  const value = obj[key];
  if (!Array.isArray(value)) return null;
  const joined = value
    .map((entry) =>
      entry && typeof entry === 'object'
        ? String((entry as Record<string, unknown>).email ?? (entry as Record<string, unknown>).name ?? '')
        : String(entry ?? ''),
    )
    .filter((text) => text.length > 0)
    .join(', ');
  return joined.length > 0 ? joined.slice(0, FACT_VALUE_MAX) : null;
}

/** "https://shop.example.com/checkout" → "shop.example.com"; a non-URL passes through. */
function hostOf(value: string): string {
  try {
    return new URL(value).host.replace(/^www\./, '') || value;
  } catch {
    return value;
  }
}

export type Fact = [label: string, value: string];

/**
 * The key facts for one approval, as label/value rows in display order (mirrors
 * factsFor in apps/mobile/.../data/ApprovalFacts.kt — keep the two in step).
 */
export function factsFor(tool: string, argsJson: string): Fact[] {
  let args: Record<string, unknown>;
  try {
    const parsed = JSON.parse(argsJson || '{}');
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) return [];
    args = parsed as Record<string, unknown>;
  } catch {
    return [];
  }
  const [server, base] = splitTool(tool);

  // Office (ArtCraft) first: their generic verbs (run_command …) must not be mistaken
  // for the shell family — the server is what decides the reading.
  if (['pdfcraft', 'photocraft', 'wordcraft', 'deckcraft', 'gridcraft'].includes(server) || server.includes('office')) {
    const rows: Fact[] = [];
    const operation = arg(args, 'command', 'commandId', 'action');
    const file = arg(args, 'file_path', 'path', 'filePath', 'target_file');
    if (operation) rows.push(['Operation', operation]);
    if (file) rows.push(['File', file]);
    return rows;
  }

  if (['bash', 'shell', 'run_command', 'terminal', 'execute'].includes(base) || server.includes('shell')) {
    const command = arg(args, 'command', 'cmd', 'script');
    return command ? [['Command', command]] : [];
  }

  if (['write', 'edit', 'applypatch', 'multiedit'].includes(base)) {
    const rows: Fact[] = [];
    const file = arg(args, 'file_path', 'path', 'filePath', 'target_file');
    const change = arg(args, 'new_string', 'content');
    if (file) rows.push(['File', file]);
    if (change) rows.push(['Change', change]);
    return rows;
  }

  if (server.includes('gmail') || ['send', 'reply', 'forward', 'create_draft', 'draft', 'send_email'].includes(base)) {
    const rows: Fact[] = [];
    const to = arg(args, 'to', 'recipient', 'email') ?? argList(args, 'to');
    const subject = arg(args, 'subject');
    if (to) rows.push(['To', to]);
    if (subject) rows.push(['Subject', subject]);
    return rows;
  }

  if (server.includes('calendar') || ['create_event', 'update_event', 'delete_event'].includes(base)) {
    const rows: Fact[] = [];
    const event = arg(args, 'summary', 'title');
    const starts = arg(args, 'start', 'start_time', 'dateTime');
    if (event) rows.push(['Event', event]);
    if (starts) rows.push(['Starts', starts]);
    return rows;
  }

  if (
    base.includes('pay') ||
    base.includes('purchase') ||
    base.includes('checkout') ||
    base.includes('place_order') ||
    base.includes('submit_payment')
  ) {
    const rows: Fact[] = [];
    const merchant = arg(args, 'merchant', 'site', 'domain') ?? hostOf(arg(args, 'url') ?? '');
    const amount = arg(args, 'amount', 'amount_text', 'amountText', 'total', 'expected_total', 'price');
    const card = arg(args, 'card', 'card_id', 'cardId');
    if (merchant) rows.push(['Merchant', merchant]);
    if (amount) rows.push(['Amount', amount]);
    if (card) rows.push(['Card', card]);
    return rows;
  }

  if (['autofill_login', 'fill_login', 'fill_form'].includes(base)) {
    const rows: Fact[] = [];
    const site = arg(args, 'site', 'domain', 'merchant') ?? hostOf(arg(args, 'url') ?? '');
    const field = arg(args, 'field', 'selector');
    if (site) rows.push(['Site', site]);
    if (field) rows.push(['Field', field]);
    return rows;
  }

  if (base.includes('download') || base.includes('upload')) {
    const rows: Fact[] = [];
    const file = arg(args, 'filename', 'file', 'name');
    const from = arg(args, 'url', 'source');
    if (file) rows.push(['File', file]);
    if (from) rows.push(['From', from]);
    return rows;
  }

  if (['type', 'click', 'key', 'press', 'scroll'].includes(base)) {
    const rows: Fact[] = [];
    const text = arg(args, 'text', 'value');
    const target = arg(args, 'target', 'selector', 'x', 'y');
    const key = arg(args, 'key');
    if (text) rows.push(['Text', text]);
    if (target) rows.push(['Target', target]);
    if (key) rows.push(['Key', key]);
    return rows;
  }

  if (base.includes('delete') || base.includes('remove') || base.includes('trash')) {
    const target = arg(args, 'id', 'path', 'file_path', 'name', 'query');
    return target ? [['Target', target]] : [];
  }

  return fallbackFacts(args);
}

/** First ≤4 flat string arguments as rows; objects/arrays/nulls are skipped.
 *  Keys read sorted — same rule as the phone port (stable cards across reads). */
export function fallbackFacts(args: Record<string, unknown>): Fact[] {
  const rows: Fact[] = [];
  const keys = Object.keys(args).sort();
  for (const key of keys) {
    if (rows.length >= FALLBACK_MAX) break;
    const value = args[key];
    if (value === null || value === undefined) continue;
    if (typeof value === 'object') continue;
    const text = String(value).trim();
    if (text.length === 0) continue;
    rows.push([key, text.slice(0, FACT_VALUE_MAX)]);
  }
  return rows;
}
