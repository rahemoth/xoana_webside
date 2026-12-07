import { orderApi } from '@/lib/api';
import { useStore } from '@/store';

// Both checkout and order history use the same hosted PayPal approval flow.
export async function startPayPalPayment(id: number): Promise<boolean> {
  const token = useStore.getState().token;
  const response = await orderApi.processPayment(id, 'PAYPAL');
  if (useStore.getState().token !== token) throw new Error('登录状态已改变 / Your session changed');
  if (response.data?.success !== true) throw new Error('无法发起支付 / Unable to start payment');
  if (response.data.data?.status === 'PAID') return true;
  if (response.data.data?.status === 'CANCELLED' || response.data.data?.status === 'REFUNDED') {
    const store = useStore.getState();
    if (store.pendingOrder?.id === id && store.pendingOrder.userId === store.user?.id) store.clearPendingOrder();
    if (response.data.data.status === 'REFUNDED') throw new Error('此订单已退款 / This order has been refunded');
    throw new Error('付款已取消或超时，请重新下单 / Checkout cancelled or expired. Please create a new order.');
  }
  const raw = response.data.data?.approvalUrl;
  if (typeof raw !== 'string') throw new Error('支付尚在处理中，请稍后查看订单 / Payment is processing. Check your orders shortly.');
  const url = new URL(raw);
  if (url.protocol !== 'https:' || !['www.paypal.com', 'www.sandbox.paypal.com'].includes(url.hostname)
      || url.username || url.password || url.port) throw new Error('无效的 PayPal 地址 / Invalid PayPal URL');
  window.location.assign(url.href);
  return false;
}

export function consumePaidOrder(id: number, userId: number) {
  const store = useStore.getState();
  const pending = store.pendingOrder;
  if (store.user?.id === userId && pending?.id === id && pending.userId === userId) {
    store.consumeOrdered(pending.items);
    store.clearPendingOrder();
  }
}
