import { useEffect, useRef, useState } from 'react';
import { BotAvatar, Mascot } from './BotAvatar';
import { ModelSelect, preferredDefaultModel } from './ModelSelect';
import { useModalFocusTrap } from './useModalFocusTrap';
import {
  PAYMENT_TOOL_ENTRY,
  isPaymentToolEntry,
  parseHostError,
  type BotSummary,
  type BotWizardProposal,
  type McpServerSummary,
  type ModelInventory,
} from './botTypes';

const api = window.botbuddy;

const STEP_LABELS = ['Pitch & Model', 'Clarifying Qs', 'Review Draft', 'Custom Mascot', 'Confirm'];

export function BotWizard({
  modelInventory,
  docsHome,
  onRefreshModels,
  onClose,
  onCreated,
  onToast,
}: {
  modelInventory: ModelInventory | null;
  docsHome?: string;
  onRefreshModels: () => void;
  onClose: () => void;
  onCreated: (bot: BotSummary) => void;
  onToast: (message: string) => void;
}) {
  const [step, setStep] = useState<1 | 2 | 3 | 4 | 5>(1);

  // Step 1
  const [pitchName, setPitchName] = useState('');
  const [pitch, setPitch] = useState('');
  const [model, setModel] = useState(() => preferredDefaultModel(modelInventory));
  const [customFolder, setCustomFolder] = useState('');

  // Step 2
  const [questions, setQuestions] = useState<string[]>([]);
  const [answers, setAnswers] = useState<string[]>([]);
  const [loadingQuestions, setLoadingQuestions] = useState(false);

  // Step 3
  const [loadingDraft, setLoadingDraft] = useState(false);
  const [draftName, setDraftName] = useState('');
  const [draftSlug, setDraftSlug] = useState('');
  const [draftTagline, setDraftTagline] = useState('');
  const [personalityMd, setPersonalityMd] = useState('');
  const [purposeMd, setPurposeMd] = useState('');
  const [mascotBrief, setMascotBrief] = useState('');
  const [disabledTools, setDisabledTools] = useState<string[]>([]);
  const [mcpServers, setMcpServers] = useState<McpServerSummary[]>([]);

  // Step 4
  const [mascotBusy, setMascotBusy] = useState(false);
  const [mascotError, setMascotError] = useState('');
  const [mascotJobId, setMascotJobId] = useState('');
  const [mascotPreviewUrl, setMascotPreviewUrl] = useState('');
  const [mascotSkipped, setMascotSkipped] = useState(false);
  const [tweakText, setTweakText] = useState('');
  const mascotSeq = useRef(0);
  const modalCardRef = useRef<HTMLDivElement>(null);

  // Step 5 & shared error
  const [creating, setCreating] = useState(false);
  const [stepError, setStepError] = useState('');

  useModalFocusTrap(modalCardRef, { active: true });

  // Auto-select a valid explicit model once inventory loads if none chosen yet.
  useEffect(() => {
    if (!model && modelInventory) {
      const preferred = preferredDefaultModel(modelInventory);
      if (preferred) setModel(preferred);
    }
  }, [model, modelInventory]);

  // Fetch installed MCP servers for Step 3 tool toggles.
  useEffect(() => {
    void api
      .request({ path: '/zcode/mcp' })
      .then((res) => setMcpServers(Array.isArray(res?.servers) ? res.servers : []))
      .catch(() => setMcpServers([]));
  }, []);

  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      if (event.key === 'Escape' && !creating) onClose();
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [creating, onClose]);

  const applyProposal = (proposal: BotWizardProposal) => {
    setDraftName(proposal.name || pitchName.trim() || 'Specialist Bot');
    setDraftSlug(proposal.slug || '');
    setDraftTagline(proposal.tagline || '');
    setPersonalityMd(proposal.personalityMd || '');
    setPurposeMd(proposal.purposeMd || '');
    setMascotBrief(proposal.mascotBrief || '');
    const cleanDisabled = (proposal.recommendedDisabledTools ?? []).filter(
      (entry) => typeof entry === 'string' && entry.trim() && !isPaymentToolEntry(entry),
    );
    setDisabledTools(Array.from(new Set(cleanDisabled)));
  };

  const requestQuestions = async () => {
    if (!pitch.trim() || !model.trim()) return;
    setStepError('');
    setLoadingQuestions(true);
    try {
      const res = await api.request({
        path: '/bots/wizard/questions',
        method: 'POST',
        body: {
          pitch: pitch.trim(),
          name: pitchName.trim() || undefined,
          model: model.trim(),
        },
      });
      const qs = Array.isArray(res?.questions) ? res.questions.map(String).filter(Boolean) : [];
      setQuestions(qs);
      setAnswers(qs.map(() => ''));
      setStep(2);
    } catch (error) {
      setStepError(parseHostError(error, 'Could not generate clarifying questions'));
    } finally {
      setLoadingQuestions(false);
    }
  };

  const requestDraft = async (includeAnswers: boolean) => {
    if (!pitch.trim() || !model.trim()) return;
    setStepError('');
    setLoadingDraft(true);
    try {
      const answerPairs = includeAnswers
        ? questions
            .map((question, idx) => ({ question, answer: (answers[idx] ?? '').trim() }))
            .filter((pair) => pair.answer.length > 0)
        : [];
      const res = await api.request({
        path: '/bots/wizard/draft',
        method: 'POST',
        body: {
          pitch: pitch.trim(),
          name: pitchName.trim() || undefined,
          model: model.trim(),
          answers: answerPairs,
        },
      });
      const proposal = (res?.proposal ?? res) as BotWizardProposal;
      applyProposal(proposal);
      setStep(3);
    } catch (error) {
      setStepError(parseHostError(error, 'Could not draft bot specification'));
    } finally {
      setLoadingDraft(false);
    }
  };

  const generateMascot = async (tweak?: string) => {
    const seq = ++mascotSeq.current;
    setMascotBusy(true);
    setMascotError('');
    setMascotSkipped(false);
    try {
      const res = await api.request({
        path: '/bots/wizard/mascot',
        method: 'POST',
        body: {
          name: draftName.trim(),
          tagline: draftTagline.trim() || undefined,
          personalityMd,
          purposeMd,
          mascotBrief: mascotBrief.trim() || undefined,
          tweak: tweak?.trim() || undefined,
          model: model.trim(),
        },
      });
      if (seq !== mascotSeq.current) return;
      if (res?.ok && res.jobId && res.previewUrl) {
        setMascotJobId(String(res.jobId));
        setMascotPreviewUrl(String(res.previewUrl));
        setTweakText('');
      } else {
        setMascotError(String(res?.error || 'PhotoCraft did not return a mascot image.'));
      }
    } catch (error) {
      if (seq !== mascotSeq.current) return;
      setMascotError(parseHostError(error, 'Mascot generation failed'));
    } finally {
      if (seq === mascotSeq.current) setMascotBusy(false);
    }
  };

  const enterMascotStep = () => {
    if (!draftName.trim()) {
      setStepError('Bot name is required.');
      return;
    }
    setStepError('');
    setStep(4);
    if (!mascotPreviewUrl && !mascotBusy) {
      void generateMascot();
    }
  };

  const skipMascot = () => {
    mascotSeq.current += 1; // ignore any in-flight mascot response
    setMascotBusy(false);
    setMascotJobId('');
    setMascotPreviewUrl('');
    setMascotError('');
    setMascotSkipped(true);
    setStep(5);
  };

  const toggleToolServer = (serverName: string) => {
    const entry = `mcp__${serverName}`;
    setDisabledTools((prev) => {
      if (prev.includes(entry)) return prev.filter((item) => item !== entry);
      if (prev.length >= 200) {
        onToast('Disabled tool list caps at 200 entries');
        return prev;
      }
      return [...prev, entry];
    });
  };

  const createBot = async () => {
    if (creating) return;
    setStepError('');
    setCreating(true);
    try {
      const created = (await api.request({
        path: '/bots',
        method: 'POST',
        body: {
          name: draftName.trim(),
          slug: draftSlug.trim() || undefined,
          tagline: draftTagline.trim() || undefined,
          model: model.trim(),
          workspacePath: customFolder.trim() || undefined,
          personalityMd,
          purposeMd,
          disabledTools: disabledTools.filter((entry) => !isPaymentToolEntry(entry)),
          mascotJobId: mascotJobId || undefined,
        },
      })) as BotSummary;
      onToast(`${created.name} is ready!`);
      onCreated(created);
    } catch (error) {
      setStepError(parseHostError(error, 'Failed to create bot'));
    } finally {
      setCreating(false);
    }
  };

  const folderDisplay = customFolder.trim()
    ? customFolder.trim()
    : `${docsHome ?? 'Documents\\Bot Buddy'}\\Bots\\${draftSlug.trim() || '<auto-slug>'}`;

  return (
    <div
      className="modal-overlay"
      role="dialog"
      aria-modal="true"
      aria-label="Create a new specialized bot"
      onClick={(event) => {
        if (event.target === event.currentTarget && !creating) onClose();
      }}
    >
      <div className="modal-card wizard-card" ref={modalCardRef} tabIndex={-1}>
        <div className="modal-head">
          <div>
            <div className="modal-title">New specialized bot</div>
            <div className="muted modal-sub">Step {step} of 5 · {STEP_LABELS[step - 1]}</div>
          </div>
          <button
            className="icon-btn"
            aria-label="Close wizard"
            disabled={creating}
            onClick={onClose}
          >
            ×
          </button>
        </div>

        <div className="wizard-steps" aria-label="Wizard progress">
          {STEP_LABELS.map((label, idx) => {
            const num = idx + 1;
            const state = num < step ? 'done' : num === step ? 'active' : '';
            return (
              <div key={label} className={`wizard-step ${state}`}>
                <span className="wizard-step-num">{num < step ? '✓' : num}</span>
                <span className="wizard-step-label">{label}</span>
              </div>
            );
          })}
        </div>

        {stepError ? <div className="modal-error">{stepError}</div> : null}

        <div className="modal-body">
          {/* ---------- Step 1: Pitch & Model ---------- */}
          {step === 1 ? (
            <div className="wizard-pane">
              <div className="field">
                <label htmlFor="wiz-name">Bot name <span className="muted">(optional — AI can propose one)</span></label>
                <input
                  id="wiz-name"
                  className="field-input"
                  value={pitchName}
                  maxLength={60}
                  placeholder="e.g. Atlas, Coach Kai, Ledger…"
                  onChange={(event) => setPitchName(event.target.value)}
                />
              </div>

              <div className="field">
                <label htmlFor="wiz-pitch">What should this bot do, and how should it act?</label>
                <textarea
                  id="wiz-pitch"
                  className="field-textarea"
                  rows={5}
                  value={pitch}
                  placeholder="Describe its mission, workflows, tone, and what kind of files or deliverables it should produce…"
                  onChange={(event) => setPitch(event.target.value)}
                />
              </div>

              <div className="field">
                <label>Model <span className="badge badge-coral">Required</span></label>
                <ModelSelect
                  inventory={modelInventory}
                  value={model}
                  onChange={setModel}
                  onOpen={onRefreshModels}
                  allowAutomatic={false}
                  placeholder="Select a model for this bot…"
                  className="field-select"
                />
                <span className="muted field-hint">
                  Each specialist uses an explicit model from your ZCode providers (editable later).
                </span>
              </div>

              <div className="field">
                <label>Workspace folder <span className="muted">(optional custom PC path)</span></label>
                <div className="row" style={{ margin: 0 }}>
                  <input
                    className="field-input"
                    value={customFolder}
                    placeholder={`${docsHome ?? 'Documents\\Bot Buddy'}\\Bots\\<slug>`}
                    onChange={(event) => setCustomFolder(event.target.value)}
                  />
                  <button
                    className="btn ghost"
                    type="button"
                    onClick={async () => {
                      const picked = await api.pickFolder();
                      if (picked) setCustomFolder(picked);
                    }}
                  >
                    Browse…
                  </button>
                  {customFolder ? (
                    <button className="btn ghost" type="button" onClick={() => setCustomFolder('')}>
                      Reset
                    </button>
                  ) : null}
                </div>
                <span className="muted field-hint">
                  Stores personality.md, purpose.md, files/, outputs/, and avatar.png locally.
                </span>
              </div>
            </div>
          ) : null}

          {/* ---------- Step 2: Clarifying Questions ---------- */}
          {step === 2 ? (
            <div className="wizard-pane">
              <p className="muted" style={{ marginTop: 0 }}>
                Answer any of these to sharpen the draft, or skip straight to AI drafting.
              </p>
              {questions.length === 0 ? (
                <div className="empty-card">
                  <div className="muted">No extra questions needed — ready to draft!</div>
                </div>
              ) : (
                <div className="wizard-qs">
                  {questions.map((q, idx) => (
                    <div key={idx} className="field">
                      <label htmlFor={`wiz-q-${idx}`}>
                        {idx + 1}. {q}
                      </label>
                      <input
                        id={`wiz-q-${idx}`}
                        className="field-input"
                        value={answers[idx] ?? ''}
                        placeholder="Your answer (optional)…"
                        onChange={(event) => {
                          const val = event.target.value;
                          setAnswers((prev) => prev.map((a, i) => (i === idx ? val : a)));
                        }}
                      />
                    </div>
                  ))}
                </div>
              )}
            </div>
          ) : null}

          {/* ---------- Step 3: Review & Edit Draft ---------- */}
          {step === 3 ? (
            <div className="wizard-pane">
              <div className="wizard-two-col">
                <div className="field">
                  <label htmlFor="wiz-draft-name">Name</label>
                  <input
                    id="wiz-draft-name"
                    className="field-input"
                    value={draftName}
                    maxLength={60}
                    onChange={(event) => setDraftName(event.target.value)}
                  />
                </div>
                <div className="field">
                  <label htmlFor="wiz-draft-slug">Folder slug</label>
                  <input
                    id="wiz-draft-slug"
                    className="field-input"
                    value={draftSlug}
                    maxLength={40}
                    placeholder="auto-generated"
                    onChange={(event) => setDraftSlug(event.target.value)}
                  />
                </div>
              </div>

              <div className="field">
                <label htmlFor="wiz-draft-tagline">Tagline <span className="muted">(1-line card summary)</span></label>
                <input
                  id="wiz-draft-tagline"
                  className="field-input"
                  value={draftTagline}
                  maxLength={120}
                  onChange={(event) => setDraftTagline(event.target.value)}
                />
              </div>

              <div className="wizard-two-col">
                <div className="field">
                  <label htmlFor="wiz-personality">personality.md</label>
                  <textarea
                    id="wiz-personality"
                    className="field-textarea mono"
                    rows={9}
                    value={personalityMd}
                    onChange={(event) => setPersonalityMd(event.target.value)}
                  />
                </div>
                <div className="field">
                  <label htmlFor="wiz-purpose">purpose.md</label>
                  <textarea
                    id="wiz-purpose"
                    className="field-textarea mono"
                    rows={9}
                    value={purposeMd}
                    onChange={(event) => setPurposeMd(event.target.value)}
                  />
                </div>
              </div>

              <div className="field">
                <label htmlFor="wiz-mascot-brief">
                  Mascot art direction <span className="muted">(sent to ArtCraft PhotoCraft on the next step)</span>
                </label>
                <input
                  id="wiz-mascot-brief"
                  className="field-input"
                  value={mascotBrief}
                  placeholder="e.g. miniature camera around neck, aviator sunglasses, travel stickers"
                  onChange={(event) => setMascotBrief(event.target.value)}
                />
              </div>

              <div className="field">
                <label>Recommended MCP tools</label>
                <span className="muted field-hint">
                  Turn off servers this specialist doesn't need. Payments stay carded by policy.
                </span>
                <div className="tools-matrix">
                  <table>
                    <thead>
                      <tr>
                        <th>Tool / MCP Server</th>
                        <th>Access</th>
                      </tr>
                    </thead>
                    <tbody>
                      <tr className="tools-row-locked">
                        <td>
                          <code>{PAYMENT_TOOL_ENTRY}</code>
                          <span className="badge badge-danger">A5</span>
                        </td>
                        <td>
                          <span className="tools-lock">Always on · carded</span>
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
                                <span className="badge badge-cyan" style={{ marginLeft: 6 }}>core</span>
                              ) : null}
                            </td>
                            <td>
                              <button
                                type="button"
                                className={`tool-toggle ${disabled ? 'off' : 'on'}`}
                                onClick={() => toggleToolServer(server.name)}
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
                            No optional MCP servers discovered.
                          </td>
                        </tr>
                      ) : null}
                    </tbody>
                  </table>
                </div>
              </div>
            </div>
          ) : null}

          {/* ---------- Step 4: Custom ArtCraft Mascot ---------- */}
          {step === 4 ? (
            <div className="wizard-pane wizard-mascot-pane">
              {mascotBusy ? (
                <div className="wizard-mascot-stage">
                  <Mascot size={96} listening />
                  <div className="wizard-mascot-status">
                    ArtCraft PhotoCraft is designing your custom mascot…
                  </div>
                  <p className="muted" style={{ maxWidth: 440, margin: 0 }}>
                    Drawing custom accessories onto the Bot Buddy base mascot. This can take up to a minute —
                    you can wait here or skip and regenerate anytime from bot settings.
                  </p>
                </div>
              ) : mascotPreviewUrl ? (
                <div className="wizard-mascot-stage">
                  <BotAvatar previewUrl={mascotPreviewUrl} size={160} alt={`${draftName} mascot preview`} />
                  <div className="wizard-mascot-status">Meet {draftName}’s custom mascot</div>
                  <div className="wizard-tweak-row">
                    <input
                      className="field-input"
                      value={tweakText}
                      placeholder="Request tweaks (e.g. bigger glasses, add a tiny notebook, warmer hat)…"
                      onChange={(event) => setTweakText(event.target.value)}
                      onKeyDown={(event) => {
                        if (event.key === 'Enter' && tweakText.trim()) {
                          void generateMascot(tweakText);
                        }
                      }}
                    />
                    <button
                      className="btn ghost"
                      type="button"
                      disabled={!tweakText.trim()}
                      onClick={() => void generateMascot(tweakText)}
                    >
                      Apply tweak
                    </button>
                    <button
                      className="btn ghost"
                      type="button"
                      onClick={() => void generateMascot()}
                    >
                      Regenerate
                    </button>
                  </div>
                </div>
              ) : (
                <div className="wizard-mascot-stage">
                  <Mascot size={92} />
                  <div className="wizard-mascot-status">
                    {mascotError
                      ? 'Mascot generation hit a snag'
                      : mascotSkipped
                        ? 'Using the default Bot Buddy mascot'
                        : 'Ready to design your custom mascot'}
                  </div>
                  {mascotError ? <p className="bad-text" style={{ margin: 0 }}>{mascotError}</p> : null}
                  <div className="row wrap" style={{ justifyContent: 'center' }}>
                    <button className="btn primary" type="button" onClick={() => void generateMascot()}>
                      {mascotError ? 'Retry with ArtCraft' : 'Generate with ArtCraft'}
                    </button>
                    <button className="btn ghost" type="button" onClick={skipMascot}>
                      Continue without mascot
                    </button>
                  </div>
                </div>
              )}
            </div>
          ) : null}

          {/* ---------- Step 5: Confirm & Create ---------- */}
          {step === 5 ? (
            <div className="wizard-pane">
              <div className="wizard-summary-head">
                <BotAvatar previewUrl={mascotPreviewUrl || null} size={80} alt={draftName} />
                <div>
                  <div className="wizard-summary-name">{draftName}</div>
                  <div className="muted">{draftTagline || 'Specialized assistant'}</div>
                  {!mascotPreviewUrl ? (
                    <div className="muted" style={{ fontSize: 11.5, marginTop: 4 }}>
                      Using default mascot — you can generate a custom ArtCraft mascot later in Settings.
                    </div>
                  ) : null}
                </div>
              </div>

              <div className="settings-card">
                <div className="kv">
                  <span>Model</span>
                  <span>{model}</span>
                </div>
                <div className="kv">
                  <span>Workspace folder</span>
                  <span>{folderDisplay}</span>
                </div>
                <div className="kv">
                  <span>Disabled MCP servers</span>
                  <span>
                    {disabledTools.length === 0
                      ? 'None (all installed servers enabled)'
                      : `${disabledTools.length} (${disabledTools.map((t) => t.replace(/^mcp__/, '')).join(', ')})`}
                  </span>
                </div>
                <div className="kv">
                  <span>Files created</span>
                  <span>personality.md, purpose.md, AGENTS.md, files/, outputs/{mascotJobId ? ', avatar.png' : ''}</span>
                </div>
              </div>
            </div>
          ) : null}
        </div>

        <div className="modal-foot">
          {step === 1 ? (
            <>
              <button className="btn ghost" type="button" onClick={onClose}>
                Cancel
              </button>
              <div className="modal-foot-right">
                <button
                  className="btn ghost"
                  type="button"
                  disabled={!pitch.trim() || !model.trim() || loadingQuestions || loadingDraft}
                  onClick={() => void requestDraft(false)}
                >
                  {loadingDraft ? 'Drafting…' : 'Skip Qs & draft now'}
                </button>
                <button
                  className="btn primary"
                  type="button"
                  disabled={!pitch.trim() || !model.trim() || loadingQuestions || loadingDraft}
                  onClick={() => void requestQuestions()}
                >
                  {loadingQuestions ? 'Thinking of questions…' : 'Next: Clarifying Qs'}
                </button>
              </div>
            </>
          ) : null}

          {step === 2 ? (
            <>
              <button
                className="btn ghost"
                type="button"
                disabled={loadingDraft}
                onClick={() => {
                  setStepError('');
                  setStep(1);
                }}
              >
                ← Back
              </button>
              <div className="modal-foot-right">
                <button
                  className="btn ghost"
                  type="button"
                  disabled={loadingDraft}
                  onClick={() => void requestDraft(false)}
                >
                  Skip &amp; draft now
                </button>
                <button
                  className="btn primary"
                  type="button"
                  disabled={loadingDraft}
                  onClick={() => void requestDraft(true)}
                >
                  {loadingDraft ? 'Drafting with AI…' : 'Draft with AI'}
                </button>
              </div>
            </>
          ) : null}

          {step === 3 ? (
            <>
              <button
                className="btn ghost"
                type="button"
                disabled={loadingDraft}
                onClick={() => {
                  setStepError('');
                  setStep(questions.length ? 2 : 1);
                }}
              >
                ← Back
              </button>
              <div className="modal-foot-right">
                <button
                  className="btn ghost"
                  type="button"
                  disabled={loadingDraft}
                  onClick={() => void requestDraft(answers.some((a) => a.trim().length > 0))}
                >
                  {loadingDraft ? 'Regenerating…' : 'Regenerate draft'}
                </button>
                <button
                  className="btn primary"
                  type="button"
                  disabled={loadingDraft || !draftName.trim()}
                  onClick={enterMascotStep}
                >
                  Next: Custom Mascot
                </button>
              </div>
            </>
          ) : null}

          {step === 4 ? (
            <>
              <button
                className="btn ghost"
                type="button"
                onClick={() => {
                  mascotSeq.current += 1;
                  setMascotBusy(false);
                  setStep(3);
                }}
              >
                ← Back
              </button>
              <div className="modal-foot-right">
                {mascotPreviewUrl ? (
                  <>
                    <button className="btn ghost" type="button" onClick={skipMascot}>
                      Skip &amp; use default mascot (regenerate later)
                    </button>
                    <button
                      className="btn primary"
                      type="button"
                      disabled={mascotBusy}
                      onClick={() => setStep(5)}
                    >
                      Approve &amp; continue
                    </button>
                  </>
                ) : mascotBusy ? (
                  <button className="btn ghost" type="button" onClick={skipMascot}>
                    Skip &amp; use default mascot (regenerate later)
                  </button>
                ) : (
                  <button className="btn primary" type="button" onClick={skipMascot}>
                    Continue without mascot
                  </button>
                )}
              </div>
            </>
          ) : null}

          {step === 5 ? (
            <>
              <button
                className="btn ghost"
                type="button"
                disabled={creating}
                onClick={() => setStep(4)}
              >
                ← Back
              </button>
              <div className="modal-foot-right">
                <button
                  className="btn primary"
                  type="button"
                  disabled={creating || !draftName.trim() || !model.trim()}
                  onClick={() => void createBot()}
                >
                  {creating ? 'Creating bot…' : 'Create bot'}
                </button>
              </div>
            </>
          ) : null}
        </div>
      </div>
    </div>
  );
}
