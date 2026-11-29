import { useRef, useState } from 'react';
import { api } from '../api';

// Chat UI widgets. Buddy emits a fenced block with language `bb-widget` containing
// one JSON object; Markdown.tsx hands the parsed object here. Actions interrupt a
// running Buddy on purpose (owner's choice): widget buttons take priority.

export type ProductItem = {
  title: string;
  price?: string;
  tag?: string;
  shop?: string;
  url?: string;
  image?: string;
  about?: string;
  details?: Record<string, string>;
};

export type PlaceItem = {
  label: string;
  address?: string;
  notes?: string;
  mapsUrl?: string;
  addressFields?: {
    label?: string;
    street?: string;
    number?: string;
    postalCode?: string;
    city?: string;
    country?: string;
  };
};

export type Widget =
  | { type: 'products'; items: ProductItem[] }
  | { type: 'places'; prompt?: string; items: PlaceItem[] }
  | { type: 'choice'; prompt?: string; options: string[] }
  | { type: 'image'; url: string; caption?: string }
  | { type: 'link'; url: string; title?: string; description?: string; image?: string }
  | { type: 'order-status'; title?: string; steps: { label: string; state?: 'done' | 'active' | 'todo' }[]; note?: string }
  | { type: 'chips'; items: string[] };

export const WIDGET_TYPES = new Set(['products', 'places', 'choice', 'image', 'link', 'order-status', 'chips']);

// Models sometimes omit "type" — infer it from the shape instead of rejecting the widget.
export function inferWidget(parsed: unknown): Widget | null {
  if (!parsed || typeof parsed !== 'object') return null;
  const w = parsed as Record<string, unknown>;
  const declared = typeof w.type === 'string' ? (w.type as Widget['type']) : null;
  const known = declared && WIDGET_TYPES.has(declared) ? declared : null;
  const type =
    known ??
    (Array.isArray(w.steps)
      ? 'order-status'
      : Array.isArray(w.options)
        ? 'choice'
        : Array.isArray(w.items) && w.items.length && typeof w.items[0] === 'object' && ('addressFields' in w.items[0] || ('label' in w.items[0] && !('price' in w.items[0])))
          ? 'places'
          : Array.isArray(w.items) && w.items.length && typeof w.items[0] === 'object'
            ? 'products'
            : Array.isArray(w.items) && w.items.length && typeof w.items[0] === 'string' && w.items[0].length < 80
              ? 'chips'
              : typeof w.url === 'string' && (w.caption != null || !w.title)
                ? 'image'
                : typeof w.url === 'string'
                  ? 'link'
                  : null);
  return type ? ({ ...w, type } as Widget) : null;
}

interface WidgetActions {
  onSend: (text: string) => void;
  onToast: (message: string) => void;
}

export function WidgetRenderer({ widget, onSend, onToast }: { widget: Widget } & WidgetActions) {
  switch (widget.type) {
    case 'products':
      return <ProductCarousel items={widget.items} onSend={onSend} onToast={onToast} />;
    case 'places':
      return <PlacesCarousel prompt={widget.prompt} items={widget.items} onSend={onSend} onToast={onToast} />;
    case 'choice':
      return <ChoiceCard prompt={widget.prompt} options={widget.options} onSend={onSend} />;
    case 'image':
      return <ImageCard url={widget.url} caption={widget.caption} />;
    case 'link':
      return <LinkPreview url={widget.url} title={widget.title} description={widget.description} image={widget.image} />;
    case 'order-status':
      return <OrderStatus title={widget.title} steps={widget.steps} note={widget.note} />;
    case 'chips':
      return <Chips items={widget.items} onSend={onSend} />;
    default:
      return null;
  }
}

// ---------- shared bits ----------

function SafeImage({ src, alt, className }: { src?: string; alt: string; className?: string }) {
  const [failed, setFailed] = useState(false);
  if (!src || failed) {
    return (
      <div className={`w-img-ph ${className ?? ''}`} role="img" aria-label={alt}>
        ⌘
      </div>
    );
  }
  return <img className={className} src={src} alt={alt} loading="lazy" onError={() => setFailed(true)} />;
}

function Carousel({ children }: { children: React.ReactNode }) {
  const ref = useRef<HTMLDivElement>(null);
  const scroll = (direction: number) => {
    ref.current?.scrollBy({ left: direction * 260, behavior: 'smooth' });
  };
  return (
    <div className="w-carousel-wrap">
      <button className="w-car-arrow left" aria-label="scroll left" onClick={() => scroll(-1)}>
        ‹
      </button>
      <div className="w-carousel" ref={ref}>
        {children}
      </div>
      <button className="w-car-arrow right" aria-label="scroll right" onClick={() => scroll(1)}>
        ›
      </button>
    </div>
  );
}

// ---------- products ----------

function ProductCarousel({ items, onSend, onToast }: { items: ProductItem[] } & WidgetActions) {
  const [selected, setSelected] = useState<ProductItem | null>(null);
  return (
    <div className="w-block">
      <Carousel>
        {items.map((item, index) => (
          <button key={index} className="w-product" onClick={() => setSelected(item)}>
            <SafeImage src={item.image} alt={item.title} className="w-product-img" />
            <span className="w-product-title">{item.title}</span>
            {item.price ? <span className="w-product-price">{item.price}</span> : null}
            <span className="w-product-meta">
              {item.tag ? <span className="w-tag">{item.tag}</span> : null}
              {item.shop ? <span className="w-shop">{item.shop}</span> : null}
            </span>
          </button>
        ))}
      </Carousel>
      {selected ? (
        <ProductModal
          item={selected}
          onClose={() => setSelected(null)}
          onSend={onSend}
          onToast={onToast}
        />
      ) : null}
    </div>
  );
}

function ProductModal({
  item,
  onClose,
  onSend,
  onToast,
}: { item: ProductItem; onClose: () => void } & WidgetActions) {
  const [confirming, setConfirming] = useState(false);
  const details = Object.entries(item.details ?? {});
  const startOrder = () => {
    const price = item.price ? ` (${item.price})` : '';
    onSend(`Order the ${item.title} from ${item.shop ?? 'the shop'}${price}${item.url ? ` — ${item.url}` : ''}`);
    onToast('Order started — Buddy asks before any payment');
    onClose();
  };
  return (
    <div className="w-overlay" onClick={onClose}>
      <div className="w-modal" onClick={(event) => event.stopPropagation()}>
        <button className="w-close" aria-label="close" onClick={onClose}>
          ×
        </button>
        <div className="w-modal-grid">
          <SafeImage src={item.image} alt={item.title} className="w-modal-img" />
          <div className="w-modal-side">
            {item.shop ? (
              <div className="w-shop-row">
                <span className="w-shop">{item.shop}</span>
              </div>
            ) : null}
            <h3 className="w-modal-title">{item.title}</h3>
            {item.price ? <div className="w-modal-price">{item.price}</div> : null}
            {item.tag ? <div className="w-modal-tag">{item.tag}</div> : null}
            {confirming ? (
              <div className="w-confirm-pop">
                <span>Start this order? Buddy shops in its own browser and asks before paying.</span>
                <div className="w-confirm-actions">
                  <button className="btn ghost" onClick={() => setConfirming(false)}>
                    Cancel
                  </button>
                  <button className="btn primary" onClick={startOrder}>
                    Start order
                  </button>
                </div>
              </div>
            ) : (
              <button className="btn primary w-buy" onClick={() => setConfirming(true)}>
                Buy now
              </button>
            )}
          </div>
        </div>
        {item.about ? (
          <div className="w-modal-section">
            <h4>About</h4>
            <p>{item.about}</p>
          </div>
        ) : null}
        {details.length ? (
          <div className="w-modal-section">
            <h4>Details</h4>
            <div className="w-detail-rows">
              {details.map(([key, value]) => (
                <div key={key} className="w-detail-row">
                  <span className="w-detail-key">{key}</span>
                  <span className="w-detail-val">{value}</span>
                </div>
              ))}
            </div>
          </div>
        ) : null}
        {item.url ? (
          <div className="w-modal-section">
            <h4>Links</h4>
            <a className="w-link-pill" href={item.url} target="_blank" rel="noreferrer">
              Product page ↗
            </a>
          </div>
        ) : null}
      </div>
    </div>
  );
}

// ---------- places ----------

function PlacesCarousel({
  prompt,
  items,
  onSend,
  onToast,
}: { prompt?: string; items: PlaceItem[] } & WidgetActions) {
  const [saved, setSaved] = useState<Record<number, 'saving' | 'saved' | 'error'>>({});
  const confirm = async (index: number, item: PlaceItem) => {
    setSaved((prev) => ({ ...prev, [index]: 'saving' }));
    try {
      await api.request({ path: '/addresses', method: 'POST', body: item.addressFields ?? { label: item.label } });
      setSaved((prev) => ({ ...prev, [index]: 'saved' }));
      onToast(`Saved "${item.label}" to Addresses`);
      onSend(`I confirmed the place card and saved "${item.label}" (${item.address ?? ''}) to my Addresses.`);
    } catch (error) {
      setSaved((prev) => ({ ...prev, [index]: 'error' }));
      onToast(`Save failed: ${String(error).slice(0, 120)}`);
    }
  };
  return (
    <div className="w-block">
      {prompt ? <div className="w-prompt">{prompt}</div> : null}
      <Carousel>
        {items.map((item, index) => {
          const state = saved[index];
          return (
            <div key={index} className={`w-place ${state === 'saved' ? 'saved' : ''}`}>
              <span className="w-place-label">{item.label}</span>
              {item.address ? <span className="w-place-address">{item.address}</span> : null}
              {item.notes ? <span className="w-place-notes">{item.notes}</span> : null}
              <span className="w-place-actions">
                {item.mapsUrl ? (
                  <a className="w-mini-link" href={item.mapsUrl} target="_blank" rel="noreferrer">
                    Google Maps ↗
                  </a>
                ) : null}
                {state === 'saved' ? (
                  <span className="w-saved-chip">Saved ✓</span>
                ) : (
                  <button
                    className="btn primary w-confirm-btn"
                    disabled={state === 'saving'}
                    onClick={() => void confirm(index, item)}
                  >
                    {state === 'saving' ? 'Saving…' : state === 'error' ? 'Retry' : 'Confirm'}
                  </button>
                )}
              </span>
            </div>
          );
        })}
      </Carousel>
    </div>
  );
}

// ---------- choice / chips ----------

function ChoiceCard({
  prompt,
  options,
  onSend,
}: {
  prompt?: string;
  options: string[];
  onSend: (text: string) => void;
}) {
  return (
    <div className="w-block">
      {prompt ? <div className="w-prompt">{prompt}</div> : null}
      <div className="w-choices">
        {options.map((option, index) => (
          <button key={index} className="w-choice" onClick={() => onSend(option)}>
            {option}
          </button>
        ))}
      </div>
    </div>
  );
}

function Chips({ items, onSend }: { items: string[]; onSend: (text: string) => void }) {
  return (
    <div className="w-chips">
      {items.map((item, index) => (
        <button key={index} className="w-chip" onClick={() => onSend(item)}>
          {item}
        </button>
      ))}
    </div>
  );
}

// ---------- image / link / order-status ----------

function ImageCard({ url, caption }: { url: string; caption?: string }) {
  const [zoom, setZoom] = useState(false);
  return (
    <div className="w-block">
      <button className="w-image-btn" onClick={() => setZoom(true)}>
        <SafeImage src={url} alt={caption ?? 'image'} className="w-image" />
      </button>
      {caption ? <div className="w-caption">{caption}</div> : null}
      {zoom ? (
        <div className="w-overlay" onClick={() => setZoom(false)}>
          <div className="w-lightbox" onClick={(event) => event.stopPropagation()}>
            <button className="w-close" aria-label="close" onClick={() => setZoom(false)}>
              ×
            </button>
            <SafeImage src={url} alt={caption ?? 'image'} className="w-lightbox-img" />
          </div>
        </div>
      ) : null}
    </div>
  );
}

function LinkPreview({
  url,
  title,
  description,
  image,
}: {
  url: string;
  title?: string;
  description?: string;
  image?: string;
}) {
  let host = url;
  try {
    host = new URL(url).hostname.replace(/^www\./, '');
  } catch {
    /* keep raw */
  }
  return (
    <a className="w-linkcard" href={url} target="_blank" rel="noreferrer">
      <SafeImage src={image} alt={title ?? host} className="w-linkcard-img" />
      <span className="w-linkcard-body">
        <span className="w-shop">{host}</span>
        <span className="w-linkcard-title">{title ?? url}</span>
        {description ? <span className="w-linkcard-desc">{description}</span> : null}
      </span>
    </a>
  );
}

function OrderStatus({
  title,
  steps,
  note,
}: {
  title?: string;
  steps: { label: string; state?: 'done' | 'active' | 'todo' }[];
  note?: string;
}) {
  return (
    <div className="w-block w-order">
      {title ? <div className="w-prompt">{title}</div> : null}
      <div className="w-steps">
        {steps.map((step, index) => (
          <div key={index} className={`w-step ${step.state ?? 'todo'}`}>
            <span className="w-step-dot" />
            <span className="w-step-label">{step.label}</span>
          </div>
        ))}
      </div>
      {note ? <div className="w-order-note">{note}</div> : null}
    </div>
  );
}
