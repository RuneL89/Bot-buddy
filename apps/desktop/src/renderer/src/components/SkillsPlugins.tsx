import { useCallback, useEffect, useState } from 'react';
import { ConfirmDialog } from './ConfirmDialog';

const api = window.botbuddy;

/**
 * Settings ▸ Skills & plugins review (docs/VAULT_PLAN.md §7.3, V-08) — desktop-only
 * (D-V13): MCP servers, installed plugins (with the routed enable toggle + marketplace
 * browse/install) and skills CRUD, plus the per-bot tool toggles matrix. A toggle writes
 * `PUT /bots/:id/tools`; the runner passes the list through `--disallowed-tools` on every
 * spawn of that bot (HW-13). A5/payment tools render as never-disableable.
 */

interface BotRow {
  id: string;
  slug: string;
  name: string;
}

/** The one payment execution tool today (servers/browser, classifier A5: /pay|…/). */
const PAYMENT_TOOL_ENTRY = 'mcp__botbuddy-browser__pay_with_saved_card';

/** A5 family — applies to full tool entries (mcp__server__tool) only, never prefixes. */
function isPaymentEntry(entry: string): boolean {
  const parts = entry.split('__');
  if (parts.length < 3) return false;
  return /(pay|purchase|place_order|checkout|submit_payment)/.test(parts[parts.length - 1]);
}

export function SkillsPlugins({ onToast }: { onToast: (message: string) => void }) {
  // MCP servers + plugins + marketplaces (existing /zcode/* routes)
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
  const [removeServer, setRemoveServer] = useState('');
  // Skills (existing /skills routes)
  const [skills, setSkills] = useState<any[]>([]);
  const [skillName, setSkillName] = useState('');
  const [skillDesc, setSkillDesc] = useState('');
  const [skillBody, setSkillBody] = useState('');
  const [removeSkillId, setRemoveSkillId] = useState('');
  // Per-bot tools matrix (contract §4.3)
  const [bots, setBots] = useState<BotRow[]>([]);
  const [disabledByBot, setDisabledByBot] = useState<Record<string, string[] | null>>({});
  const [toolsBusy, setToolsBusy] = useState<Record<string, boolean>>({});
  const [toolsError, setToolsError] = useState('');

  const loadExtensions = useCallback(async () => {
    try {
      const mcp = await api.request({ path: '/zcode/mcp' });
      setMcpServers(mcp?.servers ?? []);
      const plugins = await api.request({ path: '/zcode/plugins' });
      setInstalledPlugins(plugins?.installed ?? []);
      setMarketplaces(plugins?.marketplaces ?? []);
    } catch {
      /* host not ready */
    }
  }, []);

  const loadSkills = useCallback(async () => {
    try {
      const list = await api.request({ path: '/skills' });
      setSkills(Array.isArray(list) ? list : []);
    } catch {
      /* host not ready */
    }
  }, []);

  const loadToolsMatrix = useCallback(async () => {
    try {
      const list = (await api.request({ path: '/bots' })) ?? [];
      setBots(list);
      const map: Record<string, string[] | null> = {};
      for (const bot of list) {
        try {
          const result = await api.request({ path: `/bots/${bot.id}/tools` });
          map[bot.id] = Array.isArray(result?.disabledTools) ? result.disabledTools : [];
        } catch {
          map[bot.id] = null; // route not answered — render honest "unavailable", not all-on
        }
      }
      setDisabledByBot(map);
      setToolsError('');
    } catch (error) {
      setToolsError(String((error as Error).message ?? error).slice(0, 120));
    }
  }, []);

  useEffect(() => {
    void loadExtensions();
    void loadSkills();
    void loadToolsMatrix();
  }, [loadExtensions, loadSkills, loadToolsMatrix]);

  const openMarketplace = async (id: string) => {
    setSelectedMarketplace(id);
    setAvailablePlugins([]);
    if (!id) return;
    try {
      const result = await api.request({
        path: `/zcode/plugins/available?marketplace=${encodeURIComponent(id)}`,
      });
      setAvailablePlugins(result?.plugins ?? []);
    } catch (error) {
      onToast(String(error).slice(0, 120));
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
      await loadExtensions();
      onToast(`MCP server "${mcpName.trim()}" added — new chats can use it`);
    } catch (error) {
      onToast(String(error).slice(0, 160));
    } finally {
      setZcodeBusy(false);
    }
  };

  const removeMcpServerForm = async (name: string) => {
    setZcodeBusy(true);
    try {
      await api.request({ path: `/zcode/mcp/${encodeURIComponent(name)}`, method: 'DELETE' });
      await loadExtensions();
      onToast(`MCP server "${name}" removed`);
    } catch (error) {
      onToast(String(error).slice(0, 160));
    } finally {
      setZcodeBusy(false);
      setRemoveServer('');
    }
  };

  const addMarketplaceForm = async () => {
    if (!marketplaceSource.trim()) return;
    setZcodeBusy(true);
    try {
      await api.request({
        path: '/zcode/plugins/marketplace',
        method: 'POST',
        body: { source: marketplaceSource.trim() },
      });
      setMarketplaceSource('');
      await loadExtensions();
      onToast('Marketplace added');
    } catch (error) {
      onToast(String(error).slice(0, 160));
    } finally {
      setZcodeBusy(false);
    }
  };

  const installPluginForm = async (ref: string) => {
    setZcodeBusy(true);
    try {
      await api.request({ path: '/zcode/plugins/install', method: 'POST', body: { ref } });
      await loadExtensions();
      await openMarketplace(selectedMarketplace);
      onToast(`Installed ${ref} — new chats can use it`);
    } catch (error) {
      onToast(String(error).slice(0, 160));
    } finally {
      setZcodeBusy(false);
    }
  };

  const togglePlugin = async (id: string, enabled: boolean) => {
    await api.request({ path: '/zcode/plugins/toggle', method: 'POST', body: { id, enabled } });
    await loadExtensions();
  };

  const addSkill = async () => {
    if (!skillName.trim() || !skillBody.trim()) {
      onToast('Skill needs a name and content');
      return;
    }
    setZcodeBusy(true);
    try {
      await api.request({
        path: '/skills',
        method: 'POST',
        body: { name: skillName.trim(), description: skillDesc.trim(), content: skillBody.trim() },
      });
      setSkillName('');
      setSkillDesc('');
      setSkillBody('');
      await loadSkills();
      onToast('Skill saved');
    } catch (error) {
      onToast(String(error).slice(0, 160));
    } finally {
      setZcodeBusy(false);
    }
  };

  const removeSkillForm = async (id: string) => {
    setZcodeBusy(true);
    try {
      await api.request({ path: `/skills/${id}`, method: 'DELETE' });
      await loadSkills();
      onToast('Skill removed');
    } catch (error) {
      onToast(`Skill remove failed: ${String(error).slice(0, 120)}`);
    } finally {
      setZcodeBusy(false);
      setRemoveSkillId('');
    }
  };

  /** One matrix toggle = replace that bot's whole disabled list (PUT is a full-list write). */
  const setBotTool = async (botId: string, entry: string, enable: boolean) => {
    const current = disabledByBot[botId] ?? [];
    const next = enable ? current.filter((item) => item !== entry) : [...current, entry];
    if (next.length > 200) {
      onToast('The disabled list caps at 200 entries');
      return;
    }
    setToolsBusy((prev) => ({ ...prev, [botId]: true }));
    try {
      await api.request({ path: `/bots/${botId}/tools`, method: 'PUT', body: { disabledTools: next } });
      setDisabledByBot((prev) => ({ ...prev, [botId]: next }));
      onToast(enable ? 'Enabled for that bot’s new runs' : 'Disabled for that bot’s new runs');
    } catch (error) {
      onToast(`Tool toggle failed: ${String((error as Error).message ?? error).slice(0, 120)}`);
    } finally {
      setToolsBusy((prev) => ({ ...prev, [botId]: false }));
    }
  };

  const isDisabled = (botId: string, entry: string): boolean | null => {
    const list = disabledByBot[botId];
    if (list == null) return null; // per-bot route unavailable
    return list.includes(entry);
  };

  const serverEntry = (name: string) => `mcp__${name}`;

  return (
    <div className="skills-plugins">
      {/* ---- MCP servers ---- */}
      <div className="sub-title">MCP servers</div>
      <div className="memory-list">
        {mcpServers.map((server) => (
          <div key={server.name} className="memory-item">
            <Badge tone={server.botbuddy ? 'cyan' : 'neutral'}>{server.botbuddy ? 'core' : 'mcp'}</Badge>
            <span className="mcp-name">
              <strong>{server.name}</strong>
              <span className="mcp-cmd">
                {server.command} {server.args.join(' ')}
              </span>
              {server.envKeys.length ? <span className="mcp-cmd">env: {server.envKeys.join(', ')}</span> : null}
            </span>
            <button
              className="link-btn danger"
              disabled={zcodeBusy || server.botbuddy}
              title={server.botbuddy ? 'Core Bot Buddy servers cannot be removed' : 'Remove server'}
              onClick={() => setRemoveServer(server.name)}
            >
              remove
            </button>
          </div>
        ))}
        {mcpServers.length === 0 ? <div className="muted">No MCP servers listed yet.</div> : null}
      </div>
      <div className="row wrap">
        <input value={mcpName} placeholder="name (e.g. my-server)" onChange={(event) => setMcpName(event.target.value)} />
        <input
          value={mcpCommand}
          placeholder="command (e.g. node)"
          onChange={(event) => setMcpCommand(event.target.value)}
        />
        <input
          value={mcpArgs}
          placeholder="args (space separated)"
          onChange={(event) => setMcpArgs(event.target.value)}
        />
        <button className="btn primary" disabled={zcodeBusy} onClick={() => void addMcpServerForm()}>
          Add MCP server
        </button>
      </div>

      {/* ---- installed plugins ---- */}
      <div className="sub-title">Installed plugins</div>
      <div className="memory-list">
        {installedPlugins.map((plugin) => (
          <div key={plugin.id} className="memory-item">
            <Badge tone={plugin.enabled ? 'cyan' : 'neutral'}>{plugin.enabled ? 'on' : 'off'}</Badge>
            <span>
              <strong>{plugin.name}</strong> v{plugin.version} <span className="muted">· {plugin.marketplace}</span>
            </span>
            <button
              className="link-btn"
              disabled={zcodeBusy}
              onClick={() => void togglePlugin(plugin.id, !plugin.enabled)}
            >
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
              <Badge tone={plugin.installed ? 'cyan' : 'neutral'}>
                {plugin.installed ? 'installed' : 'available'}
              </Badge>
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

      {/* ---- skills ---- */}
      <div className="sub-title">Skills</div>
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
      <button className="btn primary" disabled={zcodeBusy} onClick={() => void addSkill()}>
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
            <button className="link-btn danger" disabled={zcodeBusy} onClick={() => setRemoveSkillId(skill.id)}>
              remove
            </button>
          </div>
        ))}
        {skills.length === 0 ? <div className="muted">No skills saved yet.</div> : null}
      </div>

      {/* ---- per-bot tools matrix ---- */}
      <div className="sub-title">Per-bot tool toggles</div>
      <p className="muted">
        Off = the tool is passed to that bot's runs as <code>--disallowed-tools</code>, so Buddy cannot call it.
        Payment tools (A5) are always carded and never disableable. Desktop-only: the phone cannot change this.
      </p>
      {toolsError ? <p className="bad-text">Tools route unavailable: {toolsError}</p> : null}
      <div className="tools-matrix">
        <table>
          <thead>
            <tr>
              <th>Tool / server</th>
              <th className="tools-desc">What it covers</th>
              {bots.map((bot) => (
                <th key={bot.id}>{bot.name}</th>
              ))}
            </tr>
          </thead>
          <tbody>
            <tr className="tools-row-locked">
              <td>
                <strong>pay_with_saved_card</strong> <Badge tone="danger">payment · A5</Badge>
              </td>
              <td className="tools-desc">Executes a saved-card payment — always behind an approval card + one-time token.</td>
              {bots.map((bot) => {
                const state = isDisabled(bot.id, PAYMENT_TOOL_ENTRY);
                if (state == null) return <td key={bot.id} className="muted">unavailable</td>;
                if (state) {
                  // Honest render: if the stored list ever contains it, say so and allow re-enabling.
                  return (
                    <td key={bot.id}>
                      <button
                        className="btn danger"
                        disabled={toolsBusy[bot.id]}
                        onClick={() => void setBotTool(bot.id, PAYMENT_TOOL_ENTRY, true)}
                      >
                        re-enable (was disabled)
                      </button>
                    </td>
                  );
                }
                return (
                  <td key={bot.id}>
                    <span className="tools-lock" title="Payment tools are never disableable — every payment stays carded">
                      ⬤ always on · carded
                    </span>
                  </td>
                );
              })}
            </tr>
            {mcpServers.map((server) => {
              const entry = serverEntry(server.name);
              return (
                <tr key={server.name}>
                  <td>
                    <strong>{server.name}</strong>
                    {server.botbuddy ? <Badge tone="cyan">core</Badge> : null}
                  </td>
                  <td className="tools-desc">
                    {server.botbuddy ? 'Bot Buddy core server — all of its tools' : `External server · ${server.command}`}
                  </td>
                  {bots.map((bot) => {
                    const state = isDisabled(bot.id, entry);
                    if (state == null) return <td key={bot.id} className="muted">unavailable</td>;
                    return (
                      <td key={bot.id}>
                        <button
                          className={`tool-toggle ${state ? 'off' : 'on'}`}
                          disabled={toolsBusy[bot.id]}
                          aria-pressed={state}
                          title={state ? 'Enable for new runs of this bot' : 'Disable for new runs of this bot'}
                          onClick={() => void setBotTool(bot.id, entry, state)}
                        >
                          {state ? 'off' : 'on'}
                        </button>
                      </td>
                    );
                  })}
                </tr>
              );
            })}
          </tbody>
        </table>
        {bots.length === 0 && !toolsError ? <div className="muted">No bots found.</div> : null}
      </div>
      <div className="memory-list">
        {bots.map((bot) => {
          const list = disabledByBot[bot.id];
          const extra = (list ?? []).filter(
            (entry) => entry !== PAYMENT_TOOL_ENTRY && !mcpServers.some((server) => serverEntry(server.name) === entry),
          );
          const paymentDisabled = (list ?? []).some((entry) => isPaymentEntry(entry));
          return (
            <div key={bot.id} className="memory-item">
              <Badge tone={list == null ? 'warn' : 'neutral'}>effective</Badge>
              <span>
                <strong>{bot.name}</strong>:{' '}
                {list == null
                  ? 'tools route unavailable'
                  : list.length === 0
                    ? 'nothing disabled'
                    : `disabled (${list.length}): ${(list as string[]).join(', ')}`}
                {extra.length ? <span className="muted"> · incl. non-server entries</span> : null}
                {paymentDisabled ? (
                  <span className="bad-text"> · a payment tool is disabled — re-enable it to keep payments carded</span>
                ) : null}
              </span>
            </div>
          );
        })}
      </div>

      {removeServer ? (
        <ConfirmDialog
          title={`Remove MCP server "${removeServer}"?`}
          body="New chats will no longer load this server's tools. Core Bot Buddy servers cannot be removed."
          confirmLabel="Remove server"
          tone="danger"
          busy={zcodeBusy}
          onConfirm={() => void removeMcpServerForm(removeServer)}
          onCancel={() => setRemoveServer('')}
        />
      ) : null}
      {removeSkillId ? (
        <ConfirmDialog
          title="Delete this skill?"
          body={`“${skills.find((skill) => skill.id === removeSkillId)?.name ?? 'Skill'}” will be removed from future sessions.`}
          confirmLabel="Delete skill"
          tone="danger"
          busy={zcodeBusy}
          onConfirm={() => void removeSkillForm(removeSkillId)}
          onCancel={() => setRemoveSkillId('')}
        />
      ) : null}
    </div>
  );
}

function Badge({ children, tone = 'neutral' }: { children: React.ReactNode; tone?: string }) {
  return <span className={`badge badge-${tone}`}>{children}</span>;
}
