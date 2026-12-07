import { type ClassValue, clsx } from 'clsx';
import { twMerge } from 'tailwind-merge';

export function cn(...inputs: ClassValue[]) {
  return twMerge(clsx(inputs));
}

// Catalog prices and all new orders use HKD without exchange-rate conversion.
function formatLocale(locale: string | undefined): string {
  return locale === 'en' ? 'en-US' : 'zh-CN';
}

export function formatPrice(price: number, locale?: string, currency = 'HKD'): string {
  return new Intl.NumberFormat(formatLocale(locale), {
    style: 'currency',
    currency,
  }).format(price);
}

export function formatDate(date: string | Date, locale?: string): string {
  return new Intl.DateTimeFormat(formatLocale(locale), {
    year: 'numeric',
    month: 'long',
    day: 'numeric',
  }).format(new Date(date));
}
