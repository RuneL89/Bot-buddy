export interface BotLastChatSummary {
  sessionId: string;
  title: string;
  messageCount: number;
  lastActiveAt: string;
}

export type BotLiveStatus = 'idle' | 'working' | 'needs_you';

export interface BotSummary {
  id: string;
  slug: string;
  name: string;
  workspace_path: string;
  tagline: string | null;
  model: string | null;
  is_primary: number;
  isPrimary: boolean;
  hasAvatar: boolean;
  avatar_updated_at: string | null;
  avatarUpdatedAt: string | null;
  created_at: string;
  lastChat: BotLastChatSummary | null;
  status: BotLiveStatus;
  pendingCount: number;
}

export interface BotDetail extends BotSummary {
  personalityMd: string;
  purposeMd: string;
  disabledTools: string[];
}

export interface BotWizardProposal {
  name: string;
  slug: string;
  tagline: string;
  personalityMd: string;
  purposeMd: string;
  recommendedDisabledTools: string[];
  mascotBrief: string;
}

export interface BotFileEntry {
  folder: 'files' | 'outputs';
  name: string;
  relativePath: string;
  size: number;
  mtime: string;
}

export interface ModelOption {
  id: string;
  label?: string;
  reasoningLevels?: string[];
}

export interface ModelProvider {
  id: string;
  label: string;
  source: string;
  enabled: boolean;
  models: ModelOption[];
}

export interface ModelInventory {
  providers: ModelProvider[];
  currentDefault: string | null;
  globalDefault: string | null;
}

export interface McpServerSummary {
  name: string;
  command: string;
  args: string[];
  envKeys: string[];
  botbuddy?: boolean;
}

/** The payment execution tool — always carded (A5) and locked in per-bot tool lists. */
export const PAYMENT_TOOL_ENTRY = 'mcp__botbuddy-browser__pay_with_saved_card';

export function isPaymentToolEntry(entry: string): boolean {
  if (entry === PAYMENT_TOOL_ENTRY) return true;
  const parts = entry.split('__');
  if (parts.length < 3) return false;
  return /(^|_)(pay|purchase|place_order|checkout|submit_payment|saved_card)($|_)/i.test(
    parts[parts.length - 1],
  );
}

export function isPrimaryBot(bot?: Pick<BotSummary, 'isPrimary' | 'is_primary' | 'slug'> | null): boolean {
  if (!bot) return false;
  return Boolean(bot.isPrimary || bot.is_primary === 1 || bot.slug === 'primary');
}

export function formatRelativeTime(iso?: string | null): string {
  if (!iso) return '';
  const ts = new Date(iso).getTime();
  if (!Number.isFinite(ts)) return '';
  const diffSec = Math.max(0, Math.floor((Date.now() - ts) / 1000));
  if (diffSec < 45) return 'just now';
  const diffMin = Math.floor(diffSec / 60);
  if (diffMin < 60) return `${diffMin}m ago`;
  const diffHr = Math.floor(diffMin / 60);
  if (diffHr < 24) return `${diffHr}h ago`;
  const diffDay = Math.floor(diffHr / 24);
  if (diffDay === 1) return 'yesterday';
  if (diffDay < 7) return `${diffDay}d ago`;
  return new Date(ts).toLocaleDateString([], { month: 'short', day: 'numeric' });
}

export function formatBytes(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes < 0) return '0 B';
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

export function parseHostError(error: unknown, fallback = 'Request failed'): string {
  const raw = error instanceof Error ? error.message : String(error ?? '');
  const trimmed = raw.trim();
  if (!trimmed) return fallback;
  // IPC errors often arrive as "Error invoking remote method 'host:request': Error: {\"error\":\"...\"}"
  const jsonStart = trimmed.indexOf('{');
  if (jsonStart >= 0) {
    try {
      const parsed = JSON.parse(trimmed.slice(jsonStart)) as { error?: string; message?: string };
      if (parsed?.error) return String(parsed.error);
      if (parsed?.message) return String(parsed.message);
    } catch {
      /* fall through */
    }
  }
  const stripped = trimmed.replace(/^Error invoking remote method '[^']+':\s*(Error:\s*)?/i, '');
  return stripped.slice(0, 220) || fallback;
}
