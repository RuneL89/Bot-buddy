import { useMemo } from 'react';
import type { ModelInventory } from './botTypes';

export function flattenModelOptions(inventory: ModelInventory | null): string[] {
  if (!inventory?.providers) return [];
  const list: string[] = [];
  for (const provider of inventory.providers) {
    if (!provider.enabled) continue;
    for (const model of provider.models ?? []) {
      const base = `${provider.id}/${model.id}`;
      const levels = model.reasoningLevels?.length ? model.reasoningLevels : [null];
      for (const level of levels) {
        list.push(level ? `${base}$${level}` : base);
      }
    }
  }
  return list;
}

export function preferredDefaultModel(inventory: ModelInventory | null): string {
  const options = flattenModelOptions(inventory);
  if (!options.length) return inventory?.globalDefault ?? inventory?.currentDefault ?? '';
  if (inventory?.globalDefault && options.includes(inventory.globalDefault)) return inventory.globalDefault;
  if (inventory?.currentDefault && options.includes(inventory.currentDefault)) return inventory.currentDefault;
  return options[0];
}

/** Shared dropdown over ZCode-connected providers; '' means "ZCode default" when allowAutomatic=true. */
export function ModelSelect({
  inventory,
  value,
  onChange,
  title,
  onOpen,
  allowAutomatic = true,
  placeholder,
  disabled = false,
  className = '',
}: {
  inventory: ModelInventory | null;
  value: string;
  onChange: (value: string) => void;
  title?: string;
  onOpen?: () => void;
  allowAutomatic?: boolean;
  placeholder?: string;
  disabled?: boolean;
  className?: string;
}) {
  const knownOptions = useMemo(() => flattenModelOptions(inventory), [inventory]);
  const showCustomValue = Boolean(value && !knownOptions.includes(value));

  return (
    <select
      className={`model-select ${className}`.trim()}
      title={title ?? 'Model'}
      value={value}
      disabled={disabled}
      onFocus={onOpen}
      onChange={(e) => onChange(e.target.value)}
    >
      {allowAutomatic ? (
        <option value="">{placeholder ?? 'Model: automatic'}</option>
      ) : (
        <option value="" disabled>
          {placeholder ?? 'Choose a model (required)…'}
        </option>
      )}
      {showCustomValue ? <option value={value}>{value}</option> : null}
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
