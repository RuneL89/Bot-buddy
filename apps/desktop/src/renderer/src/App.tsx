import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import QRCode from 'qrcode';
import { MemoMarkdown } from './components/Markdown';
import { classInWords, factsFor } from './components/approvalFacts';

const isRichContent = (text: string) =>
  text.includes('```bb-widget') || /(^|\n)\s*\|[^|]*\|/.test(text);

type Tab = 'chat' | 'tasks' | 'routines' | 'coding' | 'activity' | 'approvals' | 'settings';

interface Bot {
  id: string;
  slug: string;
  name: string;
  workspace_path: string;
}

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

function Mascot({ size = 44, listening = false }: { size?: number; listening?: boolean }) {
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

function Badge({ children, tone = 'neutral' }: { children: React.ReactNode; tone?: string }) {
  return <span className={`badge badge-${tone}`}>{children}</span>;
}

interface ModelOption {
  id: string;
  label?: string;
  reasoningLevels?: string[];
}

interface ModelProvider {
  id: string;
  label: string;
  source: string;
  enabled: boolean;
  models: ModelOption[];
}

interface ModelInventory {
  providers: ModelProvider[];
  currentDefault: string | null;
  globalDefault: string | null;
}

/** Shared dropdown over the ZCode-connected providers; '' means "ZCode default". */
function ModelSelect({
  inventory,
  value,
  onChange,
  title,
  onOpen,
}: {
  inventory: ModelInventory | null;
  value: string;
  onChange: (value: string) => void;
  title?: string;
  onOpen?: () => void;
}) {
  return (
    <select
      className="model-select"
      title={title ?? 'Model'}
      value={value}
      onFocus={onOpen}
      onChange={(e) => onChange(e.target.value)}
    >
      <option value="">Model: automatic</option>
      {(inventory?.providers ?? [])
        .filter((provider) => provider.enabled)
        .map((provider) => (
          <optgroup key={provider.id} label={provider.label}>
            {provider.models.map((model) => {
              const base = `${provider.id}/${model.id}`;
              const levels = model.reasoningLevels?.length ? model.reasoningLevels : [null];
              return levels.map((level) => (
                <option key={`${base}${level ?? ''}`} value={level ? `${base}$${level}` : base}>
                  {model.label ?? model.id}
                  {level ? ` · ${level}` : ''}
                </option>
              ));
            })}
          </optgroup>
        ))}
    </select>
  );
}

function ApprovalCard({
  approval,
  onDecide,
}: {
  approval: Approval;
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
  const [bots, setBots] = useState<Bot[]>([]);
  const [activeBot, setActiveBot] = useState('');
  const [sessions, setSessions] = useState<any[]>([]);
  const [sessionId, setSessionId] = useState('');
  const [messages, setMessages] = useState<Message[]>([]);
  const [streamingMap, setStreamingMap] = useState<Record<string, string>>({});
  const [running, setRunning] = useState(false);
  const [approvals, setApprovals] = useState<Approval[]>([]);
  const [activity, setActivity] = useState<ActivityItem[]>([]);
  const [tab, setTab] = useState<Tab>('chat');
  const [tasks, setTasks] = useState<Task[]>([]);
  const [routines, setRoutines] = useState<any[]>([]);
  const [google, setGoogle] = useState<{ configured: boolean; accounts: any[] }>({
    configured: false,
    accounts: [],
  });
  const [clientId, setClientId] = useState('');
  const [clientSecret, setClientSecret] = useState('');
  const [projectPath, setProjectPath] = useState('');
  const [codingPrompt, setCodingPrompt] = useState('');
  const [codingBusy, setCodingBusy] = useState(false);
  const [vaultCards, setVaultCards] = useState<any[]>([]);
  const [vaultLogins, setVaultLogins] = useState<any[]>([]);
  const [cardNumber, setCardNumber] = useState('');
  const [cardExpiry, setCardExpiry] = useState('');
  const [cardCvv, setCardCvv] = useState('');
  const [cardHolder, setCardHolder] = useState('');
  const [loginSite, setLoginSite] = useState('');
  const [loginUser, setLoginUser] = useState('');
  const [loginPass, setLoginPass] = useState('');
  const [addresses, setAddresses] = useState<any[]>([]);
  const [addrLabel, setAddrLabel] = useState('');
  const [addrStreet, setAddrStreet] = useState('');
  const [addrNumber, setAddrNumber] = useState('');
  const [addrPostal, setAddrPostal] = useState('');
  const [addrCity, setAddrCity] = useState('');
  const [addrCountry, setAddrCountry] = useState('');
  const [editingAddress, setEditingAddress] = useState('');
  const [approvalMode, setApprovalMode] = useState('auto_review');
  const [skills, setSkills] = useState<any[]>([]);
  const [skillName, setSkillName] = useState('');
  const [skillDesc, setSkillDesc] = useState('');
  const [skillBody, setSkillBody] = useState('');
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
  const [shotUrls, setShotUrls] = useState<Record<string, string>>({});
  const [paused, setPaused] = useState(false);
  const [sending, setSending] = useState(false);
  const [approvalHistory, setApprovalHistory] = useState<any[]>([]);
  const [openTask, setOpenTask] = useState('');
  const [timeline, setTimeline] = useState<any>(null);
  const [onboardingStep, setOnboardingStep] = useState(-1);
  const [mcpServers, setMcpServers] = useState<any[]>([]);
  const [installedPlugins, setInstalledPlugins] = useState<any[]>([]);
  const [marketplaces, setMarketplaces] = useState<any[]>([]);
  const [selectedMarketplace, setSelectedMarketplace] = useState('');
  const [availablePlugins, setAvailablePlugins] = useState<any[]>([]);
  const [mcpName, setMcpName] = useState('');
  const [mcpCommand, setMcpCommand] = useState('');
  const [mcpArgs, setMcpArgs] = useState('');
  const [marketplaceSource, setMarketplaceSource] = useState('');
  const [zcodeBusy, setZcodeBusy] = useState(false);

  const sessionRef = useRef('');
  const initialized = useRef(false);
  const scrollRef = useRef<HTMLDivElement>(null);
  const textRef = useRef<HTMLTextAreaElement>(null);
  const messagesRef = useRef<Message[]>([]);

  useEffect(() => {
    sessionRef.current = sessionId;
  }, [sessionId]);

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

  const loadZcodeExtensions = async () => {
    try {
      const mcp = await api.request({ path: '/zcode/mcp' });
      setMcpServers(mcp?.servers ?? []);
      const plugins = await api.request({ path: '/zcode/plugins' });
      setInstalledPlugins(plugins?.installed ?? []);
      setMarketplaces(plugins?.marketplaces ?? []);
    } catch {
      /* host not ready */
    }
  };

  const openMarketplace = async (id: string) => {
    setSelectedMarketplace(id);
    setAvailablePlugins([]);
    if (!id) return;
    try {
      const result = await api.request({ path: `/zcode/plugins/available?marketplace=${encodeURIComponent(id)}` });
      setAvailablePlugins(result?.plugins ?? []);
    } catch (error) {
      setToast(String(error).slice(0, 120));
    }
  };

  const addMcpServerForm = async () => {
    if (!mcpName.trim() || !mcpCommand.trim()) return;
    setZcodeBusy(true);
    try {
      await api.request({
        path: '/zcode/mcp',
        method: 'POST',
        body: {
          name: mcpName.trim(),
          command: mcpCommand.trim(),
          args: mcpArgs.trim() ? mcpArgs.trim().split(/\s+/) : [],
        },
      });
      setMcpName('');
      setMcpCommand('');
      setMcpArgs('');
      await loadZcodeExtensions();
      setToast(`MCP server "${mcpName.trim()}" added — new chats can use it`);
    } catch (error) {
      setToast(String(error).slice(0, 160));
    } finally {
      setZcodeBusy(false);
    }
  };

  const removeMcpServerForm = async (name: string) => {
    setZcodeBusy(true);
    try {
      await api.request({ path: `/zcode/mcp/${encodeURIComponent(name)}`, method: 'DELETE' });
      await loadZcodeExtensions();
      setToast(`MCP server "${name}" removed`);
    } catch (error) {
      setToast(String(error).slice(0, 160));
    } finally {
      setZcodeBusy(false);
    }
  };

  const addMarketplaceForm = async () => {
    if (!marketplaceSource.trim()) return;
    setZcodeBusy(true);
    try {
      await api.request({ path: '/zcode/plugins/marketplace', method: 'POST', body: { source: marketplaceSource.trim() } });
      setMarketplaceSource('');
      await loadZcodeExtensions();
      setToast('Marketplace added');
    } catch (error) {
      setToast(String(error).slice(0, 160));
    } finally {
      setZcodeBusy(false);
    }
  };

  const installPluginForm = async (ref: string) => {
    setZcodeBusy(true);
    try {
      await api.request({ path: '/zcode/plugins/install', method: 'POST', body: { ref } });
      await loadZcodeExtensions();
      await openMarketplace(selectedMarketplace);
      setToast(`Installed ${ref} — new chats can use it`);
    } catch (error) {
      setToast(String(error).slice(0, 160));
    } finally {
      setZcodeBusy(false);
    }
  };

  const togglePlugin = async (id: string, enabled: boolean) => {
    await api.request({ path: '/zcode/plugins/toggle', method: 'POST', body: { id, enabled } });
    await loadZcodeExtensions();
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

  const refreshState = async () => {
    const state = await api.request({ path: '/state' });
    setBots(state.bots ?? []);
    const pending = await api.request({ path: '/approvals?status=pending' });
    setApprovals(pending ?? []);
    void loadModels(); // part of the retried bootstrap so a host restart can't leave the picker empty
    const bot = state.bots?.[0];
    if (!bot) return;
    setActiveBot(bot.id);
    const list = await api.request({ path: `/sessions?botId=${bot.id}` });
    setSessions(list ?? []);
    if (!initialized.current && list?.[0]) {
      initialized.current = true;
      await loadSession(list[0].id);
    } else if (!list?.length) {
      setMessages([]);
      setSessionId('');
    }
  };

  const loadSession = async (id: string) => {
    setSessionId(id);
    setStreamingMap({});
    const list = await api.request({ path: `/messages?sessionId=${id}` });
    setMessages(list ?? []);
  };

  const reloadMessages = async (id: string) => {
    if (!id) return;
    const list = await api.request({ path: `/messages?sessionId=${id}` });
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
    const offNav = api.onNavigate((next) => setTab(next as Tab));
    const off = api.onEvent(({ event, data }) => {
      if (event === 'approval.created') {
        setApprovals((prev) => [data, ...prev.filter((item) => item.id !== data.id)]);
      } else if (event === 'approval.decided') {
        setApprovals((prev) => prev.filter((item) => item.id !== data.id));
      } else if (event === 'run.started') {
        setRunning(true);
        setStreamingMap({});
        pushActivity({ kind: 'status', title: 'Bot started a turn' });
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
        void reloadMessages(data.sessionId);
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
    if (tab === 'tasks') void api.request({ path: '/tasks' }).then((value) => setTasks(value ?? []));
    if (tab === 'routines') void api.request({ path: '/routines' }).then((value) => setRoutines(value ?? []));
    if (tab === 'activity') {
      void api.request({ path: '/activity' }).then(async (value) => {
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
      void api.request({ path: '/memory' }).then((value) => setMemory(value ?? []));
      void api.request({ path: '/google/status' }).then((value) => setGoogle(value));
      void api.request({ path: '/vault/cards' }).then((value) => setVaultCards(value ?? []));
      void api.request({ path: '/vault/logins' }).then((value) => setVaultLogins(value ?? []));
      void api.request({ path: '/addresses' }).then((value) => setAddresses(value ?? []));
      void api.request({ path: '/skills' }).then((value) => setSkills(value ?? []));
      void api
        .request({ path: '/settings/approvalMode' })
        .then((value) => setApprovalMode(value?.value ?? 'auto_review'));
      void loadZcodeExtensions();
    }
  }, [tab]);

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
    await api.request({ path: '/routines', method: 'POST', body: { preset } });
    await loadRoutines();
    setToast('Routine added');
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
      const result = await api.request({
        path: '/coding/start',
        method: 'POST',
        body: { projectPath: projectPath.trim(), prompt: codingPrompt.trim(), model: codingModel || undefined },
      });
      if (result?.sessionId) {
        setSessionId(result.sessionId);
        sessionRef.current = result.sessionId;
      }
      setCodingPrompt('');
      setTab('chat');
      setToast(`Coding run started in ${result.overlay}`);
    } finally {
      setCodingBusy(false);
    }
  };

  const addCard = async () => {
    const match = cardExpiry.trim().match(/^(\d{1,2})\s*\/\s*(\d{2,4})$/);
    if (!match || !cardNumber.trim() || !cardCvv.trim()) {
      setToast('Enter number, MM/YY expiry and CVV');
      return;
    }
    const expMonth = Number(match[1]);
    const expYear = match[2].length === 2 ? 2000 + Number(match[2]) : Number(match[2]);
    await api.request({
      path: '/vault/cards',
      method: 'POST',
      body: { number: cardNumber, expMonth, expYear, cvv: cardCvv, holder: cardHolder },
    });
    setCardNumber('');
    setCardExpiry('');
    setCardCvv('');
    setCardHolder('');
    setToast('Card saved in the vault');
    setVaultCards(await api.request({ path: '/vault/cards' }));
  };

  const addLogin = async () => {
    if (!loginSite.trim() || !loginUser.trim() || !loginPass.trim()) {
      setToast('Enter site, username and password');
      return;
    }
    await api.request({
      path: '/vault/logins',
      method: 'POST',
      body: { site: loginSite, username: loginUser, password: loginPass },
    });
    setLoginSite('');
    setLoginUser('');
    setLoginPass('');
    setToast('Login saved in the vault');
    setVaultLogins(await api.request({ path: '/vault/logins' }));
  };

  const removeVault = async (id: string) => {
    try {
      await api.request({ path: `/vault/${id}`, method: 'DELETE' });
      setVaultCards(await api.request({ path: '/vault/cards' }));
      setVaultLogins(await api.request({ path: '/vault/logins' }));
      setToast('Removed from the vault');
    } catch (error) {
      setToast(`Vault remove failed: ${String(error).slice(0, 120)}`);
    }
  };

  const resetAddressForm = () => {
    setAddrLabel('');
    setAddrStreet('');
    setAddrNumber('');
    setAddrPostal('');
    setAddrCity('');
    setAddrCountry('');
    setEditingAddress('');
  };

  const saveAddress = async () => {
    if (!addrLabel.trim()) {
      setToast('Give the place a name (Home, Work…)');
      return;
    }
    const body = {
      label: addrLabel.trim(),
      street: addrStreet.trim(),
      number: addrNumber.trim(),
      postalCode: addrPostal.trim(),
      city: addrCity.trim(),
      country: addrCountry.trim(),
    };
    try {
      if (editingAddress) {
        await api.request({ path: `/addresses/${editingAddress}`, method: 'PUT', body });
        setToast('Address updated');
      } else {
        await api.request({ path: '/addresses', method: 'POST', body });
        setToast('Address saved — Buddy uses it for delivery questions');
      }
      resetAddressForm();
      setAddresses(await api.request({ path: '/addresses' }));
    } catch (error) {
      setToast(`Address save failed: ${String(error).slice(0, 120)}`);
    }
  };

  const editAddress = (row: any) => {
    setEditingAddress(row.id);
    setAddrLabel(row.label ?? '');
    setAddrStreet(row.street ?? '');
    setAddrNumber(row.number ?? '');
    setAddrPostal(row.postalCode ?? '');
    setAddrCity(row.city ?? '');
    setAddrCountry(row.country ?? '');
  };

  const removeAddress = async (id: string) => {
    try {
      await api.request({ path: `/addresses/${id}`, method: 'DELETE' });
      if (editingAddress === id) resetAddressForm();
      setAddresses(await api.request({ path: '/addresses' }));
      setToast('Address removed');
    } catch (error) {
      setToast(`Address remove failed: ${String(error).slice(0, 120)}`);
    }
  };

  const saveApprovalMode = async (mode: string) => {
    setApprovalMode(mode);
    await api.request({ path: '/settings/approvalMode', method: 'PUT', body: { value: mode } });
    setToast(`Approval mode: ${mode}`);
  };

  const addSkill = async () => {
    if (!skillName.trim() || !skillBody.trim()) {
      setToast('Skill needs a name and content');
      return;
    }
    await api.request({
      path: '/skills',
      method: 'POST',
      body: { name: skillName.trim(), description: skillDesc.trim(), content: skillBody.trim() },
    });
    setSkillName('');
    setSkillDesc('');
    setSkillBody('');
    setSkills(await api.request({ path: '/skills' }));
    setToast('Skill saved');
  };

  const removeSkill = async (id: string) => {
    try {
      await api.request({ path: `/skills/${id}`, method: 'DELETE' });
      setSkills(await api.request({ path: '/skills' }));
      setToast('Skill removed');
    } catch (error) {
      setToast(`Skill remove failed: ${String(error).slice(0, 120)}`);
    }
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
    // While a run is active: plain send = queue (host answers right after the current
    // step); interrupt = cancel the run and start fresh with this instruction.
    if (running && !interrupt) {
      try {
        const result = await api.request({
          path: '/chat',
          method: 'POST',
          body: { botId: activeBot, text, sessionId: sessionId || undefined, interrupt: false },
        });
        if (!sessionId) setSessionId(result.sessionId);
        sessionRef.current = result.sessionId;
        setToast('Queued — Buddy answers after the current step');
      } catch (error) {
        setToast(`Queue failed: ${String(error).slice(0, 120)}`);
      }
      return;
    }
    setRunning(true);
    setStreamingMap({});
    if (!running || interrupt) {
      setMessages((prev) => [
        ...prev,
        { id: `local-${Date.now()}`, role: 'user', content: text, createdAt: new Date().toISOString() },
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
          interrupt,
        },
      });
      if (!sessionId) setSessionId(result.sessionId);
      sessionRef.current = result.sessionId;
      const list = await api.request({ path: `/sessions?botId=${activeBot}` });
      setSessions(list ?? []);
    } catch (error) {
      setRunning(false);
      pushActivity({ kind: 'error', title: 'send failed', detail: String(error) });
    }
  };

  const doSendRef = useRef(doSend);
  doSendRef.current = doSend;
  // Widget buttons take priority over a running Buddy: they interrupt and start fresh.
  const widgetSend = useCallback((text: string) => {
    void doSendRef.current(text, true);
  }, []);

  const stopRun = async () => {
    try {
      await api.request({ path: '/runs/cancel-all', method: 'POST' });
      setRunning(false);
      setToast('Stopped');
    } catch (error) {
      setToast(`Stop failed: ${String(error).slice(0, 120)}`);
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

  const verifyAudit = async () => {
    const result = await api.request({ path: '/audit/verify' });
    setAudit(result);
  };

  const addMemory = async () => {
    if (!memoryDraft.trim()) return;
    await api.request({
      path: '/memory',
      method: 'POST',
      body: { content: memoryDraft.trim(), kind: 'fact' },
    });
    setMemoryDraft('');
    const list = await api.request({ path: '/memory' });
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
            <div className="brand-sub">{running ? 'working' : 'local · private'}</div>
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

        <div className="side-section">
          <div className="side-title">Bot</div>
          {bots.map((bot) => (
            <button
              key={bot.id}
              className={`bot-card ${activeBot === bot.id ? 'active' : ''}`}
              onClick={() => setActiveBot(bot.id)}
            >
              <Mascot size={26} />
              <div>
                <div className="bot-name">{bot.name}</div>
                <div className="bot-sub">{bot.slug}</div>
              </div>
            </button>
          ))}
        </div>

        <div className="side-section sessions">
          <div className="side-title">
            Chats
            <button
              className="link-btn"
              onClick={() => {
                setSessionId('');
                setMessages([]);
                setStreamingMap({});
                setTab('chat');
                textRef.current?.focus();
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
          <div>
            <div className="top-title">
              {tab === 'chat' ? activeSession?.title || 'New chat' : navItems.find((item) => item.id === tab)?.label}
            </div>
            <div className="top-sub">
              {running
                ? 'Buddy is thinking…'
                : paused
                  ? 'AUTONOMY PAUSED — resume from the tray'
                  : 'Auto Review · gated actions'}
            </div>
          </div>
          <div className="top-actions">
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

        {tab === 'chat' ? (
          <div className="chat-shell">
            <div className="messages" ref={scrollRef}>
              {messages.length === 0 && Object.keys(streamingMap).length === 0 ? (
                <div className="welcome">
                  <Mascot size={76} />
                  <h2>Hey, I'm Buddy.</h2>
                  <p>
                    I can read your mail, make documents, use your browser, run routines, and work through
                    multi-step tasks. Anything sensitive waits for your okay.
                  </p>
                  <div className="suggestions">
                    {[
                      'What is on my calendar today?',
                      'Draft a reply to the last unread email.',
                      'Research a good pair of running shoes and show me options.',
                      'Create a Word doc from my notes and email it to me.',
                    ].map((text) => (
                      <button key={text} className="suggestion" onClick={() => setComposer(text)}>
                        {text}
                      </button>
                    ))}
                  </div>
                </div>
              ) : null}

              {messages.map((message) => (
                <div key={message.id} className={`bubble-row ${message.role}`}>
                  {message.role === 'assistant' ? <Mascot size={28} /> : null}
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
                  <Mascot size={28} listening />
                  <div className="bubble assistant streaming">
                    <MemoMarkdown content={text} widgets onSend={widgetSend} onToast={setToast} />
                  </div>
                </div>
              ))}

              {running && Object.keys(streamingMap).length === 0 ? (
                <div className="bubble-row assistant">
                  <Mascot size={28} listening />
                  <div className="bubble assistant streaming">Working on it…</div>
                </div>
              ) : null}
            </div>

            <div className="approval-dock">
              {approvals.slice(0, 2).map((approval) => (
                <ApprovalCard key={approval.id} approval={approval} onDecide={decide} />
              ))}
            </div>

            <div className="composer-wrap">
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
                  placeholder="Tell Buddy what to do…"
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
                    title="Model for this chat (automatic = ZCode default)"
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
                      <button className="btn danger" title="Stop Buddy's current run" onClick={() => void stopRun()}>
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
            <h2>Tasks</h2>
            {tasks.length === 0 ? <p className="muted">No durable tasks yet. Ask Buddy for a multi-step job.</p> : null}
            <div className="cards">
              {tasks.map((task) => (
                <div key={task.id} className="task-card">
                  <button className="task-click" onClick={() => void openTimeline(task.id)}>
                    <div className="task-top">
                      <span className="task-title">{task.title}</span>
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
              ))}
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
            <div className="row wrap">
              <button className="btn ghost" onClick={() => void addRoutine('morning_briefing')}>
                + 08:00 briefing
              </button>
              <button className="btn ghost" onClick={() => void addRoutine('inbox_triage')}>
                + 08:00 inbox triage
              </button>
            </div>
            <div className="cards">
              {routines.map((routine) => {
                let spec: any = {};
                try {
                  spec = JSON.parse(routine.spec_json ?? '{}');
                } catch {
                  spec = {};
                }
                return (
                  <div key={routine.id} className="task-card">
                    <div className="task-top">
                      <span className="task-title">{routine.name}</span>
                      <Badge tone={routine.enabled ? 'cyan' : 'neutral'}>
                        {routine.enabled ? 'enabled' : 'paused'}
                      </Badge>
                    </div>
                    <div className="task-goal">{routine.instructions}</div>
                    <div className="task-meta">
                      {spec.cron ?? 'cron'} · next {spec.nextRunAt ? new Date(spec.nextRunAt).toLocaleString() : '—'} ·
                      runs {routine.consecutive_unopened ?? 0} unopened
                    </div>
                    <div className="approval-actions">
                      <button className="btn primary" onClick={() => void runRoutineNow(routine.id)}>
                        Run now
                      </button>
                      <button
                        className="btn ghost"
                        onClick={() => void toggleRoutine(routine.id, !routine.enabled)}
                      >
                        {routine.enabled ? 'Pause' : 'Enable'}
                      </button>
                    </div>
                  </div>
                );
              })}
              {routines.length === 0 ? (
                <div className="empty-card">
                  <Mascot size={44} />
                  <div>
                    <div>No routines yet</div>
                    <div className="muted">Add the 08:00 briefing and inbox triage presets above.</div>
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
                placeholder="What should Buddy change or add? Include how to run the tests."
                value={codingPrompt}
                onChange={(event) => setCodingPrompt(event.target.value)}
              />
              <div className="row">
                <ModelSelect
                  inventory={modelInventory}
                  value={codingModel}
                  onChange={pickCodingModel}
                  onOpen={() => void loadModels()}
                  title="Model for this coding run (automatic = ZCode default)"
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
            <h2>Activity</h2>
            {paused ? (
              <p className="bad-text">Autonomy is paused — scheduled triggers stop and write actions are refused.</p>
            ) : null}
            <p className="muted">Persisted on this machine; survives restarts. Newest first.</p>
            <div className="activity-list">
              {feed.map((item, index) => (
                <div key={`${item.ts}-${index}`} className="activity-row">
                  <span className="activity-time">{time(item.ts)}</span>
                  <span className={`activity-kind ${item.kind}`}>{item.kind}</span>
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
              ))}
              {feed.length === 0 ? <p className="muted">Loading the activity feed…</p> : null}
            </div>
          </div>
        ) : null}

        {tab === 'approvals' ? (
          <div className="panel">
            <h2>Approvals</h2>
            {approvals.length === 0 ? <p className="muted">No pending approvals.</p> : null}
            <div className="cards">
              {approvals.map((approval) => (
                <ApprovalCard key={approval.id} approval={approval} onDecide={decide} />
              ))}
            </div>
            <h3>Recent history</h3>
            <button className="btn ghost" onClick={() => void loadApprovalHistory()}>
              Load recent history
            </button>
            <div className="memory-list">
              {approvalHistory.map((item) => (
                <div key={item.id} className="memory-item">
                  <Badge tone={item.status === 'allowed' ? 'cyan' : item.status === 'denied' ? 'danger' : 'neutral'}>
                    {item.status}
                  </Badge>
                  <span>
                    {item.tool_name} · {time(item.created_at)}
                  </span>
                </div>
              ))}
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
              <h3>Skills</h3>
              <p className="muted">
                Reusable instructions the bot receives when a new session starts. Secrets are not allowed.
              </p>
              <div className="row wrap">
                <input value={skillName} placeholder="Skill name" onChange={(event) => setSkillName(event.target.value)} />
                <input
                  value={skillDesc}
                  placeholder="One-line description"
                  onChange={(event) => setSkillDesc(event.target.value)}
                />
              </div>
              <textarea
                className="coding-prompt"
                rows={3}
                placeholder="When to use it, and the steps to follow…"
                value={skillBody}
                onChange={(event) => setSkillBody(event.target.value)}
              />
              <button className="btn primary" onClick={() => void addSkill()}>
                Save skill
              </button>
              <div className="memory-list">
                {skills.map((skill) => (
                  <div key={skill.id} className="memory-item">
                    <Badge tone="cyan">skill</Badge>
                    <span>
                      <strong>{skill.name}</strong>
                      {skill.description ? ` · ${skill.description}` : ''}
                    </span>
                    <button className="link-btn" onClick={() => void removeSkill(skill.id)}>
                      remove
                    </button>
                  </div>
                ))}
              </div>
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
              <h3>Vault</h3>
              <p className="muted">
                Cards and site logins are encrypted with the Windows user key (DPAPI). The model only sees
                “card ending 1234”; fills happen inside the browser server.
              </p>
              <h4>Cards</h4>
              <div className="row wrap">
                <input
                  value={cardNumber}
                  placeholder="Card number"
                  onChange={(event) => setCardNumber(event.target.value)}
                />
                <input
                  value={cardExpiry}
                  placeholder="MM/YY"
                  onChange={(event) => setCardExpiry(event.target.value)}
                />
                <input
                  value={cardCvv}
                  type="password"
                  placeholder="CVV"
                  onChange={(event) => setCardCvv(event.target.value)}
                />
                <input
                  value={cardHolder}
                  placeholder="Name on card"
                  onChange={(event) => setCardHolder(event.target.value)}
                />
                <button className="btn primary" onClick={() => void addCard()}>
                  Add card
                </button>
              </div>
              {vaultCards.map((card) => (
                <div key={card.id} className="memory-item">
                  <Badge tone="warn">card</Badge>
                  <span>
                    •••• {card.last4} · {String(card.expMonth).padStart(2, '0')}/{String(card.expYear).slice(-2)}
                  </span>
                  <button className="link-btn" onClick={() => void removeVault(card.id)}>
                    remove
                  </button>
                </div>
              ))}
              <h4>Site logins</h4>
              <div className="row wrap">
                <input
                  value={loginSite}
                  placeholder="example.com"
                  onChange={(event) => setLoginSite(event.target.value)}
                />
                <input
                  value={loginUser}
                  placeholder="Username"
                  onChange={(event) => setLoginUser(event.target.value)}
                />
                <input
                  value={loginPass}
                  type="password"
                  placeholder="Password"
                  onChange={(event) => setLoginPass(event.target.value)}
                />
                <button className="btn primary" onClick={() => void addLogin()}>
                  Add login
                </button>
              </div>
              {vaultLogins.map((login) => (
                <div key={login.id} className="memory-item">
                  <Badge tone="cyan">login</Badge>
                  <span>
                    {login.site} · {login.username}
                  </span>
                  <button className="link-btn" onClick={() => void removeVault(login.id)}>
                    remove
                  </button>
                </div>
              ))}
            </section>

            <section className="settings-card">
              <h3>Addresses</h3>
              <p className="muted">
                Places Buddy knows for delivery and shipping questions (Home, Work…). Stored locally; the
                agent sees them in new chats.
              </p>
              <div className="row wrap">
                <input
                  value={addrLabel}
                  placeholder="Place name (Home, Work…)"
                  onChange={(event) => setAddrLabel(event.target.value)}
                />
                <input
                  value={addrStreet}
                  placeholder="Street"
                  onChange={(event) => setAddrStreet(event.target.value)}
                />
                <input
                  value={addrNumber}
                  placeholder="Number"
                  onChange={(event) => setAddrNumber(event.target.value)}
                />
                <input
                  value={addrPostal}
                  placeholder="Postal code"
                  onChange={(event) => setAddrPostal(event.target.value)}
                />
                <input
                  value={addrCity}
                  placeholder="City"
                  onChange={(event) => setAddrCity(event.target.value)}
                />
                <input
                  value={addrCountry}
                  placeholder="Country"
                  onChange={(event) => setAddrCountry(event.target.value)}
                />
                <button className="btn primary" onClick={() => void saveAddress()}>
                  {editingAddress ? 'Save changes' : 'Add address'}
                </button>
                {editingAddress ? (
                  <button className="btn ghost" onClick={resetAddressForm}>
                    Cancel
                  </button>
                ) : null}
              </div>
              {addresses.map((row) => (
                <div key={row.id} className="memory-item">
                  <Badge tone="cyan">{row.label}</Badge>
                  <span>
                    {[
                      [row.street, row.number].filter(Boolean).join(' '),
                      row.postalCode,
                      row.city,
                      row.country,
                    ]
                      .filter(Boolean)
                      .join(', ')}
                  </span>
                  <button className="link-btn" onClick={() => editAddress(row)}>
                    edit
                  </button>
                  <button className="link-btn" onClick={() => void removeAddress(row.id)}>
                    remove
                  </button>
                </div>
              ))}
            </section>

            <section className="settings-card">
              <h3>Plugins &amp; MCP servers</h3>
              <p className="muted">
                Everything Bot Buddy's agent runs can use: ZCode plugins and MCP servers. Changes apply to new
                chats; core Bot Buddy servers cannot be removed here.
              </p>

              <div className="sub-title">MCP servers</div>
              <div className="memory-list">
                {mcpServers.map((server) => (
                  <div key={server.name} className="memory-item">
                    <Badge tone={server.botbuddy ? 'cyan' : 'neutral'}>
                      {server.botbuddy ? 'core' : 'mcp'}
                    </Badge>
                    <span className="mcp-name">
                      <strong>{server.name}</strong>
                      <span className="mcp-cmd">{server.command} {server.args.join(' ')}</span>
                      {server.envKeys.length ? <span className="mcp-cmd">env: {server.envKeys.join(', ')}</span> : null}
                    </span>
                    <button
                      className="link-btn"
                      disabled={zcodeBusy || server.botbuddy}
                      title={server.botbuddy ? 'Core Bot Buddy servers cannot be removed' : 'Remove server'}
                      onClick={() => void removeMcpServerForm(server.name)}
                    >
                      remove
                    </button>
                  </div>
                ))}
              </div>
              <div className="row wrap">
                <input value={mcpName} placeholder="name (e.g. my-server)" onChange={(event) => setMcpName(event.target.value)} />
                <input value={mcpCommand} placeholder="command (e.g. node)" onChange={(event) => setMcpCommand(event.target.value)} />
                <input value={mcpArgs} placeholder="args (space separated)" onChange={(event) => setMcpArgs(event.target.value)} />
                <button className="btn primary" disabled={zcodeBusy} onClick={() => void addMcpServerForm()}>
                  Add MCP server
                </button>
              </div>

              <div className="sub-title">Installed plugins</div>
              <div className="memory-list">
                {installedPlugins.map((plugin) => (
                  <div key={plugin.id} className="memory-item">
                    <Badge tone={plugin.enabled ? 'cyan' : 'neutral'}>{plugin.enabled ? 'on' : 'off'}</Badge>
                    <span>
                      <strong>{plugin.name}</strong> v{plugin.version} <span className="muted">· {plugin.marketplace}</span>
                    </span>
                    <button className="link-btn" disabled={zcodeBusy} onClick={() => void togglePlugin(plugin.id, !plugin.enabled)}>
                      {plugin.enabled ? 'disable' : 'enable'}
                    </button>
                  </div>
                ))}
                {installedPlugins.length === 0 ? <div className="muted">No plugins installed.</div> : null}
              </div>

              <div className="sub-title">Marketplaces</div>
              <div className="row wrap">
                <select
                  className="mode-select"
                  value={selectedMarketplace}
                  onChange={(event) => void openMarketplace(event.target.value)}
                >
                  <option value="">Browse a marketplace…</option>
                  {marketplaces.map((marketplace) => (
                    <option key={marketplace.id} value={marketplace.id}>
                      {marketplace.name} ({marketplace.pluginCount})
                    </option>
                  ))}
                </select>
                <input
                  value={marketplaceSource}
                  placeholder="add marketplace: path or repo URL"
                  onChange={(event) => setMarketplaceSource(event.target.value)}
                />
                <button className="btn ghost" disabled={zcodeBusy} onClick={() => void addMarketplaceForm()}>
                  Add marketplace
                </button>
              </div>
              {selectedMarketplace ? (
                <div className="memory-list">
                  {availablePlugins.map((plugin) => (
                    <div key={`${plugin.marketplace}:${plugin.name}`} className="memory-item">
                      <Badge tone={plugin.installed ? 'cyan' : 'neutral'}>{plugin.installed ? 'installed' : 'available'}</Badge>
                      <span className="mcp-name">
                        <strong>{plugin.name}</strong>
                        <span className="mcp-cmd">{plugin.description}</span>
                      </span>
                      {!plugin.installed ? (
                        <button
                          className="btn primary"
                          disabled={zcodeBusy}
                          onClick={() => void installPluginForm(`${plugin.name}@${plugin.marketplace}`)}
                        >
                          Install
                        </button>
                      ) : null}
                    </div>
                  ))}
                  {availablePlugins.length === 0 ? <div className="muted">Loading plugins…</div> : null}
                </div>
              ) : null}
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
      {toast ? <div className="toast">{toast}</div> : null}
    </div>
  );
}
