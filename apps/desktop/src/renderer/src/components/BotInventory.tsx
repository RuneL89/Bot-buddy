import { useMemo, useState } from 'react';
import { BotAvatar, Mascot } from './BotAvatar';
import { formatRelativeTime, isPrimaryBot, type BotSummary } from './botTypes';

function StatusBadge({ bot }: { bot: BotSummary }) {
  if (bot.status === 'needs_you') {
    return (
      <span className="badge badge-warn">
        Needs you{bot.pendingCount > 0 ? ` · ${bot.pendingCount}` : ''}
      </span>
    );
  }
  if (bot.status === 'working') {
    return <span className="badge badge-cyan">Working…</span>;
  }
  return <span className="badge badge-neutral">Idle</span>;
}

function LastChatPreview({ bot }: { bot: BotSummary }) {
  const last = bot.lastChat;
  if (!last) {
    return <div className="inv-last muted">No chats yet</div>;
  }
  const msgLabel = last.messageCount === 1 ? '1 message' : `${last.messageCount} messages`;
  const rel = formatRelativeTime(last.lastActiveAt);
  return (
    <div className="inv-last">
      <span className="inv-last-title">{last.title || 'New chat'}</span>
      <span className="inv-last-meta">
        {msgLabel}
        {rel ? ` · ${rel}` : ''}
      </span>
    </div>
  );
}

export function BotInventory({
  bots,
  onOpenBot,
  onNewChat,
  onOpenSettings,
  onNewBot,
}: {
  bots: BotSummary[];
  onOpenBot: (botId: string) => void;
  onNewChat: (botId: string) => void;
  onOpenSettings: (botId: string) => void;
  onNewBot: () => void;
}) {
  const [search, setSearch] = useState('');

  const primaryBot = useMemo(() => bots.find((bot) => isPrimaryBot(bot)) ?? bots[0] ?? null, [bots]);

  // Preserve the exact ordering returned by GET /bots (most recent conversation activity first).
  const specialists = useMemo(
    () => bots.filter((bot) => !primaryBot || bot.id !== primaryBot.id),
    [bots, primaryBot],
  );

  const filteredSpecialists = useMemo(() => {
    const q = search.trim().toLowerCase();
    if (!q) return specialists;
    return specialists.filter((bot) => {
      const name = (bot.name ?? '').toLowerCase();
      const tagline = (bot.tagline ?? '').toLowerCase();
      const slug = (bot.slug ?? '').toLowerCase();
      return name.includes(q) || tagline.includes(q) || slug.includes(q);
    });
  }, [specialists, search]);

  return (
    <div className="panel inv-panel">
      <div className="inv-header">
        <div>
          <h2>Bots</h2>
          <p className="muted inv-subtitle">
            Pick a teammate to jump straight into their latest chat, or spin up a specialist.
          </p>
        </div>
        <div className="inv-controls">
          <input
            className="inv-search"
            type="search"
            value={search}
            placeholder="Search specialists…"
            aria-label="Search specialist bots"
            onChange={(event) => setSearch(event.target.value)}
          />
          <button type="button" className="btn primary" onClick={onNewBot}>
            + New bot
          </button>
        </div>
      </div>

      {primaryBot ? (
        <article
          className={`inv-hero ${primaryBot.status === 'working' ? 'working' : ''} ${
            primaryBot.status === 'needs_you' ? 'needs-you' : ''
          }`}
          aria-label={primaryBot.name || 'Bot Buddy'}
          onClick={() => onOpenBot(primaryBot.id)}
        >
          <div className="inv-hero-avatar">
            <Mascot size={76} listening={primaryBot.status === 'working'} />
          </div>
          <div className="inv-hero-body">
            <div className="inv-hero-top">
              <div className="inv-hero-titles">
                <div className="inv-hero-name-row">
                  <button
                    type="button"
                    className="inv-open-btn inv-hero-name"
                    onClick={(event) => {
                      event.stopPropagation();
                      onOpenBot(primaryBot.id);
                    }}
                  >
                    {primaryBot.name || 'Bot Buddy'}
                  </button>
                  <span className="badge badge-coral">Primary</span>
                </div>
                <div className="inv-hero-tagline">
                  {primaryBot.tagline || 'Your all-purpose teammate'}
                </div>
              </div>
              <StatusBadge bot={primaryBot} />
            </div>
            <div className="inv-hero-foot">
              <LastChatPreview bot={primaryBot} />
              <div className="inv-card-actions">
                <button
                  type="button"
                  className="btn primary"
                  onClick={(event) => {
                    event.stopPropagation();
                    onNewChat(primaryBot.id);
                  }}
                >
                  + New chat
                </button>
                <button
                  type="button"
                  className="icon-btn"
                  title="Bot Buddy settings"
                  aria-label="Bot Buddy settings"
                  onClick={(event) => {
                    event.stopPropagation();
                    onOpenSettings(primaryBot.id);
                  }}
                >
                  ⚙
                </button>
              </div>
            </div>
          </div>
        </article>
      ) : null}

      <div className="inv-section-head">
        <span className="sub-title">Specialists</span>
        <span className="muted inv-count">
          {specialists.length === 0
            ? 'None yet'
            : search.trim()
              ? `${filteredSpecialists.length} of ${specialists.length}`
              : `${specialists.length} specialist${specialists.length === 1 ? '' : 's'}`}
        </span>
      </div>

      {specialists.length === 0 ? (
        <div className="inv-empty">
          <Mascot size={56} />
          <div className="inv-empty-body">
            <div className="inv-empty-title">Create your first specialized bot</div>
            <p className="muted">
              Give a specialist its own personality, purpose, PC workspace folder, model, tools, and custom
              ArtCraft mascot — e.g. a Travel Planner, Fitness Coach, Research Analyst, or Meal Prepper.
            </p>
            <button type="button" className="btn primary" onClick={onNewBot}>
              + New bot
            </button>
          </div>
        </div>
      ) : filteredSpecialists.length === 0 ? (
        <div className="empty-card">
          <div>
            <div>No specialists match “{search.trim()}”</div>
            <div className="muted">Try another name or tagline, or clear the search box.</div>
          </div>
          <button type="button" className="btn ghost" style={{ marginLeft: 'auto' }} onClick={() => setSearch('')}>
            Clear search
          </button>
        </div>
      ) : (
        <div className="inv-grid">
          {filteredSpecialists.map((bot) => (
            <article
              key={bot.id}
              className={`inv-card ${bot.status === 'working' ? 'working' : ''} ${
                bot.status === 'needs_you' ? 'needs-you' : ''
              }`}
              aria-label={bot.name}
              onClick={() => onOpenBot(bot.id)}
            >
              <div className="inv-card-top">
                <BotAvatar
                  botId={bot.id}
                  avatarUpdatedAt={bot.avatarUpdatedAt ?? bot.avatar_updated_at}
                  hasAvatar={bot.hasAvatar}
                  size={52}
                  listening={bot.status === 'working'}
                  alt={bot.name}
                />
                <div className="inv-card-info">
                  <div className="inv-card-name-row">
                    <button
                      type="button"
                      className="inv-open-btn inv-card-name"
                      onClick={(event) => {
                        event.stopPropagation();
                        onOpenBot(bot.id);
                      }}
                    >
                      {bot.name}
                    </button>
                    <StatusBadge bot={bot} />
                  </div>
                  <div className="inv-card-tagline" title={bot.tagline ?? ''}>
                    {bot.tagline || 'Specialized assistant'}
                  </div>
                </div>
              </div>

              <div className="inv-card-mid">
                <LastChatPreview bot={bot} />
              </div>

              <div className="inv-card-foot">
                <button
                  type="button"
                  className="btn ghost inv-mini-btn"
                  onClick={(event) => {
                    event.stopPropagation();
                    onNewChat(bot.id);
                  }}
                >
                  + New chat
                </button>
                <button
                  type="button"
                  className="icon-btn"
                  title={`${bot.name} settings`}
                  aria-label={`${bot.name} settings`}
                  onClick={(event) => {
                    event.stopPropagation();
                    onOpenSettings(bot.id);
                  }}
                >
                  ⚙
                </button>
              </div>
            </article>
          ))}
        </div>
      )}
    </div>
  );
}
