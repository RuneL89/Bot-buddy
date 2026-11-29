import { cloneElement, memo, useRef, useState } from 'react';
import ReactMarkdown from 'react-markdown';
import remarkGfm from 'remark-gfm';
import rehypeHighlight from 'rehype-highlight';
import { inferWidget, WidgetRenderer, type Widget } from './widgets';

// Markdown chat rendering: GFM (tables, lists, task lists, strikethrough),
// highlighted + collapsible code blocks, and `bb-widget` JSON fences rendered
// as interactive cards. While a reply is still streaming, an unclosed fence
// stays plain text — the card appears exactly when the fence completes.

function childrenText(node: unknown): string {
  if (node == null || typeof node === 'boolean') return '';
  if (typeof node === 'string' || typeof node === 'number') return String(node);
  if (Array.isArray(node)) return node.map(childrenText).join('');
  const element = node as { props?: { children?: unknown } };
  if (element.props) return childrenText(element.props.children);
  return '';
}

function CopyButton({ getText }: { getText: () => string }) {
  const [copied, setCopied] = useState(false);
  return (
    <button
      className="md-copy"
      title="Copy"
      onClick={(event) => {
        event.stopPropagation();
        void navigator.clipboard.writeText(getText()).then(() => {
          setCopied(true);
          setTimeout(() => setCopied(false), 1500);
        });
      }}
    >
      {copied ? '✓' : '⧉'}
    </button>
  );
}

const COLLAPSE_LINES = 12;

function CodeShell({ lang, raw, children }: { lang: string; raw: string; children: React.ReactNode }) {
  const long = raw.split('\n').length > COLLAPSE_LINES;
  const [expanded, setExpanded] = useState(!long);
  return (
    <div className="md-codewrap">
      <div className="md-codebar">
        <span className="md-lang">{lang || 'code'}</span>
        <span className="md-codebar-actions">
          {long ? (
            <button className="md-mini" onClick={() => setExpanded((value) => !value)}>
              {expanded ? 'show less' : 'show more'}
            </button>
          ) : null}
          <CopyButton getText={() => raw} />
        </span>
      </div>
      <pre className={`md-pre ${expanded ? '' : 'collapsed'}`}>{children}</pre>
      {!expanded ? <button className="md-expand" onClick={() => setExpanded(true)}>… show more</button> : null}
    </div>
  );
}

function WidgetBlock({
  raw,
  onSend,
  onToast,
}: {
  raw: string;
  onSend: (text: string) => void;
  onToast: (message: string) => void;
}) {
  let widget: Widget | null = null;
  try {
    widget = inferWidget(JSON.parse(raw));
  } catch {
    /* fall through to plain rendering */
  }
  if (widget) {
    return <WidgetRenderer widget={widget} onSend={onSend} onToast={onToast} />;
  }
  return (
    <div className="md-codewrap">
      <div className="md-codebar">
        <span className="md-lang">widget</span>
        <span className="md-badge-warn">unrecognized</span>
      </div>
      <pre className="md-pre">
        <code className="md-block">{raw}</code>
      </pre>
    </div>
  );
}

export function Markdown({
  content,
  widgets = true,
  onSend,
  onToast,
}: {
  content: string;
  widgets?: boolean;
  onSend?: (text: string) => void;
  onToast?: (message: string) => void;
}) {
  // Latest-callback refs: memo() skips re-renders when only the callbacks' identity
  // changes, so widget actions must always reach the freshest closures.
  const actions = useRef({ onSend, onToast });
  actions.current = { onSend, onToast };
  const send = (text: string) => actions.current.onSend?.(text);
  const toast = (message: string) => actions.current.onToast?.(message);

  return (
    <div className="md">
      <ReactMarkdown
        remarkPlugins={[remarkGfm]}
        rehypePlugins={[rehypeHighlight]}
        components={{
          pre({ children }) {
            const child = (Array.isArray(children) ? children[0] : children) as React.ReactElement<{
              className?: string;
              children?: unknown;
            }> | undefined;
            if (!child?.props) return <pre>{children}</pre>;
            const origClass: string = child.props.className ?? '';
            const lang = /language-([\w+-]+)/.exec(origClass)?.[1] ?? '';
            const raw = childrenText(child.props.children);
            if (widgets && lang === 'bb-widget') {
              return <WidgetBlock raw={raw} onSend={send} onToast={toast} />;
            }
            const marked = cloneElement(child, {
              className: `${origClass} md-block`.trim(),
            });
            return <CodeShell lang={lang} raw={raw}>{marked}</CodeShell>;
          },
          code({ children, className }) {
            if (className?.includes('md-block')) return <code className={className}>{children}</code>;
            return <code className="md-icode">{children}</code>;
          },
          a({ children, href }) {
            return (
              <a href={href} target="_blank" rel="noreferrer">
                {children}
              </a>
            );
          },
          table({ children }) {
            return (
              <div className="md-table-scroll">
                <table>{children}</table>
              </div>
            );
          },
        }}
      >
        {content}
      </ReactMarkdown>
    </div>
  );
}

export const MemoMarkdown = memo(Markdown, (a, b) => a.content === b.content && a.widgets === b.widgets);
