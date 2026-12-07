import { useTranslations } from 'next-intl';
import { Plus, Trash2 } from 'lucide-react';
import {
  type ProductOption, type ProductOptionGroup, type ProductOptionRule, type ProductOptions, type RequiredOption,
} from '@/lib/product-options';

export const EMPTY_PRODUCT_OPTIONS: ProductOptions = { groups: [], rules: [] };

const field = 'min-w-0 w-full rounded-lg border border-zinc-200 bg-white px-3 py-2 text-sm dark:border-zinc-700 dark:bg-zinc-800 dark:text-white';
const button = 'inline-flex min-h-9 items-center gap-1.5 rounded-lg border border-zinc-200 px-3 py-1.5 text-sm hover:bg-zinc-100 disabled:opacity-40 dark:border-zinc-700 dark:hover:bg-zinc-800';
const remove = 'inline-flex min-h-9 items-center gap-1.5 rounded-lg px-2 text-sm text-red-600 hover:bg-red-50 dark:text-red-400 dark:hover:bg-red-950';

function createOptionId(): string {
  return Array.from(crypto.getRandomValues(new Uint8Array(16)), byte => byte.toString(16).padStart(2, '0')).join('');
}

function firstOption(group: ProductOptionGroup): RequiredOption {
  return { groupId: group.id, optionId: group.options[0].id };
}

function OptionPicker({ groups, value, label, onChange }: {
  groups: ProductOptionGroup[];
  value: RequiredOption;
  label: string;
  onChange: (value: RequiredOption) => void;
}) {
  return (
    <label className="min-w-0 flex-1 text-sm">
      <span className="mb-1 block">{label}</span>
      <select className={field} value={`${value.groupId}:${value.optionId}`} onChange={event => {
        const [groupId, optionId] = event.target.value.split(':');
        onChange({ groupId, optionId });
      }}>
        {groups.map(group => (
          <optgroup key={group.id} label={group.name || group.nameEn || ''}>
            {group.options.map(option => (
              <option key={option.id} value={`${group.id}:${option.id}`}>{option.name || option.nameEn}</option>
            ))}
          </optgroup>
        ))}
      </select>
    </label>
  );
}

function RuleEditor({ rule, groups, onChange, onRemove }: {
  rule: ProductOptionRule;
  groups: ProductOptionGroup[];
  onChange: (rule: ProductOptionRule) => void;
  onRemove: () => void;
}) {
  const t = useTranslations('productOptions');
  const conditions = Object.entries(rule.when);
  const conditionGroups = groups.filter(group => group.id !== rule.require?.groupId);
  const freeGroups = conditionGroups.filter(group => !Object.hasOwn(rule.when, group.id));

  return (
    <div className="space-y-2 rounded-xl border border-zinc-200 p-3 dark:border-zinc-700">
      <div className="flex items-center justify-between gap-2">
        <h4 className="font-medium">{t(rule.require ? 'requireRule' : 'blockRule')}</h4>
        <button type="button" onClick={onRemove} className={remove}><Trash2 className="h-4 w-4" />{t('removeRule')}</button>
      </div>
      {conditions.map(([groupId, optionId]) => (
        <div key={groupId} className="flex items-end gap-2">
          <OptionPicker
            label={t('condition')}
            value={{ groupId, optionId }}
            groups={conditionGroups.filter(group => group.id === groupId || !Object.hasOwn(rule.when, group.id))}
            onChange={next => {
              const when = { ...rule.when };
              delete when[groupId];
              onChange({ ...rule, when: { ...when, [next.groupId]: next.optionId } });
            }}
          />
          {conditions.length > 1 && (
            <button type="button" className={remove} aria-label={t('removeCondition')} onClick={() => {
              const when = { ...rule.when };
              delete when[groupId];
              onChange({ ...rule, when });
            }}><Trash2 className="h-4 w-4" /></button>
          )}
        </div>
      ))}
      {freeGroups.length > 0 && (
        <button type="button" className={button} onClick={() => {
          const { groupId, optionId } = firstOption(freeGroups[0]);
          onChange({ ...rule, when: { ...rule.when, [groupId]: optionId } });
        }}><Plus className="h-4 w-4" />{t('addCondition')}</button>
      )}
      {rule.require && (
        <OptionPicker
          label={t('requiredOption')}
          value={rule.require}
          groups={groups.filter(group => !Object.hasOwn(rule.when, group.id))}
          onChange={require => onChange({ ...rule, require })}
        />
      )}
    </div>
  );
}

export function ProductOptionsEditor({ value, onChange }: {
  value: ProductOptions;
  onChange: (options: ProductOptions) => void;
}) {
  const t = useTranslations('productOptions');
  const { groups, rules } = value;

  const replaceGroup = (next: ProductOptionGroup) => {
    onChange({ ...value, groups: groups.map(group => group.id === next.id ? next : group) });
  };
  const removeReferences = (groupId: string, optionId?: string) => rules.filter(rule => {
    const selected = Object.hasOwn(rule.when, groupId) && (!optionId || rule.when[groupId] === optionId);
    const required = rule.require?.groupId === groupId && (!optionId || rule.require.optionId === optionId);
    return !selected && !required;
  });
  const addGroup = () => onChange({
    ...value,
    groups: [...groups, { id: createOptionId(), name: '', nameEn: '', options: [{ id: createOptionId(), name: '' }] }],
  });
  const editableGroups = groups.filter(group => group.options.length > 0);
  const addRule = (withRequirement: boolean) => {
    const { groupId, optionId } = firstOption(editableGroups[0]);
    const require = withRequirement ? firstOption(editableGroups[1]) : undefined;
    onChange({ ...value, rules: [...rules, { when: { [groupId]: optionId }, require }] });
  };

  return (
    <section className="space-y-3 border-t border-zinc-200 pt-4 text-zinc-800 dark:border-zinc-700 dark:text-zinc-200">
      <h3 className="font-semibold">{t('title')}</h3>
      <p className="text-sm text-zinc-500 dark:text-zinc-400">{t('sharedStock')}</p>
      {groups.map(group => {
        const changeOption = (next: ProductOption) => replaceGroup({
          ...group, options: group.options.map(option => option.id === next.id ? next : option),
        });
        return (
          <fieldset key={group.id} className="min-w-0 space-y-3 rounded-xl border border-zinc-200 p-3 dark:border-zinc-700">
            <legend className="max-w-full break-words px-1 text-sm font-semibold">{group.name || t('newGroup')}</legend>
            <div className="grid gap-2 sm:grid-cols-2">
              <label className="text-sm">{t('groupName')}<input className={field} required maxLength={100} value={group.name} onChange={event => replaceGroup({ ...group, name: event.target.value })} /></label>
              <label className="text-sm">{t('groupNameEn')}<input className={field} maxLength={100} value={group.nameEn ?? ''} onChange={event => replaceGroup({ ...group, nameEn: event.target.value })} /></label>
            </div>
            {group.options.map(option => (
              <div key={option.id} className="grid gap-2 rounded-lg bg-zinc-50 p-2 sm:grid-cols-2 dark:bg-zinc-800/60">
                <label className="text-sm">{t('optionName')}<input className={field} required maxLength={100} value={option.name} onChange={event => changeOption({ ...option, name: event.target.value })} /></label>
                <label className="text-sm">{t('optionNameEn')}<input className={field} maxLength={100} value={option.nameEn ?? ''} onChange={event => changeOption({ ...option, nameEn: event.target.value })} /></label>
                <div className="flex flex-wrap items-center gap-2 sm:col-span-2">
                  <label className="flex items-center gap-2 text-sm">
                    <input type="checkbox" checked={Boolean(option.color)} onChange={event => changeOption({ ...option, color: event.target.checked ? '#c0c0c0' : null })} />
                    {t('showSwatch')}
                  </label>
                  {option.color && <input type="color" aria-label={t('swatchColor')} value={option.color} onChange={event => changeOption({ ...option, color: event.target.value })} className="h-9 w-12 cursor-pointer" />}
                  {group.options.length > 1 && <button type="button" className={`${remove} ml-auto`} onClick={() => onChange({
                    groups: groups.map(entry => entry.id === group.id ? { ...group, options: group.options.filter(entry => entry.id !== option.id) } : entry),
                    rules: removeReferences(group.id, option.id),
                  })}><Trash2 className="h-4 w-4" />{t('removeOption')}</button>}
                </div>
              </div>
            ))}
            <div className="flex flex-wrap justify-between gap-2">
              <button type="button" className={button} disabled={group.options.length >= 32} onClick={() => replaceGroup({
                ...group, options: [...group.options, { id: createOptionId(), name: '' }],
              })}><Plus className="h-4 w-4" />{t('addOption')}</button>
              <button type="button" className={remove} onClick={() => onChange({
                groups: groups.filter(entry => entry.id !== group.id), rules: removeReferences(group.id),
              })}><Trash2 className="h-4 w-4" />{t('removeGroup')}</button>
            </div>
          </fieldset>
        );
      })}
      <button type="button" className={button} disabled={groups.length >= 16} onClick={addGroup}><Plus className="h-4 w-4" />{t('addGroup')}</button>
      {groups.length > 0 && (
        <div className="space-y-2 pt-2">
          <h3 className="font-semibold">{t('rules')}</h3>
          <p className="text-sm text-zinc-500 dark:text-zinc-400">{t('rulesHelp')}</p>
          {rules.map((rule, index) => (
            <RuleEditor key={index} rule={rule} groups={editableGroups}
              onChange={next => onChange({ ...value, rules: rules.map((entry, i) => i === index ? next : entry) })}
              onRemove={() => onChange({ ...value, rules: rules.filter((_, i) => i !== index) })} />
          ))}
          <div className="flex flex-wrap gap-2">
            <button type="button" className={button} disabled={!editableGroups.length || rules.length >= 64} onClick={() => addRule(false)}><Plus className="h-4 w-4" />{t('addBlockRule')}</button>
            <button type="button" className={button} disabled={editableGroups.length < 2 || rules.length >= 64} onClick={() => addRule(true)}><Plus className="h-4 w-4" />{t('addRequireRule')}</button>
          </div>
        </div>
      )}
    </section>
  );
}
