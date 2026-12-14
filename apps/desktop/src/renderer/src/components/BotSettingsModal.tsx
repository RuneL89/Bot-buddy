import { useCallback, useEffect, useRef, useState } from 'react';
import { BotAvatar, clearBotAvatarCache } from './BotAvatar';
import { ConfirmDialog } from './ConfirmDialog';
import { ModelSelect } from './ModelSelect';
import { useModalFocusTrap } from './useModalFocusTrap';
import {
  PAYMENT_TOOL_ENTRY,
  formatBytes,
  formatRelativeTime,
  isPaymentToolEntry,
  isPrimaryBot,
  parseHostError,
  type BotDetail,
  type BotFileEntry,
  type McpServerSummary,
  type ModelInventory,
} from './botTypes';

const api = window.botbuddy;

type SettingsTab = 'profile' | 'mascot' | 'files' | 'tools' | 'danger';

export function BotSettingsModal({
  botId,
  modelInventory,
  onRefreshModels,
  onClose,
  onUpdated,
  onDeleted,
  onToast,
}: {
  botId: string;
  modelInventory: ModelInventory | null;
  onRefreshModels: () => void;
  onClose: () => void;
  onUpdated: () => void;
  onDeleted: (deletedBotId: string) => void;
  onToast: (message: string) => void;
}) {
  const [activeTab, setActiveTab] = useState<SettingsTab>('profile');
  const [bot, setBot] = useState<BotDetail | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');

  // Profile & Instructions fields
  const [name, setName] = useState('');
  const [tagline, setTagline] = useState('');
  const [model, setModel] = useState('');
  const [personalityMd, setPersonalityMd] = useState('');
  const [purposeMd, setPurposeMd] = useState('');
  const [savingProfile, setSavingProfile] = useState(false);

  // Mascot tab
  const [tweak, setTweak] = useState('');
  const [mascotBusy, setMascotBusy] = useState(false);
  const [mascotError, setMascotError] = useState('');

  // Workspace Files tab
  const [workspacePath, setWorkspacePath] = useState('');
  const [files, setFiles] = useState<BotFileEntry[]>([]);
  const [filesLoading, setFilesLoading] = useState(false);
  const [uploading, setUploading] = useState(false);
  const [pendingDeleteFile, setPendingDeleteFile] = useState<BotFileEntry | null>(null);
  const [deletingFile, setDeletingFile] = useState(false);

  // Tools tab
  const [mcpServers, setMcpServers] = useState<McpServerSummary[]>([]);
  const [disabledTools, setDisabledTools] = useState<string[]>([]);
  const [toolsBusy, setToolsBusy] = useState(false);

  // Danger Zone tab
  const [confirmDeleteBot, setConfirmDeleteBot] = useState(false);
  const [deletingBot, setDeletingBot] = useState(false);
  const modalCardRef = useRef<HTMLDivElement>(null);

  // Pause outer Tab trapping while a nested ConfirmDialog owns focus.
  useModalFocusTrap(modalCardRef, { active: !confirmDeleteBot && !pendingDeleteFile });

  // Reset transient modal state whenever botId changes without an unmount.
  useEffect(() => {
    setActiveTab('profile');
    setTweak('');
    setMascotBusy(false);
    setMascotError('');
    setPendingDeleteFile(null);
    setConfirmDeleteBot(false);
    setError('');
    setFiles([]);
    setWorkspacePath('');
  }, [botId]);

  const loadBot = useCallback(async () => {
    setLoading(true);
    setError('');
    try {
      const detail = (await api.request({ path: `/bots/${encodeURIComponent(botId)}` })) as BotDetail;
      setBot(detail);
      setName(detail.name ?? '');
      setTagline(detail.tagline ?? '');
      setModel(detail.model ?? '');
      setPersonalityMd(detail.personalityMd ?? '');
      setPurposeMd(detail.purposeMd ?? '');
      setWorkspacePath(detail.workspace_path ?? '');
      setDisabledTools(Array.isArray(detail.disabledTools) ? detail.disabledTools : []);
    } catch (err) {
      setError(parseHostError(err, 'Could not load bot settings'));
    } finally {
      setLoading(false);
    }
  }, [botId]);

  const loadFiles = useCallback(async () => {
    setFilesLoading(true);
    try {
      const res = await api.request({ path: `/bots/${encodeURIComponent(botId)}/files` });
      if (res?.workspacePath) setWorkspacePath(String(res.workspacePath));
      setFiles(Array.isArray(res?.files) ? res.files : []);
    } catch (err) {
      onToast(parseHostError(err, 'Could not list workspace files'));
    } finally {
      setFilesLoading(false);
    }
  }, [botId, onToast]);

  const loadTools = useCallback(async () => {
    try {
      const [mcpRes, toolsRes] = await Promise.all([
        api.request({ path: '/zcode/mcp' }),
        api.request({ path: `/bots/${encodeURIComponent(botId)}/tools` }),
      ]);
      setMcpServers(Array.isArray(mcpRes?.servers) ? mcpRes.servers : []);
      setDisabledTools(Array.isArray(toolsRes?.disabledTools) ? toolsRes.disabledTools : []);
    } catch (err) {
      onToast(parseHostError(err, 'Could not load MCP tools'));
    }
  }, [botId, onToast]);

  useEffect(() => {
    void loadBot();
  }, [loadBot]);

  useEffect(() => {
    if (activeTab === 'files') void loadFiles();
    if (activeTab === 'tools') void loadTools();
  }, [activeTab, loadFiles, loadTools]);

  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      if (event.key === 'Escape' && !deletingBot && !confirmDeleteBot && !pendingDeleteFile) {
        onClose();
      }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [confirmDeleteBot, deletingBot, onClose, pendingDeleteFile]);

  const primary = isPrimaryBot(bot);

  const reloadFromDisk = async () => {
    await loadBot();
    onToast('Reloaded instructions from disk');
  };

  const saveProfile = async () => {
    if (!bot || !name.trim()) return;
    setSavingProfile(true);
    setError('');
    try {
      const payload: Record<string, unknown> = {
        name: name.trim(),
        tagline: tagline.trim() || null,
        model: model.trim() || null,
      };
      if (!primary) {
        payload.personalityMd = personalityMd;
        payload.purposeMd = purposeMd;
      }
      const updated = (await api.request({
        path: `/bots/${encodeURIComponent(bot.id)}`,
        method: 'PUT',
        body: payload,
      })) as BotDetail;
      setBot(updated);
      setName(updated.name ?? '');
      setTagline(updated.tagline ?? '');
      setModel(updated.model ?? '');
      if (!primary) {
        setPersonalityMd(updated.personalityMd ?? '');
        setPurposeMd(updated.purposeMd ?? '');
      }
      onToast('Saved changes');
      onUpdated();
    } catch (err) {
      setError(parseHostError(err, 'Save failed'));
    } finally {
      setSavingProfile(false);
    }
  };

  const regenerateMascot = async () => {
    if (!bot || primary || mascotBusy) return;
    setMascotBusy(true);
    setMascotError('');
    try {
      const res = await api.request({
        path: `/bots/${encodeURIComponent(bot.id)}/avatar/generate`,
        method: 'POST',
        body: {
          tweak: tweak.trim() || undefined,
          model: model.trim() || bot.model || undefined,
        },
      });
      if (res?.ok) {
        clearBotAvatarCache(bot.id);
        const ts = String(res.avatarUpdatedAt ?? new Date().toISOString());
        setBot((prev) =>
          prev ? { ...prev, hasAvatar: true, avatarUpdatedAt: ts, avatar_updated_at: ts } : prev,
        );
        setTweak('');
        onToast('Custom mascot updated!');
        onUpdated();
      } else {
        setMascotError(String(res?.error || 'PhotoCraft did not produce an avatar image.'));
      }
    } catch (err) {
      setMascotError(parseHostError(err, 'Mascot generation failed'));
    } finally {
      setMascotBusy(false);
    }
  };

  const openFolderInExplorer = async () => {
    try {
      await api.request({
        path: `/bots/${encodeURIComponent(botId)}/open-folder`,
        method: 'POST',
      });
    } catch (err) {
      onToast(parseHostError(err, 'Could not open folder'));
    }
  };

  const uploadFiles = async () => {
    if (uploading) return;
    setUploading(true);
    try {
      const res = await api.uploadFiles(`/bots/${encodeURIComponent(botId)}/files`);
      if (!res.canceled) {
        const count = res.files?.length ?? 0;
        onToast(`Uploaded ${count} file${count === 1 ? '' : 's'} to files/`);
        await loadFiles();
      }
    } catch (err) {
      onToast(parseHostError(err, 'Upload failed'));
    } finally {
      setUploading(false);
    }
  };

  const downloadOrOpenFile = async (entry: BotFileEntry, mode: 'open' | 'save') => {
    try {
      const query = `folder=${encodeURIComponent(entry.folder)}&name=${encodeURIComponent(entry.name)}`;
      const res = await api.downloadFile({
        path: `/bots/${encodeURIComponent(botId)}/files/download?${query}`,
        suggestedName: entry.name,
        mode,
      });
      if (!res.canceled && mode === 'save') {
        onToast(`Saved ${entry.name}`);
      }
    } catch (err) {
      onToast(parseHostError(err, mode === 'open' ? 'Could not open file' : 'Download failed'));
    }
  };

  const deleteWorkspaceFile = async (entry: BotFileEntry) => {
    setDeletingFile(true);
    try {
      const query = `folder=${encodeURIComponent(entry.folder)}&name=${encodeURIComponent(entry.name)}`;
      await api.request({
        path: `/bots/${encodeURIComponent(botId)}/files?${query}`,
        method: 'DELETE',
      });
      onToast(`Deleted ${entry.folder}/${entry.name}`);
      setPendingDeleteFile(null);
      await loadFiles();
    } catch (err) {
      onToast(parseHostError(err, 'Delete failed'));
    } finally {
      setDeletingFile(false);
    }
  };

  const toggleTool = async (entry: string, enable: boolean) => {
    if (isPaymentToolEntry(entry) && !enable) return;
    const next = enable
      ? disabledTools.filter((item) => item !== entry)
      : [...disabledTools, entry];
    if (next.length > 200) {
      onToast('Disabled tool list caps at 200 entries');
      return;
    }
    setToolsBusy(true);
    try {
      await api.request({
        path: `/bots/${encodeURIComponent(botId)}/tools`,
        method: 'PUT',
        body: { disabledTools: next },
      });
      setDisabledTools(next);
      onToast(enable ? 'Enabled for this bot’s new runs' : 'Disabled for this bot’s new runs');
    } catch (err) {
      onToast(parseHostError(err, 'Tool toggle failed'));
    } finally {
      setToolsBusy(false);
    }
  };

  const deleteBotPermanently = async () => {
    if (!bot || primary || deletingBot) return;
    setDeletingBot(true);
    try {
      await api.request({
        path: `/bots/${encodeURIComponent(bot.id)}`,
        method: 'DELETE',
      });
      clearBotAvatarCache(bot.id);
      onToast(`Deleted ${bot.name} and removed its workspace folder`);
      setConfirmDeleteBot(false);
      onDeleted(bot.id);
    } catch (err) {
      setError(parseHostError(err, 'Delete failed'));
      setConfirmDeleteBot(false);
    } finally {
      setDeletingBot(false);
    }
  };

  const filesInInput = files.filter((f) => f.folder === 'files');
  const filesInOutput = files.filter((f) => f.folder === 'outputs');
  const paymentDisabledStored = disabledTools.includes(PAYMENT_TOOL_ENTRY);

  const tabs: Array<{ id: SettingsTab; label: string; hidden?: boolean }> = [
    { id: 'profile', label: 'Profile & Instructions' },
    { id: 'mascot', label: 'Mascot', hidden: primary },
    { id: 'files', label: 'Workspace Files' },
    { id: 'tools', label: 'Tools' },
    { id: 'danger', label: 'Danger Zone', hidden: primary },
  ];

  return (
    <div
      className="modal-overlay"
      role="dialog"
      aria-modal="true"
      aria-label={bot ? `${bot.name} settings` : 'Bot settings'}
      onClick={(event) => {
        if (event.target === event.currentTarget && !deletingBot) onClose();
      }}
    >
      <div className="modal-card bot-settings-card" ref={modalCardRef} tabIndex={-1}>
        <div className="modal-head">
          <div className="bot-settings-title-wrap">
            {bot ? (
              <BotAvatar
                botId={bot.id}
                avatarUpdatedAt={bot.avatarUpdatedAt ?? bot.avatar_updated_at}
                hasAvatar={bot.hasAvatar}
                size={40}
                alt={bot.name}
              />
            ) : null}
            <div>
              <div className="modal-title">{bot ? bot.name : 'Bot settings'}</div>
              <div className="muted modal-sub">
                {bot ? (primary ? 'Primary Bot Buddy · built-in defaults' : bot.workspace_path) : 'Loading…'}
              </div>
            </div>
          </div>
          <button className="icon-btn" aria-label="Close bot settings" onClick={onClose}>
            ×
          </button>
        </div>

        <div className="vault-tabs" role="tablist">
          {tabs
            .filter((t) => !t.hidden)
            .map((t) => (
              <button
                key={t.id}
                role="tab"
                type="button"
                aria-selected={activeTab === t.id}
                className={`vault-tab ${activeTab === t.id ? 'active' : ''} ${t.id === 'danger' ? 'danger-tab' : ''}`}
                onClick={() => setActiveTab(t.id)}
              >
                {t.label}
              </button>
            ))}
        </div>

        {error ? <div className="modal-error">{error}</div> : null}

        <div className="modal-body">
          {loading && !bot ? (
            <div className="muted" style={{ padding: '24px 0' }}>
              Loading bot details…
            </div>
          ) : null}

          {/* ---------- Tab: Profile & Instructions ---------- */}
          {bot && activeTab === 'profile' ? (
            <div className="wizard-pane">
              <div className="wizard-two-col">
                <div className="field">
                  <label htmlFor="bs-name">Name</label>
                  <input
                    id="bs-name"
                    className="field-input"
                    value={name}
                    maxLength={60}
                    onChange={(event) => setName(event.target.value)}
                  />
                </div>
                <div className="field">
                  <label htmlFor="bs-tagline">Tagline</label>
                  <input
                    id="bs-tagline"
                    className="field-input"
                    value={tagline}
                    maxLength={120}
                    placeholder={primary ? 'Your all-purpose teammate' : 'Short role description'}
                    onChange={(event) => setTagline(event.target.value)}
                  />
                </div>
              </div>

              <div className="field">
                <label>Model</label>
                <ModelSelect
                  inventory={modelInventory}
                  value={model}
                  onChange={setModel}
                  onOpen={onRefreshModels}
                  allowAutomatic={primary}
                  placeholder={primary ? 'Automatic (global default)' : 'Choose a model…'}
                  className="field-select"
                />
              </div>

              {primary ? (
                <div className="settings-card">
                  <div className="bot-primary-notice">
                    <strong>Bot Buddy keeps its built-in defaults.</strong>
                    <p className="muted" style={{ margin: '6px 0 0' }}>
                      Primary Bot Buddy cannot be deleted and does not use custom <code>personality.md</code> or{' '}
                      <code>purpose.md</code> files. Create a specialized bot from the Bots page for custom
                      instructions and personas.
                    </p>
                  </div>
                </div>
              ) : (
                <>
                  <div className="bot-md-head">
                    <span className="muted" style={{ fontSize: 12 }}>
                      Disk files are the single source of truth — external edits in VS Code or Notepad apply
                      immediately on the next turn.
                    </span>
                    <button
                      type="button"
                      className="btn ghost"
                      disabled={loading || savingProfile}
                      onClick={() => void reloadFromDisk()}
                    >
                      Reload from disk
                    </button>
                  </div>

                  <div className="field">
                    <label htmlFor="bs-personality">personality.md</label>
                    <textarea
                      id="bs-personality"
                      className="field-textarea mono"
                      rows={8}
                      value={personalityMd}
                      onChange={(event) => setPersonalityMd(event.target.value)}
                    />
                  </div>

                  <div className="field">
                    <label htmlFor="bs-purpose">purpose.md</label>
                    <textarea
                      id="bs-purpose"
                      className="field-textarea mono"
                      rows={8}
                      value={purposeMd}
                      onChange={(event) => setPurposeMd(event.target.value)}
                    />
                  </div>
                </>
              )}

              <div className="row" style={{ justifyContent: 'flex-end', marginBottom: 0 }}>
                <button
                  type="button"
                  className="btn primary"
                  disabled={savingProfile || !name.trim() || (!primary && !model.trim())}
                  onClick={() => void saveProfile()}
                >
                  {savingProfile ? 'Saving…' : 'Save changes'}
                </button>
              </div>
            </div>
          ) : null}

          {/* ---------- Tab: Mascot (specialist only) ---------- */}
          {bot && !primary && activeTab === 'mascot' ? (
            <div className="wizard-pane wizard-mascot-pane">
              <div className="wizard-mascot-stage">
                <BotAvatar
                  botId={bot.id}
                  avatarUpdatedAt={bot.avatarUpdatedAt ?? bot.avatar_updated_at}
                  hasAvatar={bot.hasAvatar}
                  size={152}
                  listening={mascotBusy}
                  alt={bot.name}
                />
                <div className="wizard-mascot-status">
                  {mascotBusy
                    ? 'ArtCraft PhotoCraft is designing your custom mascot…'
                    : bot.hasAvatar
                      ? `${bot.name}’s custom ArtCraft mascot`
                      : 'Using default Bot Buddy mascot'}
                </div>
                {mascotError ? <p className="bad-text" style={{ margin: 0 }}>{mascotError}</p> : null}
                <div className="wizard-tweak-row">
                  <input
                    className="field-input"
                    value={tweak}
                    disabled={mascotBusy}
                    placeholder="Optional tweak prompt (e.g. add headphones, detective hat, warmer colors)…"
                    onChange={(event) => setTweak(event.target.value)}
                  />
                  <button
                    type="button"
                    className="btn primary"
                    disabled={mascotBusy}
                    onClick={() => void regenerateMascot()}
                  >
                    {mascotBusy
                      ? 'Generating…'
                      : bot.hasAvatar
                        ? 'Regenerate with ArtCraft'
                        : 'Generate with ArtCraft'}
                  </button>
                </div>
                <p className="muted" style={{ margin: 0, fontSize: 12 }}>
                  Saves directly to <code>{bot.workspace_path}\avatar.png</code>.
                </p>
              </div>
            </div>
          ) : null}

          {/* ---------- Tab: Workspace Files ---------- */}
          {bot && activeTab === 'files' ? (
            <div className="wizard-pane">
              <div className="files-toolbar">
                <div className="files-path muted" title={workspacePath}>
                  {workspacePath}
                </div>
                <div className="files-toolbar-actions">
                  <button type="button" className="btn ghost" onClick={() => void openFolderInExplorer()}>
                    Open folder in Explorer
                  </button>
                  <button
                    type="button"
                    className="btn primary"
                    disabled={uploading}
                    onClick={() => void uploadFiles()}
                  >
                    {uploading ? 'Uploading…' : 'Upload into files/'}
                  </button>
                  <button
                    type="button"
                    className="btn ghost"
                    disabled={filesLoading}
                    onClick={() => void loadFiles()}
                  >
                    Refresh
                  </button>
                </div>
              </div>

              <div className="settings-card">
                <div className="files-group-head">
                  <h3>files/ <span className="muted">({filesInInput.length})</span></h3>
                  <span className="muted" style={{ fontSize: 11.5 }}>
                    Reference documents you upload for {bot.name}
                  </span>
                </div>
                {filesLoading && files.length === 0 ? (
                  <p className="muted">Loading files…</p>
                ) : filesInInput.length === 0 ? (
                  <p className="muted">No uploaded reference files yet.</p>
                ) : (
                  <div className="memory-list">
                    {filesInInput.map((entry) => (
                      <div key={`files/${entry.name}`} className="memory-item file-row">
                        <span className="file-name">{entry.name}</span>
                        <span className="muted file-meta">
                          {formatBytes(entry.size)} · {formatRelativeTime(entry.mtime)}
                        </span>
                        <span className="vault-actions">
                          <button
                            type="button"
                            className="link-btn"
                            onClick={() => void downloadOrOpenFile(entry, 'open')}
                          >
                            open
                          </button>
                          <button
                            type="button"
                            className="link-btn"
                            onClick={() => void downloadOrOpenFile(entry, 'save')}
                          >
                            download
                          </button>
                          <button
                            type="button"
                            className="link-btn danger"
                            onClick={() => setPendingDeleteFile(entry)}
                          >
                            delete
                          </button>
                        </span>
                      </div>
                    ))}
                  </div>
                )}
              </div>

              <div className="settings-card">
                <div className="files-group-head">
                  <h3>outputs/ <span className="muted">({filesInOutput.length})</span></h3>
                  <span className="muted" style={{ fontSize: 11.5 }}>
                    Deliverables saved by {bot.name}
                  </span>
                </div>
                {filesInOutput.length === 0 ? (
                  <p className="muted">No outputs created yet.</p>
                ) : (
                  <div className="memory-list">
                    {filesInOutput.map((entry) => (
                      <div key={`outputs/${entry.name}`} className="memory-item file-row">
                        <span className="file-name">{entry.name}</span>
                        <span className="muted file-meta">
                          {formatBytes(entry.size)} · {formatRelativeTime(entry.mtime)}
                        </span>
                        <span className="vault-actions">
                          <button
                            type="button"
                            className="link-btn"
                            onClick={() => void downloadOrOpenFile(entry, 'open')}
                          >
                            open
                          </button>
                          <button
                            type="button"
                            className="link-btn"
                            onClick={() => void downloadOrOpenFile(entry, 'save')}
                          >
                            download
                          </button>
                          <button
                            type="button"
                            className="link-btn danger"
                            onClick={() => setPendingDeleteFile(entry)}
                          >
                            delete
                          </button>
                        </span>
                      </div>
                    ))}
                  </div>
                )}
              </div>
            </div>
          ) : null}

          {/* ---------- Tab: Tools ---------- */}
          {bot && activeTab === 'tools' ? (
            <div className="wizard-pane">
              <p className="muted" style={{ marginTop: 0 }}>
                Toggle which MCP servers {bot.name} can use on new runs. Changes take effect immediately on
                the next turn.
              </p>
              <div className="tools-matrix">
                <table>
                  <thead>
                    <tr>
                      <th>Tool / MCP Server</th>
                      <th>Status</th>
                    </tr>
                  </thead>
                  <tbody>
                    <tr className="tools-row-locked">
                      <td>
                        <code>{PAYMENT_TOOL_ENTRY}</code>
                        <span className="badge badge-danger">A5</span>
                      </td>
                      <td>
                        {paymentDisabledStored ? (
                          <button
                            type="button"
                            className="btn ghost"
                            disabled={toolsBusy}
                            onClick={() => void toggleTool(PAYMENT_TOOL_ENTRY, true)}
                          >
                            Re-enable (always carded)
                          </button>
                        ) : (
                          <span className="tools-lock">Always on · carded</span>
                        )}
                      </td>
                    </tr>
                    {mcpServers.map((server) => {
                      const entry = `mcp__${server.name}`;
                      const disabled = disabledTools.includes(entry);
                      return (
                        <tr key={server.name}>
                          <td>
                            <strong>{server.name}</strong>
                            {server.botbuddy ? (
                              <span className="badge badge-cyan" style={{ marginLeft: 6 }}>
                                core
                              </span>
                            ) : null}
                          </td>
                          <td>
                            <button
                              type="button"
                              disabled={toolsBusy}
                              className={`tool-toggle ${disabled ? 'off' : 'on'}`}
                              onClick={() => void toggleTool(entry, disabled)}
                            >
                              {disabled ? 'OFF' : 'ON'}
                            </button>
                          </td>
                        </tr>
                      );
                    })}
                    {mcpServers.length === 0 ? (
                      <tr>
                        <td colSpan={2} className="muted">
                          No MCP servers found.
                        </td>
                      </tr>
                    ) : null}
                  </tbody>
                </table>
              </div>
            </div>
          ) : null}

          {/* ---------- Tab: Danger Zone (specialist only) ---------- */}
          {bot && !primary && activeTab === 'danger' ? (
            <div className="wizard-pane">
              <div className="settings-card danger-zone-card">
                <h3 className="bad-text">Delete {bot.name} permanently</h3>
                <p className="muted">
                  This stops any active run for <strong>{bot.name}</strong>, deletes all of its chats,
                  messages, tasks, routines, and private memory from the database, and permanently removes
                  its workspace folder on this PC (including <code>personality.md</code>,{' '}
                  <code>purpose.md</code>, <code>files/</code>, <code>outputs/</code>, and{' '}
                  <code>avatar.png</code>):
                </p>
                <div className="danger-path">{bot.workspace_path}</div>
                <div className="row" style={{ marginBottom: 0 }}>
                  <button
                    type="button"
                    className="btn danger"
                    disabled={deletingBot}
                    onClick={() => setConfirmDeleteBot(true)}
                  >
                    Delete bot permanently
                  </button>
                </div>
              </div>
            </div>
          ) : null}
        </div>
      </div>

      {confirmDeleteBot && bot ? (
        <ConfirmDialog
          title={`Delete “${bot.name}” permanently?`}
          body={`This will cancel any active run for ${bot.name}, erase all of its chats, tasks, routines, and memory, and permanently delete the PC folder:\n\n${bot.workspace_path}\n\nAll files inside files/ and outputs/ will be gone forever.`}
          confirmLabel="Delete permanently"
          tone="danger"
          busy={deletingBot}
          onConfirm={() => void deleteBotPermanently()}
          onCancel={() => setConfirmDeleteBot(false)}
        />
      ) : null}

      {pendingDeleteFile ? (
        <ConfirmDialog
          title={`Delete ${pendingDeleteFile.folder}/${pendingDeleteFile.name}?`}
          body="This removes the file from disk immediately and cannot be undone."
          confirmLabel="Delete file"
          tone="danger"
          busy={deletingFile}
          onConfirm={() => void deleteWorkspaceFile(pendingDeleteFile)}
          onCancel={() => setPendingDeleteFile(null)}
        />
      ) : null}
    </div>
  );
}
