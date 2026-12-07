export type OptionChoices = Record<string, string>;

export interface ProductOption {
  id: string;
  name: string;
  nameEn?: string | null;
  color?: string | null;
}

export interface ProductOptionGroup {
  id: string;
  name: string;
  nameEn?: string | null;
  options: ProductOption[];
}

export interface RequiredOption {
  groupId: string;
  optionId: string;
}

export interface ProductOptionRule {
  when: OptionChoices;
  require?: RequiredOption | null;
}

export interface ProductOptions {
  groups: ProductOptionGroup[];
  rules: ProductOptionRule[];
}

export interface SelectedOption extends RequiredOption {
  groupName: string;
  groupNameEn?: string | null;
  optionName: string;
  optionNameEn?: string | null;
}

export function optionChoices(options?: readonly RequiredOption[]): OptionChoices {
  return Object.fromEntries((options ?? []).map(option => [option.groupId, option.optionId]));
}

export function cartLineKey(productId: number, choices: OptionChoices = {}): string {
  return JSON.stringify([productId, Object.entries(choices).sort(([a], [b]) => a < b ? -1 : a > b ? 1 : 0)]);
}

export function conflictsWithRules(rules: ProductOptionRule[], choices: OptionChoices): boolean {
  return rules.some(({ when, require }) => {
    if (!Object.entries(when).every(([groupId, optionId]) => choices[groupId] === optionId)) return false;
    return !require || (Object.hasOwn(choices, require.groupId) && choices[require.groupId] !== require.optionId);
  });
}

export function localizedName(locale: string, name: string, nameEn?: string | null): string {
  return locale === 'en' && nameEn?.trim() ? nameEn : name;
}
