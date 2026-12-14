import { useEffect, useState } from 'react';

const api = window.botbuddy;

// Module-level cache keyed by `${botId}:${avatarUpdatedAt}` or `preview:${previewUrl}`
// so custom avatars never flicker across tab switches or card re-renders.
const avatarCache = new Map<string, string | null>();
const inflightCache = new Map<string, Promise<string | null>>();

function fetchCachedDataUrl(cacheKey: string, endpointPath: string): Promise<string | null> {
  if (avatarCache.has(cacheKey)) {
    return Promise.resolve(avatarCache.get(cacheKey) ?? null);
  }
  const existing = inflightCache.get(cacheKey);
  if (existing) return existing;

  const promise = api
    .requestDataUrl(endpointPath)
    .then((url) => {
      avatarCache.set(cacheKey, url);
      inflightCache.delete(cacheKey);
      return url;
    })
    .catch(() => {
      inflightCache.delete(cacheKey);
      return null;
    });
  inflightCache.set(cacheKey, promise);
  return promise;
}

/** Clear cached avatar entries for a bot (or all bots if omitted). */
export function clearBotAvatarCache(botId?: string): void {
  if (!botId) {
    avatarCache.clear();
    return;
  }
  const prefix = `${botId}:`;
  for (const key of avatarCache.keys()) {
    if (key.startsWith(prefix)) avatarCache.delete(key);
  }
}

/** Animated CSS robot mascot (Bot Buddy default & fallback). */
export function Mascot({ size = 44, listening = false }: { size?: number; listening?: boolean }) {
  return (
    <div className={`mascot ${listening ? 'listening' : ''}`} style={{ width: size, height: size }}>
      <div className="mascot-antenna" />
      <div className="mascot-head">
        <div className="mascot-eye" />
        <div className="mascot-eye" />
        <div className="mascot-mouth" />
      </div>
      <div className="mascot-body" />
    </div>
  );
}

/**
 * Renders a bot's custom ArtCraft PNG mascot via the preload bridge (cached by
 * `${botId}:${avatarUpdatedAt}` or `previewUrl`), falling back cleanly to the animated
 * CSS `Mascot` for Bot Buddy or any bot without a custom PNG.
 */
export function BotAvatar({
  botId,
  avatarUpdatedAt,
  hasAvatar,
  size = 44,
  listening = false,
  previewUrl,
  alt,
  className = '',
}: {
  botId?: string | null;
  avatarUpdatedAt?: string | null;
  hasAvatar?: boolean;
  size?: number;
  listening?: boolean;
  previewUrl?: string | null;
  alt?: string;
  className?: string;
}) {
  const isDirectDataUrl = Boolean(previewUrl && previewUrl.startsWith('data:'));
  const cacheKey = previewUrl
    ? isDirectDataUrl
      ? ''
      : `preview:${previewUrl}`
    : botId && (hasAvatar || Boolean(avatarUpdatedAt))
      ? `${botId}:${avatarUpdatedAt ?? 'default'}`
      : '';

  const endpointPath = previewUrl
    ? isDirectDataUrl
      ? ''
      : previewUrl
    : botId && (hasAvatar || Boolean(avatarUpdatedAt))
      ? `/bots/${encodeURIComponent(botId)}/avatar${
          avatarUpdatedAt ? `?v=${encodeURIComponent(avatarUpdatedAt)}` : ''
        }`
      : '';

  const [dataUrl, setDataUrl] = useState<string | null>(() => {
    if (isDirectDataUrl && previewUrl) return previewUrl;
    if (cacheKey && avatarCache.has(cacheKey)) return avatarCache.get(cacheKey) ?? null;
    return null;
  });

  useEffect(() => {
    if (isDirectDataUrl && previewUrl) {
      setDataUrl(previewUrl);
      return;
    }
    if (!cacheKey || !endpointPath) {
      setDataUrl(null);
      return;
    }
    if (avatarCache.has(cacheKey)) {
      setDataUrl(avatarCache.get(cacheKey) ?? null);
      return;
    }
    let cancelled = false;
    void fetchCachedDataUrl(cacheKey, endpointPath).then((url) => {
      if (!cancelled) setDataUrl(url);
    });
    return () => {
      cancelled = true;
    };
  }, [cacheKey, endpointPath, isDirectDataUrl, previewUrl]);

  if (!dataUrl) {
    return (
      <div className={`bot-avatar-fallback ${className}`.trim()} style={{ width: size, height: size }}>
        <Mascot size={size} listening={listening} />
      </div>
    );
  }

  return (
    <div
      className={`bot-avatar-img-wrap ${listening ? 'listening' : ''} ${className}`.trim()}
      style={{ width: size, height: size }}
    >
      <img
        src={dataUrl}
        alt={alt ?? 'Bot mascot'}
        className="bot-avatar-img"
        draggable={false}
        onError={() => {
          if (cacheKey) avatarCache.set(cacheKey, null);
          setDataUrl(null);
        }}
      />
    </div>
  );
}

/** Compact pill badge with custom BotAvatar + bot name for Tasks, Activity, Routines, Approvals. */
export function BotChip({
  botId,
  botName,
  avatarUpdatedAt,
  hasAvatar,
}: {
  botId?: string | null;
  botName?: string | null;
  avatarUpdatedAt?: string | null;
  hasAvatar?: boolean;
}) {
  if (!botName && !botId) return null;
  return (
    <span className="bot-chip">
      <BotAvatar
        botId={botId}
        avatarUpdatedAt={avatarUpdatedAt}
        hasAvatar={hasAvatar ?? Boolean(avatarUpdatedAt)}
        size={16}
        alt={botName ?? 'Bot'}
      />
      <span className="bot-chip-name">{botName || 'Bot Buddy'}</span>
    </span>
  );
}
