import { useLocale } from 'next-intl';
import { localizedName, type SelectedOption } from '@/lib/product-options';

export function SelectedOptions({ options }: { options?: SelectedOption[] }) {
  const locale = useLocale();
  if (!options?.length) return null;

  return (
    <dl className="mt-1 space-y-0.5 text-xs text-zinc-500 [overflow-wrap:anywhere] dark:text-zinc-400">
      {options.map(option => (
        <div key={option.groupId} className="flex flex-wrap gap-x-1">
          <dt>{localizedName(locale, option.groupName, option.groupNameEn)}{locale === 'en' ? ':' : '：'}</dt>
          <dd className="font-medium text-zinc-700 dark:text-zinc-300">
            {localizedName(locale, option.optionName, option.optionNameEn)}
          </dd>
        </div>
      ))}
    </dl>
  );
}
