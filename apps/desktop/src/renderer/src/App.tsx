import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import QRCode from 'qrcode';
import { MemoMarkdown } from './components/Markdown';
import { classInWords, factsFor } from './components/approvalFacts';
import { VaultManager } from './components/VaultManager';
import { SkillsPlugins } from './components/SkillsPlugins';
import { ApprovalRules } from './components/ApprovalRules';
import { VaultRequestCard, type VaultRequest } from './components/VaultRequestCard';
import { BotAvatar, BotChip, Mascot } from './components/BotAvatar';
import { BotInventory } from './components/BotInventory';
import { BotWizard } from './components/BotWizard';
import { BotSettingsModal } from './components/BotSettingsModal';
import { ModelSelect } from './components/ModelSelect';
import { isPrimaryBot, parseHostError, type BotSummary, type ModelInventory } from './components/botTypes';

const isRichContent = (text: string) =>
  text.includes('```bb-widget') || /(^|\n)\s*\|[^|]*\|/.test(text);

type Tab = 'bots' | 'chat' | 'tasks' | 'routines' | 'coding' | 'activity' | 'approvals' | 'settings';

interface Message {
  id: string;
  role: 'user' | 'assistant' | 'system';
  content: string;
  createdAt: string;
  pending?: boolean;
  queued?: boolean;
}

interface Approval {
  id: string;
  tool_name: string;
  action_class: string;
  risk_summary: string;
  origin: string;
  status: string;
  expires_at?: string;
  created_at: string;
  /** HW-7: the host's human title; the card uses it as the verb-phrase row. */
  title?: string;
  /** R2-04 (desktop follow-up): the already-redacted arguments behind the key facts. */
  args_redacted_json?: string;
  /** D-MB-11: acting bot metadata for badging. */
  botId?: string | null;
  botName?: string | null;
  botAvatarUpdatedAt?: string | null;
}

interface ActivityItem {
  id: string;
  ts: string;
  kind: 'tool' | 'result' | 'status' | 'error';
  title: string;
  detail?: string;
  ok?: boolean;
}

interface Task {
  id: string;
  bot_id?: string;
  botName?: string | null;
  botAvatarUpdatedAt?: string | null;
  title: string;
  goal: string;
  status: string;
  origin: string;
  autonomy: string;
  updated_at: string;
}

const api = window.botbuddy;

function time(iso?: string): string {
  if (!iso) return '';
  const date = new Date(iso);
  return date.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
}

function Badge({ children, tone = 'neutral' }: { children: React.ReactNode; tone?: string }) {
  return <span className={`badge badge-${tone}`}>{children}</span>;
}

function ApprovalCard({
  approval,
  botsById,
  onDecide,
}: {
  approval: Approval;
  botsById: Map<string, BotSummary>;
  onDecide: (id: string, decision: 'allow' | 'deny', scope: 'once' | 'always' | 'task') => void;
}) {
  const [busy, setBusy] = useState(false);
  // R2-04 desktop follow-up: key facts from the redacted arguments + the raw view behind
  // "Show exactly what runs" — the same reading the phone's decision card v2 gives.
  const [showRaw, setShowRaw] = useState(false);
  const facts = useMemo(() => factsFor(approval.tool_name, approval.args_redacted_json ?? ''), [approval.tool_name, approval.args_redacted_json]);
  const act = async (decision: 'allow' | 'deny', scope: 'once' | 'always' | 'task') => {
    setBusy(true);
    try {
      await onDecide(approval.id, decision, scope);
    } finally {
      setBusy(false);
    }
  };
  const tone = approval.action_class === 'A5' ? 'danger' : approval.action_class === 'A4' ? 'warn' : 'cyan';
  const bot = approval.botId ? botsById.get(approval.botId) : undefined;
  const botName = approval.botName ?? bot?.name ?? null;
  const botAvatarUpdatedAt = approval.botAvatarUpdatedAt ?? bot?.avatarUpdatedAt ?? bot?.avatar_updated_at ?? null;
  let rawText = approval.args_redacted_json ?? '';
  try {
    rawText = rawText ? JSON.stringify(JSON.parse(rawText), null, 2) : '';
  } catch {
    /* keep the raw string — never hide the arguments behind a parse failure */
  }
  return (
    <div className={`approval-card tone-${tone}`}>
      <div className="approval-top">
        <div>
          <div className="approval-title">{approval.title || 'Needs your approval'}</div>
          <div className="approval-risk">{approval.risk_summary}</div>
        </div>
        <Badge tone={tone}>{classInWords(approval.action_class)}</Badge>
      </div>
      {facts.length > 0 ? (
        <div className="approval-facts">
          {facts.map(([label, value]) => (
            <div key={label} className="approval-fact">
              <span className="approval-fact-label">{label}</span>
              <span className="approval-fact-value">{value}</span>
            </div>
          ))}
        </div>
      ) : null}
      {rawText ? (
        <div className="approval-raw">
          <button className="btn ghost link" onClick={() => setShowRaw((value) => !value)}>
            {showRaw ? '▾ Hide exactly what runs' : '▸ Show exactly what runs'}
          </button>
          {showRaw ? <pre className="approval-raw-json">{rawText}</pre> : null}
        </div>
      ) : null}
      <div className="approval-meta">
        {botName || approval.botId ? (
          <BotChip
            botId={approval.botId}
            botName={botName}
            avatarUpdatedAt={botAvatarUpdatedAt}
            hasAvatar={bot?.hasAvatar ?? Boolean(botAvatarUpdatedAt)}
          />
        ) : null}
        <Badge tone="neutral">{approval.origin === 'chat' ? 'Chat' : approval.origin}</Badge>
        {approval.expires_at ? <span className="muted">expires {time(approval.expires_at)}</span> : <span className="muted">waits for you</span>}
      </div>
      <div className="approval-actions">
        <button className="btn primary" disabled={busy} onClick={() => act('allow', 'once')}>
          Allow once
        </button>
        <button className="btn ghost" disabled={busy} onClick={() => act('allow', 'always')}>
          Always allow
        </button>
        <button className="btn danger" disabled={busy} onClick={() => act('deny', 'once')}>
          Deny
        </button>
      </div>
    </div>
  );
}

export default function App() {
  const [ready, setReady] = useState(false);
  const [hostError, setHostError] = useState('');
  const [restartingHost, setRestartingHost] = useState(false);
  const [bots, setBots] = useState<BotSummary[]>([]);
  const [activeBot, setActiveBot] = useState('');
  const [sessions, setSessions] = useState<any[]>([]);
  const [sessionId, setSessionId] = useState('');
  const [messages, setMessages] = useState<Message[]>([]);
  const [streamingMap, setStreamingMap] = useState<Record<string, string>>({});
  const [running, setRunning] = useState(false);
  const [runningBotId, setRunningBotId] = useState('');
  const [runningBotName, setRunningBotName] = useState('');
  const [queuedNotice, setQueuedNotice] = useState('');
  const [approvals, setApprovals] = useState<Approval[]>([]);
  const [vaultRequests, setVaultRequests] = useState<VaultRequest[]>([]);
  const [activity, setActivity] = useState<ActivityItem[]>([]);
  const [tab, setTab] = useState<Tab>('bots');
  const [tasks, setTasks] = useState<Task[]>([]);
  const [tasksBotFilter, setTasksBotFilter] = useState('');
  const [routines, setRoutines] = useState<any[]>([]);
  const [routineBotId, setRoutineBotId] = useState('');
  const [showCustomRoutine, setShowCustomRoutine] = useState(false);
  const [customRoutineName, setCustomRoutineName] = useState('');
  const [customRoutineCron, setCustomRoutineCron] = useState('0 9 * * *');
  const [customRoutineInstructions, setCustomRoutineInstructions] = useState('');
  const [editingRoutineId, setEditingRoutineId] = useState('');
  const [editRoutineName, setEditRoutineName] = useState('');
  const [editRoutineCron, setEditRoutineCron] = useState('');
  const [editRoutineBotId, setEditRoutineBotId] = useState('');
  const [google, setGoogle] = useState<{ configured: boolean; accounts: any[] }>({
    configured: false,
    accounts: [],
  });
  const [clientId, setClientId] = useState('');
  const [clientSecret, setClientSecret] = useState('');
  const [projectPath, setProjectPath] = useState('');
  const [codingPrompt, setCodingPrompt] = useState('');
  const [codingBotId, setCodingBotId] = useState('');
  const [codingBusy, setCodingBusy] = useState(false);
  const [approvalMode, setApprovalMode] = useState('auto_review');
  const [toast, setToast] = useState('');
  const [memory, setMemory] = useState<any[]>([]);
  const [memoryDraft, setMemoryDraft] = useState('');
  const [info, setInfo] = useState<any>(null);
  const [audit, setAudit] = useState<{ ok: boolean; checked: number } | null>(null);
  const [devices, setDevices] = useState<any[]>([]);
  const [pairOffer, setPairOffer] = useState<{ code: string; expiresAt: string; qr: string } | null>(null);
  const [pairDeviceName, setPairDeviceName] = useState('My phone');
  const [composer, setComposer] = useState('');
  const [elevated, setElevated] = useState(false);
  const [activityOpen, setActivityOpen] = useState(false);
  const [modelInventory, setModelInventory] = useState<ModelInventory | null>(null);
  const [chatModel, setChatModel] = useState(() => localStorage.getItem('bb.chatModel') ?? '');
  const [codingModel, setCodingModel] = useState(() => localStorage.getItem('bb.codingModel') ?? '');
  const [globalModel, setGlobalModel] = useState('');
  const [feed, setFeed] = useState<any[]>([]);
  const [activityBotFilter, setActivityBotFilter] = useState('');
  const [shotUrls, setShotUrls] = useState<Record<string, string>>({});
  const [paused, setPaused] = useState(false);
  const [sending, setSending] = useState(false);
  const [approvalHistory, setApprovalHistory] = useState<any[]>([]);
  const [openTask, setOpenTask] = useState('');
  const [timeline, setTimeline] = useState<any>(null);
  const [onboardingStep, setOnboardingStep] = useState(-1);
  const [wizardOpen, setWizardOpen] = useState(false);
  const [settingsBotId, setSettingsBotId] = useState<string | null>(null);

  const sessionRef = useRef('');
  const activeBotRef = useRef('');
  const initialized = useRef(false);
  const scrollRef = useRef<HTMLDivElement>(null);
  const textRef = useRef<HTMLTextAreaElement>(null);
  const messagesRef = useRef<Message[]>([]);
  const vaultReconcileWarned = useRef(false);

  const botsById = useMemo(() => new Map(bots.map((bot) => [bot.id, bot])), [bots]);
  const primaryBot = useMemo(() => bots.find((bot) => isPrimaryBot(bot)) ?? bots[0] ?? null, [bots]);
  const activeBotObj = useMemo(
    () => (activeBot ? botsById.get(activeBot) ?? primaryBot : primaryBot),
    [activeBot, botsById, primaryBot],
  );

  useEffect(() => {
    sessionRef.current = sessionId;
  }, [sessionId]);

  useEffect(() => {
    activeBotRef.current = activeBot;
  }, [activeBot]);

  useEffect(() => {
    if (!primaryBot) return;
    if (!routineBotId || !botsById.has(routineBotId)) setRoutineBotId(primaryBot.id);
    if (!codingBotId || !botsById.has(codingBotId)) setCodingBotId(primaryBot.id);
  }, [primaryBot, botsById, routineBotId, codingBotId]);

  /** Model inventory is small and read-only — safe to re-fetch whenever the UI needs it. */
  const loadModels = async () => {
    try {
      const inventory = await api.request({ path: '/models' });
      setModelInventory(inventory);
      setGlobalModel(inventory?.globalDefault ?? '');
    } catch {
      /* host not ready yet — refreshState retries at boot, and onFocus refetches */
    }
  };

  useEffect(() => {
    void loadModels();
    void loadDevices();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const saveGlobalModel = async (value: string) => {
    setGlobalModel(value);
    await api.request({ path: '/settings/model.default', method: 'PUT', body: { value: value || null } });
    setToast(value ? 'Default model saved' : 'Model set to automatic');
  };

  const pickChatModel = (value: string) => {
    setChatModel(value);
    localStorage.setItem('bb.chatModel', value);
  };

  const pickCodingModel = (value: string) => {
    setCodingModel(value);
    localStorage.setItem('bb.codingModel', value);
  };

  const loadApprovalHistory = async () => {
    const all = await api.request({ path: '/approvals' });
    setApprovalHistory((all ?? []).filter((item: any) => item.status !== 'pending').slice(0, 20));
  };

  const loadDevices = useCallback(async () => {
    try {
      setDevices(await api.request({ path: '/devices' }));
    } catch {
      /* host not ready */
    }
  }, []);

  const startPairing = async () => {
    setPairOffer(null);
    try {
      const offer = await api.request({
        path: '/devices/pair',
        method: 'POST',
        body: { name: pairDeviceName.trim() || 'My phone' },
      });
      // Dark modules on a light tile — the most reliably scanned combination.
      const qr = await QRCode.toDataURL(offer.payload, {
        margin: 1,
        width: 240,
        color: { dark: '#0a0c11', light: '#f2f4fa' },
      });
      setPairOffer({ code: offer.code, expiresAt: offer.expiresAt, qr });
    } catch (error) {
      setToast(String((error as Error).message ?? error).slice(0, 160));
    }
  };

  const revokeDevice = async (id: string) => {
    await api.request({ path: `/devices/${id}`, method: 'DELETE' });
    setToast('Device revoked — the phone loses access immediately');
    void loadDevices();
  };

  const openTimeline = async (taskId: string) => {
    if (openTask === taskId) {
      setOpenTask('');
      setTimeline(null);
      return;
    }
    setOpenTask(taskId);
    setTimeline(await api.request({ path: `/tasks/${taskId}/timeline` }));
  };

  const resumeOwnerWait = async (waitId: string) => {
    await api.request({ path: `/waits/${waitId}/fire`, method: 'POST' });
    setToast('Resumed — Buddy continues');
    if (openTask) void openTimeline(openTask);
  };

  const takeControl = async (taskId: string) => {
    await api.request({ path: `/tasks/${taskId}/handoff`, method: 'POST', body: {} });
    setToast('Chrome brought to front — finish the step, then Resume');
  };

  const finishOnboarding = async () => {
    setOnboardingStep(-1);
    await api.request({ path: '/settings/onboarding.done', method: 'PUT', body: { value: true } });
  };

  const rerunOnboarding = () => {
    void api.request({ path: '/settings/onboarding.done', method: 'PUT', body: { value: false } });
    setOnboardingStep(0);
  };

  const pushActivity = (item: Omit<ActivityItem, 'id' | 'ts'>) => {
    setActivity((prev) =>
      [{ id: crypto.randomUUID(), ts: new Date().toISOString(), ...item }, ...prev].slice(0, 250),
    );
  };

  const refreshBotsOnly = async () => {
    try {
      const list = (await api.request({ path: '/bots' })) as BotSummary[];
      if (Array.isArray(list)) {
        setBots(list);
        const working = list.find((b) => b.status === 'working');
        if (working) {
          setRunning(true);
          setRunningBotId(working.id);
          setRunningBotName(working.name);
        }
      }
    } catch {
      /* ignore transient refresh error */
    }
  };

  const refreshState = async (preferredBotId?: string) => {
    const state = await api.request({ path: '/state' });
    const botList: BotSummary[] = Array.isArray(state.bots) ? state.bots : [];
    setBots(botList);
    const working = botList.find((b) => b.status === 'working');
    setRunning(Boolean(working));
    setRunningBotId(working?.id ?? '');
    setRunningBotName(working?.name ?? '');

    const pending = await api.request({ path: '/approvals?status=pending' });
    setApprovals(pending ?? []);
    // V-07 reconciliation: pending vault requests ride the same boot/reconnect refresh as
    // approvals. A host without the capture loop (pre-W2) must not break the boot — but the
    // failure is surfaced once (not per retry) so pending captures never vanish silently.
    void api
      .request({ path: '/vault/requests' })
      .then((list) => {
        setVaultRequests(Array.isArray(list) ? list : []);
        vaultReconcileWarned.current = false;
      })
      .catch(() => {
        if (!vaultReconcileWarned.current) {
          vaultReconcileWarned.current = true;
          setToast("Couldn't refresh pending requests");
        }
      });
    void loadModels(); // part of the retried bootstrap so a host restart can't leave the picker empty

    // Never overwrite activeBot with bots[0] once set — only fall back if empty or deleted.
    const desiredId = preferredBotId ?? activeBotRef.current;
    const preserved = desiredId ? botList.find((b) => b.id === desiredId) : undefined;
    const fallback = botList.find((b) => isPrimaryBot(b)) ?? botList[0];
    const chosen = preserved ?? fallback;
    if (!chosen) return;

    const botChanged = chosen.id !== activeBotRef.current;
    if (botChanged) {
      activeBotRef.current = chosen.id;
      setActiveBot(chosen.id);
    }

    const list = (await api.request({ path: `/sessions?botId=${encodeURIComponent(chosen.id)}` })) ?? [];
    setSessions(list);
    if (!initialized.current) {
      initialized.current = true;
      if (list[0]) {
        await loadSession(list[0].id);
      } else {
        setMessages([]);
        setSessionId('');
        sessionRef.current = '';
      }
    } else if (botChanged) {
      if (list[0]) {
        await loadSession(list[0].id);
      } else {
        setMessages([]);
        setSessionId('');
        sessionRef.current = '';
      }
    } else if (sessionRef.current && !list.some((s: any) => s.id === sessionRef.current)) {
      setMessages([]);
      setSessionId('');
      sessionRef.current = '';
    }
  };

  const loadSession = async (id: string) => {
    setSessionId(id);
    sessionRef.current = id;
    setStreamingMap({});
    const list = await api.request({ path: `/messages?sessionId=${encodeURIComponent(id)}` });
    setMessages(list ?? []);
  };

  const selectBot = async (
    botId: string,
    opts: { newChat?: boolean; openChatTab?: boolean } = {},
  ) => {
    activeBotRef.current = botId;
    setActiveBot(botId);
    setQueuedNotice('');
    setStreamingMap({});
    const list = (await api.request({ path: `/sessions?botId=${encodeURIComponent(botId)}` })) ?? [];
    setSessions(list);
    if (opts.newChat || !list[0]) {
      setSessionId('');
      sessionRef.current = '';
      setMessages([]);
      if (opts.openChatTab !== false) setTab('chat');
      setTimeout(() => textRef.current?.focus(), 0);
    } else {
      await loadSession(list[0].id);
      if (opts.openChatTab !== false) setTab('chat');
    }
  };

  const reloadMessages = async (id: string) => {
    if (!id) return;
    const list = await api.request({ path: `/messages?sessionId=${encodeURIComponent(id)}` });
    setMessages(list ?? []);
    setStreamingMap({});
  };

  useEffect(() => {
    const offReady = api.onHostReady(() => {
      setHostError(''); // the host can come ready later (respawn) — never leave the error splash stuck
      setReady(true);
      void refreshState();
    });
    const offError = api.onHostError((message) => setHostError(message));
    const offNav = api.onNavigate((next) => setTab(next === 'vault' ? 'chat' : (next as Tab)));
    const off = api.onEvent(({ event, data }) => {
      if (event === 'approval.created') {
        setApprovals((prev) => [data, ...prev.filter((item) => item.id !== data.id)]);
        // Enrich with bot metadata from /approvals and refresh bot Needs-you badges.
        void api
          .request({ path: '/approvals?status=pending' })
          .then((list) => setApprovals(list ?? []))
          .catch(() => {});
        void refreshBotsOnly();
      } else if (event === 'approval.decided') {
        setApprovals((prev) => prev.filter((item) => item.id !== data.id));
        void refreshBotsOnly();
      } else if (event === 'vault.requested') {
        // V-07: the agent hit a vault gap mid-task — the task is parked on a vault_request
        // wait until the owner answers here. Titles/sites are agent data, rendered as data.
        setVaultRequests((prev) => [
          ...prev.filter((request) => request.requestId !== data.requestId),
          data as VaultRequest,
        ]);
        pushActivity({ kind: 'status', title: 'Buddy needs vault information', detail: String(data.title ?? '') });
        void refreshBotsOnly();
      } else if (event === 'vault.resolved') {
        setVaultRequests((prev) => prev.filter((request) => request.requestId !== data.requestId));
        void refreshBotsOnly();
      } else if (event === 'bot.created' || event === 'bot.updated') {
        void refreshBotsOnly();
      } else if (event === 'bot.deleted') {
        if (data?.botId && data.botId === activeBotRef.current) {
          activeBotRef.current = '';
          setSessionId('');
          sessionRef.current = '';
          setMessages([]);
          setStreamingMap({});
          setTab('bots');
        }
        void refreshState();
      } else if (event === 'run.started') {
        setRunning(true);
        setRunningBotId(String(data?.botId ?? ''));
        setRunningBotName(String(data?.botName ?? ''));
        if (data?.sessionId === sessionRef.current) {
          setStreamingMap({});
          setQueuedNotice('');
        }
        pushActivity({
          kind: 'status',
          title: `${data?.botName ? `${data.botName} ` : 'Bot '}started a turn`,
        });
        void refreshBotsOnly();
      } else if (event === 'message.delta') {
        // One streaming bubble per message id — the host closes a message at paragraph
        // and tool boundaries and starts the next one, so replies arrive as separate
        // bubbles. Deltas for rows already in the list fold into that row instead.
        if (data.sessionId === sessionRef.current) {
          const exists = messagesRef.current.some((m) => m.id === data.messageId);
          if (exists) {
            setMessages((prev) =>
              prev.map((m) =>
                m.id === data.messageId
                  ? {
                      ...m,
                      content: (m.content === 'Working on it…' ? '' : m.content) + (data.text ?? ''),
                      pending: true,
                    }
                  : m,
              ),
            );
          } else {
            setStreamingMap((prev) => ({ ...prev, [data.messageId]: (prev[data.messageId] ?? '') + (data.text ?? '') }));
          }
        }
      } else if (event === 'message.queued') {
        if (data.sessionId === sessionRef.current) {
          setMessages((prev) =>
            prev.some((m) => m.id === data.messageId)
              ? prev
              : [
                  ...prev,
                  {
                    id: data.messageId,
                    role: 'user',
                    content: data.text,
                    createdAt: new Date().toISOString(),
                    queued: true,
                  },
                ],
          );
          if (data.activeBotId && data.activeBotId !== activeBotRef.current && data.activeBotName) {
            setQueuedNotice(`Queued behind ${data.activeBotName}…`);
          }
        }
      } else if (event === 'run.event') {
        if (data.type === 'tool.use') {
          pushActivity({
            kind: 'tool',
            title: data.name ?? 'tool',
            detail: JSON.stringify(data.input ?? {}).slice(0, 260),
          });
        } else if (data.type === 'tool.result') {
          pushActivity({
            kind: 'result',
            title: data.name ?? 'tool result',
            detail: String(data.summary ?? '').slice(0, 260),
            ok: data.ok,
          });
        } else if (data.type === 'error') {
          pushActivity({ kind: 'error', title: data.code ?? 'error', detail: data.message });
        }
      } else if (event === 'run.finished') {
        setRunning(false);
        setRunningBotId('');
        setRunningBotName('');
        if (data.sessionId && data.sessionId === sessionRef.current) {
          setQueuedNotice('');
          void reloadMessages(data.sessionId);
        }
        void refreshState();
      } else if (event === 'notify') {
        setToast(data.message ?? 'Buddy has an update');
        pushActivity({ kind: 'status', title: 'Notification', detail: data.message });
      } else if (event === 'routine.finished') {
        pushActivity({ kind: 'result', title: 'Routine finished', detail: data.status });
        void refreshState();
      } else if (event === 'routine.paused') {
        pushActivity({ kind: 'error', title: 'Routine paused', detail: data.name });
      } else if (event === 'autonomy.changed') {
        setPaused(Boolean(data.paused));
        setToast(data.paused ? 'Autonomy paused — triggers stop, writes refused' : 'Autonomy resumed');
        if (data.paused) setElevated(false);
      } else if (event === 'gmail.newMessage') {
        pushActivity({ kind: 'status', title: 'New email', detail: `${data.from} — ${data.subject}` });
      }
    });
    void api.getInfo().then(setInfo);
    const bootstrap = async () => {
      for (let attempt = 0; attempt < 60; attempt += 1) {
        try {
          await refreshState();
          setReady(true);
          void api.request({ path: '/autonomy' }).then((value) => setPaused(Boolean(value?.paused))).catch(() => {});
          void api
            .request({ path: '/settings/onboarding.done' })
            .then((value) => {
              if (!value?.value) setOnboardingStep(0);
            })
            .catch(() => {});
          return;
        } catch {
          await new Promise((resolve) => setTimeout(resolve, 500));
        }
      }
    };
    void bootstrap();
    return () => {
      offReady();
      offError();
      offNav();
      off();
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  useEffect(() => {
    // Follow-the-end only (mirror of the phone's WORK-01 fix): when the owner has scrolled
    // up to read history, new/streaming content must not hijack the scroll position. Only
    // keep the view pinned to the newest line when it is already at (or near) the end.
    const messagesEl = scrollRef.current;
    if (!messagesEl) return;
    const distanceFromEnd = messagesEl.scrollHeight - messagesEl.scrollTop - messagesEl.clientHeight;
    if (distanceFromEnd < 80) {
      messagesEl.scrollTo({ top: messagesEl.scrollHeight, behavior: 'smooth' });
    }
  }, [messages, streamingMap]);

  useEffect(() => {
    messagesRef.current = messages;
  }, [messages]);

  useEffect(() => {
    if (tab === 'bots') void refreshBotsOnly();
    if (tab === 'tasks') {
      const qs = tasksBotFilter ? `?botId=${encodeURIComponent(tasksBotFilter)}` : '';
      void api.request({ path: `/tasks${qs}` }).then((value) => setTasks(value ?? []));
    }
    if (tab === 'routines') void api.request({ path: '/routines' }).then((value) => setRoutines(value ?? []));
    if (tab === 'activity') {
      const qs = activityBotFilter ? `?botId=${encodeURIComponent(activityBotFilter)}` : '';
      void api.request({ path: `/activity${qs}` }).then(async (value) => {
        setFeed(value ?? []);
        const shots = (value ?? []).filter((item: any) => item.kind === 'screenshot' && item.file).slice(0, 6);
        const urls: Record<string, string> = {};
        for (const item of shots) {
          try {
            urls[item.file] = await api.fileUrl(item.file);
          } catch {
            /* ignore */
          }
        }
        setShotUrls(urls);
      });
    }
    if (tab === 'settings') {
      const memQs = activeBot ? `?botId=${encodeURIComponent(activeBot)}` : '';
      void api.request({ path: `/memory${memQs}` }).then((value) => setMemory(value ?? []));
      void api.request({ path: '/google/status' }).then((value) => setGoogle(value));
      void api
        .request({ path: '/settings/approvalMode' })
        .then((value) => setApprovalMode(value?.value ?? 'auto_review'));
      // The Vault manager and the Skills & plugins screen load their own data on mount.
    }
  }, [tab, tasksBotFilter, activityBotFilter, activeBot]);

  useEffect(() => {
    if (!toast) return;
    const timer = setTimeout(() => setToast(''), 5000);
    return () => clearTimeout(timer);
  }, [toast]);

  const loadRoutines = async () => {
    const value = await api.request({ path: '/routines' });
    setRoutines(value ?? []);
  };

  const addRoutine = async (preset: string) => {
    try {
      await api.request({
        path: '/routines',
        method: 'POST',
        body: { preset, botId: routineBotId || undefined },
      });
      await loadRoutines();
      setToast('Routine added');
    } catch (error) {
      setToast(parseHostError(error, 'Could not add routine'));
    }
  };

  const createCustomRoutine = async () => {
    if (!customRoutineName.trim() || !customRoutineCron.trim() || !customRoutineInstructions.trim()) return;
    try {
      await api.request({
        path: '/routines',
        method: 'POST',
        body: {
          name: customRoutineName.trim(),
          cron: customRoutineCron.trim(),
          instructions: customRoutineInstructions.trim(),
          botId: routineBotId || undefined,
        },
      });
      setCustomRoutineName('');
      setCustomRoutineInstructions('');
      setShowCustomRoutine(false);
      await loadRoutines();
      setToast('Custom routine added');
    } catch (error) {
      setToast(parseHostError(error, 'Could not create routine'));
    }
  };

  const beginEditRoutine = (routine: any) => {
    let spec: any = {};
    try {
      spec = JSON.parse(routine.spec_json ?? '{}');
    } catch {
      spec = {};
    }
    setEditingRoutineId(routine.id);
    setEditRoutineName(routine.name ?? '');
    setEditRoutineCron(spec.cron ?? '');
    setEditRoutineBotId(routine.bot_id ?? primaryBot?.id ?? '');
  };

  const saveEditRoutine = async (routineId: string) => {
    try {
      const body: Record<string, unknown> = {
        name: editRoutineName.trim() || undefined,
        botId: editRoutineBotId || undefined,
      };
      if (editRoutineCron.trim()) body.cron = editRoutineCron.trim();
      await api.request({ path: `/routines/${routineId}`, method: 'PATCH', body });
      setEditingRoutineId('');
      await loadRoutines();
      setToast('Routine updated');
    } catch (error) {
      setToast(parseHostError(error, 'Could not update routine'));
    }
  };

  const toggleRoutine = async (id: string, enabled: boolean) => {
    await api.request({ path: `/routines/${id}`, method: 'PATCH', body: { enabled } });
    await loadRoutines();
  };

  const runRoutineNow = async (id: string) => {
    await api.request({ path: `/routines/${id}/run`, method: 'POST' });
    setToast('Routine started');
    pushActivity({ kind: 'status', title: 'Routine started' });
  };

  // The laptop auto-pauses a routine after 3 runs nobody marked seen (AC-P6-11). Nothing
  // ever sent that mark, so the counter only climbed. "Mark seen" is the deliberate
  // desktop gesture; the phone reports it automatically when the routine detail opens.
  const markRoutineOpened = async (id: string) => {
    try {
      await api.request({ path: `/routines/${id}/opened`, method: 'POST', body: {} });
      await loadRoutines();
      setToast('Marked seen');
    } catch (error) {
      setToast(parseHostError(error, 'Could not mark routine seen'));
    }
  };

  const saveGoogleClient = async () => {
    if (!clientId.trim() || !clientSecret.trim()) return;
    await api.request({
      path: '/google/client',
      method: 'POST',
      body: { clientId: clientId.trim(), clientSecret: clientSecret.trim() },
    });
    setToast('Google client saved');
    const status = await api.request({ path: '/google/status' });
    setGoogle(status);
  };

  const connectGoogle = async () => {
    const result = await api.request({ path: '/google/connect', method: 'POST', body: {} });
    if (result?.url) setToast('Consent opened in your browser');
  };

  const removeGoogle = async (id: string) => {
    await api.request({ path: `/google/${id}`, method: 'DELETE' });
    const status = await api.request({ path: '/google/status' });
    setGoogle(status);
  };

  const startCoding = async () => {
    if (!projectPath.trim() || !codingPrompt.trim()) return;
    setCodingBusy(true);
    try {
      const targetBotId = codingBotId || primaryBot?.id || undefined;
      const result = await api.request({
        path: '/coding/start',
        method: 'POST',
        body: {
          projectPath: projectPath.trim(),
          prompt: codingPrompt.trim(),
          botId: targetBotId,
          model: codingModel || undefined,
        },
      });
      if (targetBotId) {
        activeBotRef.current = targetBotId;
        setActiveBot(targetBotId);
        const list = (await api.request({ path: `/sessions?botId=${encodeURIComponent(targetBotId)}` })) ?? [];
        setSessions(list);
      }
      if (result?.sessionId) {
        await loadSession(result.sessionId);
      }
      setCodingPrompt('');
      setTab('chat');
      setToast(`Coding run started in ${result.overlay}`);
    } catch (error) {
      setToast(parseHostError(error, 'Could not start coding run'));
    } finally {
      setCodingBusy(false);
    }
  };

  const saveApprovalMode = async (mode: string) => {
    setApprovalMode(mode);
    await api.request({ path: '/settings/approvalMode', method: 'PUT', body: { value: mode } });
    setToast(`Approval mode: ${mode}`);
  };

  const send = async (interrupt = false) => {
    const text = composer.trim();
    if (!text || !activeBot || sending) return;
    setSending(true);
    try {
      await doSend(text, interrupt);
    } finally {
      setSending(false);
    }
  };

  const doSend = async (text: string, interrupt: boolean) => {
    setComposer('');
    setTab('chat');
    const targetBotName = botsById.get(activeBot)?.name ?? 'Buddy';
    // While a run is active: plain send = queue (host answers right after the current
    // step, FIFO across bots); interrupt = cancel the run and start fresh with this instruction.
    if (running && !interrupt) {
      try {
        const result = await api.request({
          path: '/chat',
          method: 'POST',
          body: { botId: activeBot, text, sessionId: sessionId || undefined, interrupt: false },
        });
        if (!sessionId && result?.sessionId) setSessionId(result.sessionId);
        if (result?.sessionId) sessionRef.current = result.sessionId;
        const list = await api.request({ path: `/sessions?botId=${encodeURIComponent(activeBot)}` });
        setSessions(list ?? []);
        if (result?.activeBotId && result.activeBotId !== activeBot) {
          const notice = `Queued behind ${result.activeBotName || runningBotName || 'another bot'}…`;
          setQueuedNotice(notice);
          setToast(notice);
        } else {
          const notice = `Queued — ${targetBotName} answers after the current step`;
          setQueuedNotice(notice);
          setToast(notice);
        }
      } catch (error) {
        setToast(`Queue failed: ${parseHostError(error)}`);
      }
      return;
    }
    setQueuedNotice('');
    setRunning(true);
    setStreamingMap({});
    const optimisticId = `local-${Date.now()}`;
    if (!running || interrupt) {
      setMessages((prev) => [
        ...prev,
        { id: optimisticId, role: 'user', content: text, createdAt: new Date().toISOString() },
      ]);
    }
    try {
      const result = await api.request({
        path: '/chat',
        method: 'POST',
        body: {
          botId: activeBot,
          text,
          sessionId: sessionId || undefined,
          mode: 'guarded',
          model: chatModel || undefined,
          elevated: elevated || undefined,
          interrupt,
        },
      });
      if (!sessionId && result?.sessionId) setSessionId(result.sessionId);
      if (result?.sessionId) sessionRef.current = result.sessionId;
      const list = await api.request({ path: `/sessions?botId=${encodeURIComponent(activeBot)}` });
      setSessions(list ?? []);
      if (result?.queued) {
        const activeName = result.activeBotName || 'another bot';
        const notice =
          result.activeBotId && result.activeBotId !== activeBot
            ? `Queued behind ${activeName}…`
            : `Queued — ${targetBotName} answers after the current step`;
        setQueuedNotice(notice);
        setToast(notice);
        if (result.activeBotId) setRunningBotId(result.activeBotId);
        if (result.activeBotName) setRunningBotName(result.activeBotName);
        if (result.sessionId) void reloadMessages(result.sessionId);
      }
    } catch (error) {
      setRunning(false);
      pushActivity({ kind: 'error', title: 'send failed', detail: parseHostError(error) });
      setToast(`Send failed: ${parseHostError(error)}`);
    }
  };

  const doSendRef = useRef(doSend);
  doSendRef.current = doSend;
  // Widget buttons take priority over a running bot: they interrupt and start fresh.
  const widgetSend = useCallback((text: string) => {
    void doSendRef.current(text, true);
  }, []);

  const stopRun = async () => {
    try {
      await api.request({ path: '/runs/cancel-all', method: 'POST' });
      setRunning(false);
      setRunningBotId('');
      setRunningBotName('');
      setQueuedNotice('');
      setToast('Stopped');
    } catch (error) {
      setToast(`Stop failed: ${parseHostError(error)}`);
    }
  };

  const decide = async (
    id: string,
    decision: 'allow' | 'deny',
    scope: 'once' | 'always' | 'task',
  ) => {
    await api.request({
      path: `/approvals/${id}/decide`,
      method: 'POST',
      body: { decision, scope },
    });
    setApprovals((prev) => prev.filter((item) => item.id !== id));
    pushActivity({
      kind: 'status',
      title: `You ${decision === 'allow' ? 'allowed' : 'denied'} an action`,
      detail: scope,
    });
  };

  /** Card-level settle (fulfill/deny/409/404) — the SSE vault.resolved also dedupes. */
  const settleVaultRequest = useCallback((requestId: string) => {
    setVaultRequests((prev) => prev.filter((request) => request.requestId !== requestId));
  }, []);

  const verifyAudit = async () => {
    const result = await api.request({ path: '/audit/verify' });
    setAudit(result);
  };

  const addMemory = async () => {
    if (!memoryDraft.trim()) return;
    await api.request({
      path: '/memory',
      method: 'POST',
      body: { content: memoryDraft.trim(), kind: 'fact', botId: activeBot || undefined },
    });
    setMemoryDraft('');
    const memQs = activeBot ? `?botId=${encodeURIComponent(activeBot)}` : '';
    const list = await api.request({ path: `/memory${memQs}` });
    setMemory(list ?? []);
  };

  const restartEngine = async () => {
    if (restartingHost) return;
    setRestartingHost(true);
    try {
      const result = await api.restartHost();
      setToast(result?.ok ? 'Local engine restarted' : `Restart failed: ${result?.error ?? 'unknown error'}`);
    } catch (error) {
      setToast(`Restart failed: ${String(error).slice(0, 140)}`);
    } finally {
      setRestartingHost(false);
    }
  };

  const navItems: Array<{ id: Tab; icon: string; label: string; count?: number }> = [
    { id: 'bots', icon: '◈', label: 'Bots' },
    { id: 'chat', icon: '●', label: 'Chat' },
    { id: 'tasks', icon: '◆', label: 'Tasks' },
    { id: 'routines', icon: '◷', label: 'Routines' },
    { id: 'coding', icon: '⌘', label: 'Coding' },
    { id: 'activity', icon: '≋', label: 'Activity' },
    { id: 'approvals', icon: '⛨', label: 'Approvals', count: approvals.length },
    { id: 'settings', icon: '⚙', label: 'Settings' },
  ];

  const activeSession = sessions.find((item) => item.id === sessionId);
  const lastActivity = activity[0];
  const activeBotIsPrimary = isPrimaryBot(activeBotObj);
  const activeBotDisplayName = activeBotObj?.name || 'Buddy';
  const activeBotAvatarUpdatedAt = activeBotObj?.avatarUpdatedAt ?? activeBotObj?.avatar_updated_at ?? null;
  const activeBotWorking = running && (!runningBotId || runningBotId === activeBotObj?.id);

  if (hostError) {
    return (
      <div className="splash error-splash">
        <Mascot size={84} />
        <h1>Bot Buddy couldn't wake up</h1>
        <p>{hostError}</p>
        <p className="muted">The host log is at %LOCALAPPDATA%\Bot Buddy\logs\host.log</p>
      </div>
    );
  }

  if (!ready) {
    return (
      <div className="splash">
        <Mascot size={92} listening />
        <h1>Bot Buddy</h1>
        <p className="muted">Waking up the local brain…</p>
      </div>
    );
  }

  return (
    <div className="app">
      <aside className="sidebar">
        <div className="brand">
          <Mascot size={46} listening={running} />
          <div>
            <div className="brand-name">Bot Buddy</div>
            <div className="brand-sub">{running ? `${runningBotName || 'working'}` : 'local · private'}</div>
          </div>
        </div>

        <nav className="nav">
          {navItems.map((item) => (
            <button
              key={item.id}
              className={`nav-item ${tab === item.id ? 'active' : ''}`}
              onClick={() => setTab(item.id)}
            >
              <span className="nav-icon">{item.icon}</span>
              <span>{item.label}</span>
              {item.count ? <span className="nav-count">{item.count}</span> : null}
            </button>
          ))}
        </nav>

        <div className="side-section side-bots">
          <div className="side-title">
            Bots
            <button className="link-btn" onClick={() => setWizardOpen(true)}>
              + new
            </button>
          </div>
          {bots.map((bot) => (
            <button
              key={bot.id}
              className={`bot-card ${activeBot === bot.id ? 'active' : ''}`}
              onClick={() => void selectBot(bot.id, { openChatTab: true })}
            >
              <BotAvatar
                botId={bot.id}
                avatarUpdatedAt={bot.avatarUpdatedAt ?? bot.avatar_updated_at}
                hasAvatar={bot.hasAvatar}
                size={26}
                listening={bot.status === 'working'}
                alt={bot.name}
              />
              <div className="bot-card-text">
                <div className="bot-name">{bot.name}</div>
                <div className="bot-sub">{bot.tagline || bot.slug}</div>
              </div>
              {bot.status === 'needs_you' ? <span className="side-bot-dot warn" title="Needs you" /> : null}
              {bot.status === 'working' ? <span className="side-bot-dot cyan" title="Working" /> : null}
            </button>
          ))}
        </div>

        <div className="side-section sessions">
          <div className="side-title">
            Chats
            <button
              className="link-btn"
              onClick={() => {
                if (activeBot) {
                  void selectBot(activeBot, { newChat: true, openChatTab: true });
                } else {
                  setSessionId('');
                  setMessages([]);
                  setStreamingMap({});
                  setTab('chat');
                  textRef.current?.focus();
                }
              }}
            >
              new
            </button>
          </div>
          {sessions.slice(0, 12).map((session) => (
            <button
              key={session.id}
              className={`session ${sessionId === session.id ? 'active' : ''}`}
              onClick={() => {
                setTab('chat');
                void loadSession(session.id);
              }}
            >
              <span className="session-dot" />
              <span className="session-title">{session.title || 'New chat'}</span>
            </button>
          ))}
        </div>

        <div className="side-foot">
          <span className="status-dot" /> host ready
          <span className="muted">v{info?.version ?? '0.1.0'}</span>
          <button
            className="icon-btn restart"
            title="Restart the local engine (stops running turns)"
            aria-label="Restart the local engine"
            disabled={restartingHost}
            onClick={() => void restartEngine()}
          >
            {restartingHost ? '◌' : '⟳'}
          </button>
        </div>
      </aside>

      <main className="main">
        <header className="topbar">
          {tab === 'chat' && activeBotObj ? (
            <div className="top-chat-head">
              <button
                className="btn ghost top-back-btn"
                title="Back to all bots"
                onClick={() => setTab('bots')}
              >
                ← All bots
              </button>
              <BotAvatar
                botId={activeBotObj.id}
                avatarUpdatedAt={activeBotAvatarUpdatedAt}
                hasAvatar={activeBotObj.hasAvatar}
                size={36}
                listening={activeBotWorking}
                alt={activeBotDisplayName}
              />
              <div className="top-chat-meta">
                <div className="top-title">
                  {activeBotDisplayName}
                  {activeSession?.title ? (
                    <span className="top-session-sep"> · {activeSession.title}</span>
                  ) : null}
                </div>
                <div className="top-sub">
                  {activeBotWorking
                    ? `${activeBotDisplayName} is thinking…`
                    : running && runningBotName
                      ? `${runningBotName} is running another task…`
                      : paused
                        ? 'AUTONOMY PAUSED — resume from the tray'
                        : activeBotObj.tagline || (activeBotIsPrimary ? 'Your all-purpose teammate' : 'Auto Review · gated actions')}
                </div>
              </div>
            </div>
          ) : (
            <div>
              <div className="top-title">
                {navItems.find((item) => item.id === tab)?.label}
              </div>
              <div className="top-sub">
                {running
                  ? `${runningBotName || 'Buddy'} is thinking…`
                  : paused
                    ? 'AUTONOMY PAUSED — resume from the tray'
                    : 'Auto Review · gated actions'}
              </div>
            </div>
          )}
          <div className="top-actions">
            {tab === 'chat' && activeBotObj ? (
              <button
                className="icon-btn"
                title={`${activeBotDisplayName} settings`}
                aria-label={`${activeBotDisplayName} settings`}
                onClick={() => setSettingsBotId(activeBotObj.id)}
              >
                ⚙
              </button>
            ) : null}
            {elevated ? <Badge tone="warn">elevated</Badge> : null}
            <button className="icon-btn" title="Minimize" onClick={() => api.window.minimize()}>
              –
            </button>
            <button className="icon-btn" title="Maximize" onClick={() => api.window.maximize()}>
              □
            </button>
            <button className="icon-btn" title="Close to tray" onClick={() => api.window.close()}>
              ×
            </button>
          </div>
        </header>

        {tab === 'bots' ? (
          <BotInventory
            bots={bots}
            onOpenBot={(botId) => void selectBot(botId, { openChatTab: true })}
            onNewChat={(botId) => void selectBot(botId, { newChat: true, openChatTab: true })}
            onOpenSettings={(botId) => setSettingsBotId(botId)}
            onNewBot={() => setWizardOpen(true)}
          />
        ) : null}

        {tab === 'chat' ? (
          <div className="chat-shell">
            <div className="messages" ref={scrollRef}>
              {messages.length === 0 && Object.keys(streamingMap).length === 0 ? (
                <div className="welcome">
                  <BotAvatar
                    botId={activeBotObj?.id}
                    avatarUpdatedAt={activeBotAvatarUpdatedAt}
                    hasAvatar={activeBotObj?.hasAvatar}
                    size={78}
                    listening={activeBotWorking}
                    alt={activeBotDisplayName}
                  />
                  <h2>Hey, I'm {activeBotDisplayName}.</h2>
                  <p>
                    {activeBotIsPrimary
                      ? 'I can read your mail, make documents, use your browser, run routines, and work through multi-step tasks. Anything sensitive waits for your okay.'
                      : activeBotObj?.tagline ||
                        'I work from my own workspace folder, personality, and purpose instructions. Anything sensitive still waits for your okay.'}
                  </p>
                  <div className="suggestions">
                    {(activeBotIsPrimary
                      ? [
                          'What is on my calendar today?',
                          'Draft a reply to the last unread email.',
                          'Research a good pair of running shoes and show me options.',
                          'Create a Word doc from my notes and email it to me.',
                        ]
                      : [
                          'Introduce yourself and summarize how you can help me.',
                          'Check what reference files are in my workspace folder.',
                          'Help me plan our first task together.',
                          'Create a summary document and save it to outputs/.',
                        ]
                    ).map((text) => (
                      <button key={text} className="suggestion" onClick={() => setComposer(text)}>
                        {text}
                      </button>
                    ))}
                  </div>
                </div>
              ) : null}

              {messages.map((message) => (
                <div key={message.id} className={`bubble-row ${message.role}`}>
                  {message.role === 'assistant' ? (
                    <BotAvatar
                      botId={activeBotObj?.id}
                      avatarUpdatedAt={activeBotAvatarUpdatedAt}
                      hasAvatar={activeBotObj?.hasAvatar}
                      size={28}
                      alt={activeBotDisplayName}
                    />
                  ) : null}
                  <div
                    className={`bubble ${message.role} ${message.pending ? 'pending' : ''} ${
                      message.role === 'assistant' && isRichContent(message.content) ? 'rich' : ''
                    }`}
                  >
                    {message.queued ? <Badge tone="warn">queued</Badge> : null}
                    {message.role === 'assistant' ? (
                      <>
                        <MemoMarkdown
                          content={message.content || (message.pending ? '…' : '')}
                          widgets
                          onSend={widgetSend}
                          onToast={setToast}
                        />
                        {message.content && !message.pending ? (
                          <button
                            className="msg-copy"
                            title="Copy markdown"
                            onClick={() => {
                              void navigator.clipboard.writeText(message.content);
                              setToast('Copied markdown');
                            }}
                          >
                            ⧉
                          </button>
                        ) : null}
                      </>
                    ) : (
                      message.content || (message.pending ? '…' : '')
                    )}
                  </div>
                </div>
              ))}

              {Object.entries(streamingMap).map(([messageId, text]) => (
                <div key={messageId} className="bubble-row assistant">
                  <BotAvatar
                    botId={activeBotObj?.id}
                    avatarUpdatedAt={activeBotAvatarUpdatedAt}
                    hasAvatar={activeBotObj?.hasAvatar}
                    size={28}
                    listening
                    alt={activeBotDisplayName}
                  />
                  <div className="bubble assistant streaming">
                    <MemoMarkdown content={text} widgets onSend={widgetSend} onToast={setToast} />
                  </div>
                </div>
              ))}

              {activeBotWorking && Object.keys(streamingMap).length === 0 ? (
                <div className="bubble-row assistant">
                  <BotAvatar
                    botId={activeBotObj?.id}
                    avatarUpdatedAt={activeBotAvatarUpdatedAt}
                    hasAvatar={activeBotObj?.hasAvatar}
                    size={28}
                    listening
                    alt={activeBotDisplayName}
                  />
                  <div className="bubble assistant streaming">Working on it…</div>
                </div>
              ) : null}
            </div>

            <div className="approval-dock">
              {approvals.slice(0, 2).map((approval) => (
                <ApprovalCard key={approval.id} approval={approval} botsById={botsById} onDecide={decide} />
              ))}
              {vaultRequests.map((request) => (
                <VaultRequestCard
                  key={request.requestId}
                  request={request}
                  onSettled={settleVaultRequest}
                  onToast={setToast}
                />
              ))}
            </div>

            <div className="composer-wrap">
              {queuedNotice ? (
                <div className="queue-banner" role="status">
                  <span>{queuedNotice}</span>
                  <button className="link-btn" onClick={() => setQueuedNotice('')}>
                    dismiss
                  </button>
                </div>
              ) : null}
              {lastActivity ? (
                <button className="activity-peek" onClick={() => setActivityOpen((value) => !value)}>
                  <span className={`peek-dot ${lastActivity.ok === false ? 'bad' : ''}`} />
                  <span className="peek-title">{lastActivity.title}</span>
                  <span className="peek-detail">{lastActivity.detail}</span>
                  <span className="peek-time">{time(lastActivity.ts)}</span>
                </button>
              ) : null}
              {activityOpen ? (
                <div className="activity-pop">
                  {activity.slice(0, 8).map((item) => (
                    <div key={item.id} className="activity-row">
                      <span className={`activity-kind ${item.kind}`}>{item.kind}</span>
                      <span className="activity-title">{item.title}</span>
                      <span className="activity-detail">{item.detail}</span>
                    </div>
                  ))}
                  {activity.length === 0 ? <div className="muted">No activity yet.</div> : null}
                </div>
              ) : null}

              <div className="composer">
                <textarea
                  ref={textRef}
                  value={composer}
                  placeholder={`Tell ${activeBotDisplayName} what to do…`}
                  onChange={(event) => setComposer(event.target.value)}
                  onKeyDown={(event) => {
                    if (event.key === 'Enter' && !event.shiftKey) {
                      event.preventDefault();
                      void send();
                    }
                  }}
                  rows={1}
                />
                <div className="composer-actions">
                  <ModelSelect
                    inventory={modelInventory}
                    value={chatModel}
                    onChange={pickChatModel}
                    onOpen={() => void loadModels()}
                    placeholder={
                      activeBotObj?.model
                        ? `Bot default (${activeBotObj.model.split('/').pop()})`
                        : 'Model: automatic'
                    }
                    title="Model override for this chat (default uses the bot's configured model)"
                  />
                  <label className={`elevate ${elevated ? 'on' : ''}`} title="Allow sends and ordinary writes for this task">
                    <input
                      type="checkbox"
                      checked={elevated}
                      onChange={(event) => setElevated(event.target.checked)}
                    />
                    Do anything
                  </label>
                  {running ? (
                    <>
                      <button className="btn danger" title="Stop the current run" onClick={() => void stopRun()}>
                        Stop
                      </button>
                      <button
                        className="btn danger"
                        disabled={!composer.trim()}
                        title="Cancel the current run and start fresh with this instruction"
                        onClick={() => void send(true)}
                      >
                        Stop &amp; redirect
                      </button>
                    </>
                  ) : null}
                  <button className="send-btn" disabled={!composer.trim()} onClick={() => void send()}>
                    {running ? 'Queue' : 'Send'}
                  </button>
                </div>
              </div>
            </div>
          </div>
        ) : null}

        {tab === 'tasks' ? (
          <div className="panel">
            <div className="panel-head-row">
              <h2>Tasks</h2>
              <select
                className="mode-select filter-select"
                aria-label="Filter tasks by bot"
                value={tasksBotFilter}
                onChange={(event) => setTasksBotFilter(event.target.value)}
              >
                <option value="">All bots</option>
                {bots.map((bot) => (
                  <option key={bot.id} value={bot.id}>
                    {bot.name}
                  </option>
                ))}
              </select>
            </div>
            {tasks.length === 0 ? (
              <p className="muted">
                {tasksBotFilter
                  ? 'No durable tasks for this bot yet.'
                  : 'No durable tasks yet. Ask a bot for a multi-step job.'}
              </p>
            ) : null}
            <div className="cards">
              {tasks.map((task) => {
                const taskBot = task.bot_id ? botsById.get(task.bot_id) : undefined;
                return (
                  <div key={task.id} className="task-card">
                    <button className="task-click" onClick={() => void openTimeline(task.id)}>
                      <div className="task-top">
                        <div className="task-title-group">
                          <span className="task-title">{task.title}</span>
                          <BotChip
                            botId={task.bot_id}
                            botName={task.botName ?? taskBot?.name}
                            avatarUpdatedAt={
                              task.botAvatarUpdatedAt ?? taskBot?.avatarUpdatedAt ?? taskBot?.avatar_updated_at
                            }
                            hasAvatar={taskBot?.hasAvatar ?? Boolean(task.botAvatarUpdatedAt)}
                          />
                        </div>
                        <Badge tone={task.status === 'done' ? 'cyan' : task.status === 'waiting' ? 'warn' : 'neutral'}>
                          {task.status}
                        </Badge>
                      </div>
                      <div className="task-goal">{task.goal}</div>
                      <div className="task-meta">
                        {task.origin} · {task.autonomy} · {time(task.updated_at)} · click for timeline
                      </div>
                    </button>
                    {openTask === task.id && timeline ? (
                      <div className="timeline">
                        <div className="tl-section">
                          <div className="tl-title">Runs</div>
                          {(timeline.runs ?? []).map((run: any) => (
                            <div key={run.id} className="tl-row">
                              <Badge tone={run.status === 'completed' ? 'cyan' : run.status === 'running' ? 'warn' : 'neutral'}>
                                {run.status}
                              </Badge>
                              <span className="tl-detail">
                                {run.mode} {run.model ? `· ${run.model}` : ''} · {time(run.started_at)}
                              </span>
                            </div>
                          ))}
                          {(timeline.runs ?? []).length === 0 ? <div className="muted">no runs yet</div> : null}
                        </div>
                        <div className="tl-section">
                          <div className="tl-title">Waits</div>
                          {(timeline.waits ?? []).map((wait: any) => (
                            <div key={wait.id} className="tl-row">
                              <Badge tone={wait.status === 'pending' ? 'warn' : 'neutral'}>
                                {wait.kind} · {wait.status}
                              </Badge>
                              {wait.kind === 'owner' && wait.status === 'pending' ? (
                                <span className="tl-actions">
                                  <button className="btn ghost" onClick={() => void takeControl(task.id)}>
                                    Take control
                                  </button>
                                  <button className="btn primary" onClick={() => void resumeOwnerWait(wait.id)}>
                                    Resume
                                  </button>
                                </span>
                              ) : null}
                            </div>
                          ))}
                          {(timeline.waits ?? []).length === 0 ? <div className="muted">no waits</div> : null}
                        </div>
                        <div className="tl-section">
                          <div className="tl-title">Approvals</div>
                          {(timeline.approvals ?? []).map((approval: any) => (
                            <div key={approval.id} className="tl-row">
                              <Badge tone={approval.status === 'allowed' ? 'cyan' : approval.status === 'denied' ? 'danger' : 'warn'}>
                                {approval.status}
                              </Badge>
                              <span className="tl-detail">
                                {approval.tool_name} · {time(approval.created_at)}
                              </span>
                            </div>
                          ))}
                          {(timeline.approvals ?? []).length === 0 ? <div className="muted">no approvals</div> : null}
                        </div>
                      </div>
                    ) : null}
                  </div>
                );
              })}
            </div>
          </div>
        ) : null}

        {tab === 'routines' ? (
          <div className="panel">
            <h2>Routines</h2>
            <p className="muted">
              Scheduled work runs with the window closed. Routine email is always a draft; sensitive actions
              still card.
            </p>
            <div className="row wrap" style={{ alignItems: 'center' }}>
              <label className="picker-label">
                <span className="muted">Run as:</span>
                <select
                  className="mode-select"
                  aria-label="Bot for new routines"
                  value={routineBotId}
                  onChange={(event) => setRoutineBotId(event.target.value)}
                >
                  {bots.map((bot) => (
                    <option key={bot.id} value={bot.id}>
                      {bot.name}
                    </option>
                  ))}
                </select>
              </label>
              <button className="btn ghost" onClick={() => void addRoutine('morning_briefing')}>
                + 08:00 briefing
              </button>
              <button className="btn ghost" onClick={() => void addRoutine('inbox_triage')}>
                + 08:00 inbox triage
              </button>
              <button className="btn primary" onClick={() => setShowCustomRoutine((v) => !v)}>
                {showCustomRoutine ? 'Cancel custom' : '+ Custom routine'}
              </button>
            </div>
            {showCustomRoutine ? (
              <section className="settings-card" style={{ marginBottom: 14 }}>
                <h3>New scheduled routine</h3>
                <div className="row wrap">
                  <input
                    value={customRoutineName}
                    placeholder="Routine name (e.g. Weekly fitness check-in)"
                    onChange={(event) => setCustomRoutineName(event.target.value)}
                  />
                  <input
                    value={customRoutineCron}
                    placeholder="Cron (e.g. 0 9 * * 1)"
                    style={{ maxWidth: 180 }}
                    onChange={(event) => setCustomRoutineCron(event.target.value)}
                  />
                </div>
                <textarea
                  className="coding-prompt"
                  rows={3}
                  placeholder="Instructions for the bot when this routine runs…"
                  value={customRoutineInstructions}
                  onChange={(event) => setCustomRoutineInstructions(event.target.value)}
                />
                <button
                  className="btn primary"
                  disabled={!customRoutineName.trim() || !customRoutineCron.trim() || !customRoutineInstructions.trim()}
                  onClick={() => void createCustomRoutine()}
                >
                  Create routine
                </button>
              </section>
            ) : null}
            <div className="cards">
              {routines.map((routine) => {
                let spec: any = {};
                try {
                  spec = JSON.parse(routine.spec_json ?? '{}');
                } catch {
                  spec = {};
                }
                const routineBot = routine.bot_id ? botsById.get(routine.bot_id) : undefined;
                const isEditing = editingRoutineId === routine.id;
                return (
                  <div key={routine.id} className="task-card">
                    <div className="task-top">
                      <div className="task-title-group">
                        <span className="task-title">{routine.name}</span>
                        <BotChip
                          botId={routine.bot_id}
                          botName={routine.botName ?? routineBot?.name}
                          avatarUpdatedAt={
                            routine.botAvatarUpdatedAt ??
                            routineBot?.avatarUpdatedAt ??
                            routineBot?.avatar_updated_at
                          }
                          hasAvatar={routineBot?.hasAvatar ?? Boolean(routine.botAvatarUpdatedAt)}
                        />
                      </div>
                      <Badge tone={routine.enabled ? 'cyan' : 'neutral'}>
                        {routine.enabled ? 'enabled' : 'paused'}
                      </Badge>
                    </div>
                    <div className="task-goal">{routine.instructions}</div>
                    <div className="task-meta">
                      {spec.cron ?? 'cron'} · next {spec.nextRunAt ? new Date(spec.nextRunAt).toLocaleString() : '—'} ·
                      runs {routine.consecutive_unopened ?? 0} unopened
                    </div>
                    {isEditing ? (
                      <div className="routine-edit-box">
                        <div className="row wrap">
                          <input
                            value={editRoutineName}
                            placeholder="Routine name"
                            onChange={(event) => setEditRoutineName(event.target.value)}
                          />
                          <input
                            value={editRoutineCron}
                            placeholder="Cron (e.g. 0 8 * * *)"
                            style={{ maxWidth: 160 }}
                            onChange={(event) => setEditRoutineCron(event.target.value)}
                          />
                          <select
                            className="mode-select"
                            aria-label="Bot for this routine"
                            value={editRoutineBotId}
                            onChange={(event) => setEditRoutineBotId(event.target.value)}
                          >
                            {bots.map((bot) => (
                              <option key={bot.id} value={bot.id}>
                                {bot.name}
                              </option>
                            ))}
                          </select>
                        </div>
                        <div className="approval-actions">
                          <button className="btn primary" onClick={() => void saveEditRoutine(routine.id)}>
                            Save routine
                          </button>
                          <button className="btn ghost" onClick={() => setEditingRoutineId('')}>
                            Cancel
                          </button>
                        </div>
                      </div>
                    ) : (
                      <div className="approval-actions" style={{ marginTop: 8 }}>
                        <button className="btn primary" onClick={() => void runRoutineNow(routine.id)}>
                          Run now
                        </button>
                        <button
                          className="btn ghost"
                          onClick={() => void toggleRoutine(routine.id, !routine.enabled)}
                        >
                          {routine.enabled ? 'Pause' : 'Enable'}
                        </button>
                        <button className="btn ghost" onClick={() => beginEditRoutine(routine)}>
                          Edit
                        </button>
                        {(routine.consecutive_unopened ?? 0) > 0 ? (
                          <button className="btn ghost" onClick={() => void markRoutineOpened(routine.id)}>
                            Mark seen ({routine.consecutive_unopened})
                          </button>
                        ) : null}
                      </div>
                    )}
                  </div>
                );
              })}
              {routines.length === 0 ? (
                <div className="empty-card">
                  <Mascot size={44} />
                  <div>
                    <div>No routines yet</div>
                    <div className="muted">Add the 08:00 briefing, inbox triage, or a custom routine above.</div>
                  </div>
                </div>
              ) : null}
            </div>
          </div>
        ) : null}

        {tab === 'coding' ? (
          <div className="panel">
            <h2>Coding</h2>
            <p className="muted">
              A full-auto ZCode run in an overlay workspace that links to your project. Bot Buddy keeps its
              hooks and guardrails active; dangerous commands are still blocked.
            </p>
            <section className="settings-card">
              <h3>Project folder</h3>
              <div className="row">
                <input
                  value={projectPath}
                  placeholder="C:\path\to\your\project"
                  onChange={(event) => setProjectPath(event.target.value)}
                />
                <button
                  className="btn ghost"
                  onClick={async () => {
                    const picked = await api.pickFolder();
                    if (picked) setProjectPath(picked);
                  }}
                >
                  Browse
                </button>
              </div>
              <textarea
                className="coding-prompt"
                rows={5}
                placeholder="What should the bot change or add? Include how to run the tests."
                value={codingPrompt}
                onChange={(event) => setCodingPrompt(event.target.value)}
              />
              <div className="row wrap" style={{ alignItems: 'center' }}>
                <label className="picker-label">
                  <span className="muted">Bot:</span>
                  <select
                    className="mode-select"
                    aria-label="Bot for coding run"
                    value={codingBotId}
                    onChange={(event) => setCodingBotId(event.target.value)}
                  >
                    {bots.map((bot) => (
                      <option key={bot.id} value={bot.id}>
                        {bot.name}
                      </option>
                    ))}
                  </select>
                </label>
                <ModelSelect
                  inventory={modelInventory}
                  value={codingModel}
                  onChange={pickCodingModel}
                  onOpen={() => void loadModels()}
                  title="Model for this coding run (automatic = bot / ZCode default)"
                />
              </div>
              <button
                className="btn primary"
                disabled={codingBusy || !projectPath.trim() || !codingPrompt.trim()}
                onClick={() => void startCoding()}
              >
                {codingBusy ? 'Starting…' : 'Start coding run'}
              </button>
            </section>
          </div>
        ) : null}

        {tab === 'activity' ? (
          <div className="panel">
            <div className="panel-head-row">
              <h2>Activity</h2>
              <select
                className="mode-select filter-select"
                aria-label="Filter activity by bot"
                value={activityBotFilter}
                onChange={(event) => setActivityBotFilter(event.target.value)}
              >
                <option value="">All bots</option>
                {bots.map((bot) => (
                  <option key={bot.id} value={bot.id}>
                    {bot.name}
                  </option>
                ))}
              </select>
            </div>
            {paused ? (
              <p className="bad-text">Autonomy is paused — scheduled triggers stop and write actions are refused.</p>
            ) : null}
            <p className="muted">Persisted on this machine; survives restarts. Newest first.</p>
            <div className="activity-list">
              {feed.map((item, index) => {
                const feedBot = item.botId ? botsById.get(item.botId) : undefined;
                return (
                  <div key={`${item.ts}-${index}`} className="activity-row">
                    <span className="activity-time">{time(item.ts)}</span>
                    <span className={`activity-kind ${item.kind}`}>{item.kind}</span>
                    {item.botName || item.botId ? (
                      <BotChip
                        botId={item.botId}
                        botName={item.botName ?? feedBot?.name}
                        avatarUpdatedAt={
                          item.botAvatarUpdatedAt ?? feedBot?.avatarUpdatedAt ?? feedBot?.avatar_updated_at
                        }
                        hasAvatar={feedBot?.hasAvatar ?? Boolean(item.botAvatarUpdatedAt)}
                      />
                    ) : null}
                    <div className="activity-body">
                      <span className="activity-title">{item.title}</span>
                      {item.detail ? (
                        <div className="activity-detail">
                          <MemoMarkdown content={item.detail} widgets={false} />
                        </div>
                      ) : null}
                      {item.kind === 'screenshot' && shotUrls[item.file] ? (
                        <img className="activity-shot" src={shotUrls[item.file]} alt="screenshot" />
                      ) : null}
                    </div>
                  </div>
                );
              })}
              {feed.length === 0 ? (
                <p className="muted">
                  {activityBotFilter ? 'No activity recorded for this bot yet.' : 'No activity yet.'}
                </p>
              ) : null}
            </div>
          </div>
        ) : null}

        {tab === 'approvals' ? (
          <div className="panel">
            <h2>Approvals</h2>
            {approvals.length === 0 ? <p className="muted">No pending approvals.</p> : null}
            <div className="cards">
              {approvals.map((approval) => (
                <ApprovalCard key={approval.id} approval={approval} botsById={botsById} onDecide={decide} />
              ))}
            </div>
            {vaultRequests.length ? (
              <>
                <h3>Vault requests</h3>
                <p className="muted">
                  Buddy asked for vault information mid-task (V-07). Answering here saves the entry to your
                  vault and resumes the run.
                </p>
                <div className="cards">
                  {vaultRequests.map((request) => (
                    <div key={request.requestId} className="task-card">
                      <div className="task-top">
                        <span className="task-title">{request.title}</span>
                        <Badge tone={request.kind === 'card' ? 'warn' : 'cyan'}>{request.kind}</Badge>
                      </div>
                      <div className="task-goal">
                        {request.site ? `Credentials will be used on ${request.site}.` : 'Nothing is saved until you fill this in.'}
                      </div>
                      <div className="task-meta">
                        {request.origin ? `${request.origin} run · ` : ''}
                        wants: {request.fields.join(', ')}
                      </div>
                      <div className="approval-actions">
                        <button className="btn primary" onClick={() => setTab('chat')}>
                          Answer in chat
                        </button>
                      </div>
                    </div>
                  ))}
                </div>
              </>
            ) : null}
            <h3>Recent history</h3>
            <button className="btn ghost" onClick={() => void loadApprovalHistory()}>
              Load recent history
            </button>
            <div className="memory-list">
              {approvalHistory.map((item) => {
                const histBot = item.botId ? botsById.get(item.botId) : undefined;
                return (
                  <div key={item.id} className="memory-item">
                    <Badge tone={item.status === 'allowed' ? 'cyan' : item.status === 'denied' ? 'danger' : 'neutral'}>
                      {item.status}
                    </Badge>
                    {item.botName || item.botId ? (
                      <BotChip
                        botId={item.botId}
                        botName={item.botName ?? histBot?.name}
                        avatarUpdatedAt={
                          item.botAvatarUpdatedAt ?? histBot?.avatarUpdatedAt ?? histBot?.avatar_updated_at
                        }
                        hasAvatar={histBot?.hasAvatar ?? Boolean(item.botAvatarUpdatedAt)}
                      />
                    ) : null}
                    <span>
                      {item.tool_name} · {time(item.created_at)}
                    </span>
                  </div>
                );
              })}
            </div>
          </div>
        ) : null}

        {tab === 'settings' ? (
          <div className="panel settings">
            <h2>Settings</h2>
            <section className="settings-card">
              <h3>This machine</h3>
              <div className="kv">
                <span>Host</span>
                <span>{info ? `Electron ${info.electron} · Node ${info.node}` : '…'}</span>
              </div>
              <div className="kv">
                <span>Data</span>
                <span>{info?.docsHome ?? ''}</span>
              </div>
              <div className="kv">
                <span>Local engine</span>
                <button className="link-btn" disabled={restartingHost} onClick={() => void restartEngine()}>
                  {restartingHost ? 'restarting…' : 'restart host'}
                </button>
              </div>
              <div className="kv">
                <span>Approval mode</span>
                <span>Auto Review (ordinary actions auto, sensitive carded)</span>
              </div>
              <div className="kv">
                <span>Setup</span>
                <button className="link-btn" onClick={rerunOnboarding}>
                  re-run onboarding
                </button>
              </div>
            </section>

            <section className="settings-card">
              <h3>Approval mode</h3>
              <p className="muted">
                Auto Review is the default. Read-only blocks writes; Run everything allows ordinary actions.
                Payments and the hard deny list are always enforced.
              </p>
              <select
                className="mode-select"
                value={approvalMode}
                onChange={(event) => void saveApprovalMode(event.target.value)}
              >
                <option value="auto_review">Auto Review</option>
                <option value="read_only">Read only</option>
                <option value="run_everything">Run everything</option>
              </select>
            </section>

            <section className="settings-card">
              <h3>Approval rules</h3>
              <p className="muted">
                Standing allow or ask-first rules applied to tool calls before Auto Review defaults. Ask-first
                rules always win; payments and the hard deny list are never overridden.
              </p>
              <ApprovalRules onToast={setToast} />
            </section>

            <section className="settings-card">
              <h3>Model</h3>
              <p className="muted">
                Pick any provider and model already connected in ZCode — keys stay inside ZCode and are never
                read by Bot Buddy. "Automatic" uses ZCode's own default.
              </p>
              <ModelSelect
                inventory={modelInventory}
                value={globalModel}
                onChange={(value) => void saveGlobalModel(value)}
                onOpen={() => void loadModels()}
              />
              <p className="muted">
                ZCode default right now: {modelInventory?.currentDefault ?? 'automatic fallback'}
                {chatModel ? ` · this chat pins ${chatModel}` : ''}
              </p>
            </section>

            <section className="settings-card">
              <h3>Audit log</h3>
              <p className="muted">Every action and decision is written to a hash-chained local log.</p>
              <button className="btn ghost" onClick={() => void verifyAudit()}>
                Verify chain
              </button>
              {audit ? (
                <p className={audit.ok ? 'ok-text' : 'bad-text'}>
                  {audit.ok ? `Chain intact · ${audit.checked} entries` : `Chain broken at ${audit.checked}`}
                </p>
              ) : null}
            </section>

            <section className="settings-card">
              <h3>Paired phones</h3>
              <p className="muted">
                Let the Bot Buddy phone app reach this laptop over Tailscale. Pairing codes last 5 minutes; a
                paired phone uses the same approval policy as this app and can be revoked at any time.
              </p>
              <div className="row wrap">
                <input
                  value={pairDeviceName}
                  placeholder="Device name"
                  onChange={(event) => setPairDeviceName(event.target.value)}
                />
                <button className="btn primary" onClick={() => void startPairing()}>
                  Pair a phone…
                </button>
              </div>
              {pairOffer ? (
                <div className="row wrap" style={{ alignItems: 'center', marginTop: 10 }}>
                  <img src={pairOffer.qr} alt="Pairing QR code" width={200} height={200} />
                  <div>
                    <p className="muted" style={{ margin: '0 0 6px' }}>
                      In the app: <strong>Pair a laptop</strong> → scan, or enter the code.
                    </p>
                    <div className="kv">
                      <span>Code</span>
                      <span>
                        <strong style={{ letterSpacing: 2 }}>{pairOffer.code}</strong>
                      </span>
                    </div>
                    <div className="kv">
                      <span>Expires</span>
                      <span>{time(pairOffer.expiresAt)}</span>
                    </div>
                  </div>
                </div>
              ) : null}
              <div className="memory-list">
                {devices.map((device) => (
                  <div key={device.id} className="memory-item">
                    <Badge tone={device.revoked_at ? 'neutral' : 'cyan'}>
                      {device.revoked_at ? 'revoked' : 'paired'}
                    </Badge>
                    <span>
                      <strong>{device.name}</strong>
                      {device.last_seen_at ? ` · last seen ${time(device.last_seen_at)}` : ' · never connected'}
                    </span>
                    {!device.revoked_at ? (
                      <button className="link-btn" onClick={() => void revokeDevice(device.id)}>
                        revoke
                      </button>
                    ) : null}
                  </div>
                ))}
              </div>
            </section>

            <section className="settings-card">
              <h3>Memory</h3>
              <p className="muted">Facts Buddy should remember. Secrets are rejected.</p>
              <div className="row">
                <input
                  value={memoryDraft}
                  placeholder="e.g. I prefer concise replies"
                  onChange={(event) => setMemoryDraft(event.target.value)}
                  onKeyDown={(event) => {
                    if (event.key === 'Enter') void addMemory();
                  }}
                />
                <button className="btn primary" onClick={() => void addMemory()}>
                  Add
                </button>
              </div>
              <div className="memory-list">
                {memory.slice(0, 20).map((item) => (
                  <div key={item.id} className="memory-item">
                    <Badge tone="neutral">{item.kind}</Badge>
                    <span>{item.content}</span>
                  </div>
                ))}
              </div>
            </section>

            <section className="settings-card">
              <h3>Google (Gmail + Calendar)</h3>
              <p className="muted">
                Create a Google Cloud OAuth client (Desktop app) with the Gmail and Calendar scopes, then
                paste the client id and secret. Tokens live in the Windows user vault; the model never sees
                them.
              </p>
              <div className="row">
                <input
                  value={clientId}
                  placeholder="OAuth client id"
                  onChange={(event) => setClientId(event.target.value)}
                />
                <input
                  value={clientSecret}
                  placeholder="OAuth client secret"
                  type="password"
                  onChange={(event) => setClientSecret(event.target.value)}
                />
                <button className="btn ghost" onClick={() => void saveGoogleClient()}>
                  Save
                </button>
              </div>
              <div className="row">
                <button className="btn primary" onClick={() => void connectGoogle()}>
                  Connect a Google account
                </button>
              </div>
              {google.accounts.map((account) => (
                <div key={account.id} className="memory-item">
                  <Badge tone="cyan">google</Badge>
                  <span>{account.email}</span>
                  <button className="link-btn" onClick={() => void removeGoogle(account.id)}>
                    remove
                  </button>
                </div>
              ))}
              {!google.configured ? (
                <p className="muted">No OAuth client saved yet.</p>
              ) : null}
            </section>

            <section className="settings-card">
              <h3>Vault manager</h3>
              <p className="muted">
                Logins, cards, addresses, personal info, secure notes and IDs — encrypted with the Windows user
                key (DPAPI). The model only sees masks like “card ••1234”; fills happen inside the browser
                server, and every reveal is audited.
              </p>
              <VaultManager onToast={setToast} />
            </section>

            <section className="settings-card">
              <h3>Skills &amp; plugins</h3>
              <p className="muted">
                Everything Bot Buddy's runs can use: skills, ZCode plugins and MCP servers — plus per-bot tool
                toggles passed to new runs. Desktop-only; the phone cannot change these.
              </p>
              <SkillsPlugins onToast={setToast} />
            </section>

            <section className="settings-card">
              <h3>Other connections</h3>
              <p className="muted">
                The dedicated Chrome profile launches on first browser use. ArtCraft office apps and REA
                appear here as they are configured.
              </p>
            </section>
          </div>
        ) : null}
      </main>
      {onboardingStep >= 0 ? (
        <div className="onboard-overlay">
          <div className="onboard-card">
            <Mascot size={64} listening />
            {onboardingStep === 0 ? (
              <>
                <h2>Hey, I'm Buddy.</h2>
                <p className="muted">
                  I live on this PC: chat, Gmail + Calendar, a private Chrome, your desktop, documents, coding,
                  and routines — sensitive actions wait for your okay. Setup takes a minute and everything is
                  skippable.
                </p>
                <div className="onboard-actions">
                  <button className="btn primary" onClick={() => setOnboardingStep(1)}>
                    Let's go
                  </button>
                  <button className="btn ghost" onClick={() => void finishOnboarding()}>
                    Skip setup
                  </button>
                </div>
              </>
            ) : null}
            {onboardingStep === 1 ? (
              <>
                <h2>Pick my brain</h2>
                <p className="muted">
                  Use any model already connected in ZCode — the keys stay inside ZCode. "Automatic" is fine.
                </p>
                <ModelSelect
                inventory={modelInventory}
                value={globalModel}
                onChange={(value) => void saveGlobalModel(value)}
                onOpen={() => void loadModels()}
              />
                <div className="onboard-actions">
                  <button className="btn primary" onClick={() => setOnboardingStep(2)}>
                    Next
                  </button>
                </div>
              </>
            ) : null}
            {onboardingStep === 2 ? (
              <>
                <h2>Connect Gmail & Calendar</h2>
                <p className="muted">
                  Needs a free Google Cloud OAuth client — exact steps in{' '}
                  <code>docs\OWNER_GUIDE.md</code> (10 minutes, one time). You can also do this later in
                  Settings → Google.
                </p>
                <div className="onboard-actions">
                  <button className="btn primary" onClick={() => setOnboardingStep(3)}>
                    I'll do it later
                  </button>
                </div>
              </>
            ) : null}
            {onboardingStep === 3 ? (
              <>
                <h2>How trust works</h2>
                <p className="muted">
                  Auto Review: ordinary actions run; sends, deletes, and payments show an approval card. Saved
                  cards live only in the Windows vault, and the audit log is tamper-evident. Ctrl+Alt+B is the
                  kill switch.
                </p>
                <div className="onboard-actions">
                  <button className="btn primary" onClick={() => void finishOnboarding()}>
                    Start using Bot Buddy
                  </button>
                </div>
              </>
            ) : null}
          </div>
        </div>
      ) : null}
      {wizardOpen ? (
        <BotWizard
          modelInventory={modelInventory}
          docsHome={info?.docsHome}
          onRefreshModels={() => void loadModels()}
          onClose={() => setWizardOpen(false)}
          onCreated={(created) => {
            setWizardOpen(false);
            void refreshState(created.id).then(() =>
              selectBot(created.id, { newChat: true, openChatTab: true }),
            );
          }}
          onToast={setToast}
        />
      ) : null}
      {settingsBotId ? (
        <BotSettingsModal
          botId={settingsBotId}
          modelInventory={modelInventory}
          onRefreshModels={() => void loadModels()}
          onClose={() => setSettingsBotId(null)}
          onUpdated={() => void refreshState()}
          onDeleted={(deletedId) => {
            setSettingsBotId(null);
            if (activeBotRef.current === deletedId) {
              activeBotRef.current = '';
              setSessionId('');
              sessionRef.current = '';
              setMessages([]);
              setStreamingMap({});
              setTab('bots');
            }
            void refreshState();
          }}
          onToast={setToast}
        />
      ) : null}
      {toast ? <div className="toast">{toast}</div> : null}
    </div>
  );
}
