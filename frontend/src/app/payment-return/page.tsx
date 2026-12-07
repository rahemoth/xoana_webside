'use client';

import { useEffect, useState } from 'react';
import Link from 'next/link';
import { useTranslations } from 'next-intl';
import { useQueryClient } from '@tanstack/react-query';
import { getApiErrorMessage, orderApi } from '@/lib/api';
import { consumePaidOrder } from '@/lib/paypal';
import { useStore } from '@/store';
import { useHydrated } from '@/store/useHydrated';

export default function PaymentReturnPage() {
  const t = useTranslations('paypalReturn');
  const hydrated = useHydrated();
  const { user, token } = useStore();
  const queryClient = useQueryClient();
  const [state, setState] = useState<'processing' | 'paid' | 'cancelled' | 'refunded' | 'pending' | 'error'>('processing');
  const [error, setError] = useState('');
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    if (!hydrated || !user || !token) return;
    let active = true;
    let timer: ReturnType<typeof setTimeout> | undefined;
    const params = new URLSearchParams(window.location.search);
    const id = Number(params.get('order'));
    const cancelled = params.get('cancel') === 'true';
    // Only the local order ID is sent. PayPal's token/PayerID query parameters are untrusted.
    const run = async (remaining: number) => {
      try {
        if (!Number.isSafeInteger(id) || id <= 0) throw new Error(t('invalidOrder'));
        const response = cancelled ? await orderApi.cancelPayPal(id) : await orderApi.capturePayPal(id);
        if (!active) return;
        if (useStore.getState().token !== token) throw new Error(t('sessionChanged'));
        if (!response.data?.success) throw new Error(t('failed'));
        const status = response.data.data?.status;
        if (['PAID', 'SHIPPED', 'DELIVERED'].includes(status)) {
          consumePaidOrder(id, user.id);
          setState('paid');
        } else if (status === 'CANCELLED' || status === 'REFUNDED') {
          const store = useStore.getState();
          if (store.pendingOrder?.id === id && store.pendingOrder.userId === user.id) store.clearPendingOrder();
          setState(status === 'REFUNDED' ? 'refunded' : 'cancelled');
        } else if (status === 'PENDING' && remaining > 0) {
          timer = setTimeout(() => { void run(remaining - 1); }, 3000);
          return;
        } else {
          setState('pending');
        }
        for (const key of ['my-orders', 'products', 'featured-products', 'admin-orders']) {
          void queryClient.invalidateQueries({ queryKey: [key] });
        }
      } catch (err) {
        if (!active) return;
        setError(getApiErrorMessage(err, err instanceof Error ? err.message : t('failed')));
        setState('error');
      }
    };
    void run(9);
    return () => { active = false; if (timer) clearTimeout(timer); };
  }, [hydrated, user, token, queryClient, t, attempt]);

  const needsLogin = hydrated && (!user || !token);
  return (
    <main className="mx-auto max-w-xl px-6 pt-32 pb-20 text-center">
      <h1 className="text-2xl font-bold">{t('title')}</h1>
      <p role="status" className="mt-5 text-zinc-500">{needsLogin ? t('loginRequired') : t(state)}</p>
      {state === 'error' && <p role="alert" className="mt-3 text-red-600">{error}</p>}
      <div className="mt-8 flex flex-wrap justify-center gap-5">
        {needsLogin ? <Link className="underline" href="/login">{t('login')}</Link> : (
          <>
            {(state === 'error' || state === 'pending') && <button type="button" className="underline" onClick={() => { setState('processing'); setError(''); setAttempt(a => a + 1); }}>{t('retry')}</button>}
            <Link className="underline" href="/profile">{t('orders')}</Link>
            <Link className="underline" href="/cart">{t('cart')}</Link>
          </>
        )}
      </div>
    </main>
  );
}
