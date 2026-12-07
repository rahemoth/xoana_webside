import { create } from 'zustand';
import { persist } from 'zustand/middleware';
import { cartLineKey, optionChoices, type SelectedOption } from '@/lib/product-options';

export interface CartItem {
  id: number;
  name: string;
  nameEn?: string;
  price: number;
  quantity: number;
  image?: string;
  // Stock known when the item was added; used to cap quantities in the cart.
  stock?: number;
  selectedOptions?: SelectedOption[];
}

export function cartItemKey(item: Pick<CartItem, 'id' | 'selectedOptions'>): string {
  return cartLineKey(item.id, optionChoices(item.selectedOptions));
}



export interface User {
  id: number;
  username: string;
  email: string;
  nickname?: string;
  role: 'USER' | 'ADMIN';
  avatar?: string;
  phone?: string;
  address?: string;
}

// A checkout attempt that already reached the server, so a refresh can still pay it
// instead of creating a second order.
export interface PendingOrder {
  id: number;
  userId: number;
  items: CartItem[];
  totalAmount?: number;
}

interface AppState {
  // Auth
  user: User | null;
  token: string | null;
  setAuth: (user: User, token: string) => void;
  clearAuth: () => void;

  // Cart
  cart: CartItem[];
  addToCart: (item: CartItem) => void;
  removeFromCart: (key: string) => void;
  updateQuantity: (key: string, quantity: number) => void;
  consumeOrdered: (items: Array<Pick<CartItem, 'id' | 'quantity' | 'selectedOptions'>>) => void;
  clearCart: () => void;
  cartTotal: () => number;
  cartCount: () => number;

  // Checkout
  pendingOrder: PendingOrder | null;
  checkoutToken: string | null;
  setPendingOrder: (order: PendingOrder) => void;
  clearPendingOrder: () => void;
  setCheckoutToken: (token: string | null) => void;
}

export function productQuantityInCart(cart: CartItem[], productId: number): number {
  return cart.reduce((quantity, item) => item.id === productId ? quantity + item.quantity : quantity, 0);
}

export const useStore = create<AppState>()(
  persist(
    (set, get) => ({
      // Auth
      user: null,
      token: null,
      setAuth: (user, token) => {
        const { pendingOrder, checkoutToken } = get();
        const belongsToOtherUser = pendingOrder !== null && pendingOrder.userId !== user.id;
        set({
          user,
          token,
          // A pending checkout belongs to the account that started it.
          pendingOrder: belongsToOtherUser ? null : pendingOrder,
          checkoutToken: belongsToOtherUser ? null : checkoutToken,
        });
      },
      clearAuth: () => {
        set({ user: null, token: null, pendingOrder: null, checkoutToken: null });
      },

      // Cart
      cart: [],
      addToCart: (item) => {
        const cart = get().cart;
        const key = cartItemKey(item);
        const existing = cart.find(line => cartItemKey(line) === key);
        const stock = item.stock ?? existing?.stock;
        const quantity = stock === undefined ? item.quantity : Math.min(item.quantity, stock - productQuantityInCart(cart, item.id));
        if (quantity <= 0) return;
        const updated = { ...existing, ...item, stock, quantity: (existing?.quantity ?? 0) + quantity };
        const lines = existing ? cart.map(line => cartItemKey(line) === key ? updated : line) : [...cart, updated];
        set({ cart: lines.map(line => line.id === item.id ? { ...line, stock } : line) });
      },
      removeFromCart: (key) => set({ cart: get().cart.filter(line => cartItemKey(line) !== key) }),
      updateQuantity: (key, quantity) => {
        if (quantity <= 0) {
          get().removeFromCart(key);
          return;
        }
        const cart = get().cart;
        set({ cart: cart.map(line => {
          if (cartItemKey(line) !== key) return line;
          if (line.stock === undefined || quantity <= line.quantity) return { ...line, quantity };
          const available = Math.max(0, line.stock - productQuantityInCart(cart, line.id));
          return { ...line, quantity: Math.min(quantity, line.quantity + available) };
        }) });
      },
      consumeOrdered: (items) => {
        const ordered = new Map<string, number>();
        for (const item of items) {
          const key = cartItemKey(item);
          ordered.set(key, (ordered.get(key) ?? 0) + item.quantity);
        }
        set({ cart: get().cart.flatMap(line => {
          const quantity = line.quantity - (ordered.get(cartItemKey(line)) ?? 0);
          return quantity > 0 ? [{ ...line, quantity }] : [];
        }) });
      },
      clearCart: () => set({ cart: [] }),
      cartTotal: () => get().cart.reduce((sum, i) => sum + i.price * i.quantity, 0),
      cartCount: () => get().cart.reduce((sum, i) => sum + i.quantity, 0),

      // Checkout
      pendingOrder: null,
      checkoutToken: null,
      setPendingOrder: (order) => set({ pendingOrder: order }),
      clearPendingOrder: () => set({ pendingOrder: null, checkoutToken: null }),
      setCheckoutToken: (token) => set({ checkoutToken: token }),
    }),
    {
      name: 'xoana-store',
      partialize: (state) => ({
        cart: state.cart,
        user: state.user,
        token: state.token,
        pendingOrder: state.pendingOrder,
        checkoutToken: state.checkoutToken,
      }),
    }
  )
);
