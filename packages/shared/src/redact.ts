const SECRET_KEY =
  /^(password|passwd|pwd|secret|token|access_token|refresh_token|id_token|api[_-]?key|apikey|authorization|cookie|set-cookie|cvv|cvc|card[_-]?number|pan|private[_-]?key)$/i;

const SECRET_VALUE_PATTERNS: Array<[RegExp, string]> = [
  [/sk-[A-Za-z0-9_-]{16,}/g, '[redacted-api-key]'],
  [/Bearer\s+[A-Za-z0-9._-]{12,}/gi, 'Bearer [redacted]'],
  [/\b(?:\d[ -]?){13,19}\b/g, '[redacted-card]'],
  [/-----BEGIN [A-Z ]*PRIVATE KEY-----[\s\S]*?-----END [A-Z ]*PRIVATE KEY-----/g, '[redacted-private-key]'],
];

export function redactText(input: string): string {
  let out = input;
  for (const [re, replacement] of SECRET_VALUE_PATTERNS) {
    out = out.replace(re, replacement);
  }
  return out;
}

export function redactObject(value: unknown, depth = 0): unknown {
  if (depth > 8) return '[depth-limit]';
  if (value == null) return value;
  if (typeof value === 'string') return redactText(value);
  if (typeof value !== 'object') return value;
  if (Array.isArray(value)) return value.map((item) => redactObject(item, depth + 1));
  const out: Record<string, unknown> = {};
  for (const [key, item] of Object.entries(value as Record<string, unknown>)) {
    out[key] = SECRET_KEY.test(key) ? '[redacted]' : redactObject(item, depth + 1);
  }
  return out;
}

export function canonicalJson(value: unknown): string {
  if (value === null || typeof value !== 'object') return JSON.stringify(value);
  if (Array.isArray(value)) return `[${value.map(canonicalJson).join(',')}]`;
  const obj = value as Record<string, unknown>;
  // Explicit `undefined` values (e.g. `taskId: x ?? undefined`) would otherwise emit
  // literal `undefined` and produce unparseable audit bodies — drop them like JSON.stringify does.
  const keys = Object.keys(obj)
    .filter((k) => obj[k] !== undefined)
    .sort();
  return `{${keys.map((k) => `${JSON.stringify(k)}:${canonicalJson(obj[k])}`).join(',')}}`;
}

export function truncate(input: string, max = 400): string {
  if (input.length <= max) return input;
  return `${input.slice(0, max)}… (${input.length} chars)`;
}
