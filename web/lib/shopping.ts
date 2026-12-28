"use client";

// Postponed home needs and this week's groceries. These types mirror HomeNeedsService and GroceryShopService in
// core/. Nothing here works out money: what fits, every price and every total is the core's.

import { call } from "./api";
import type { MoneyView } from "./live";
import type { Comparison, OfferSource } from "./prices";

export type Fit = "FITS" | "TIGHT" | "WAIT" | "NO_PRICE";

export interface HomeNeed {
  id: string;
  name: string;
  estimate: MoneyView | null;
  best: MoneyView | null; // the best total of the last price search
  bestStore: string | null;
  bestTitle: string | null;
  bestLink: string | null;
  pricedAt: string | null;
  price: MoneyView | null; // best, else the estimate
  plannedFor: string;
  waitingSince: string | null; // "November 2026"; null when planned this month
  monthsWaiting: number;
  fit: Fit | null; // null on the bought list
  freeAfter: MoneyView | null;
  status: "WAITING" | "BOUGHT";
  boughtOn: string | null;
  paymentId: string | null;
}

export interface HomeNeedsBoard {
  free: MoneyView;
  nextPayOn: string | null;
  waiting: HomeNeed[];
  fitCount: number;
  fitTotal: MoneyView;
  freeLeft: MoneyView;
  bought: HomeNeed[];
  facts: string[];
}

export interface HomeNeedPayment {
  id: string;
  amount: MoneyView;
  merchant: string | null;
  paidFrom: string;
  warning: string | null;
}

export const homeNeeds = {
  board: () => call<HomeNeedsBoard>("/api/home-needs"),
  // plannedFor: "2026-11" for a need first planned last month
  add: (body: { name: string; estimate?: string; plannedFor?: string }) =>
    call<HomeNeedsBoard>("/api/home-needs", { method: "POST", body: JSON.stringify(body) }),
  change: (id: string, body: { name?: string; estimate?: string; up?: boolean }) =>
    call<HomeNeedsBoard>(`/api/home-needs/${id}`, { method: "PATCH", body: JSON.stringify(body) }),
  remove: (id: string) => call<HomeNeedsBoard>(`/api/home-needs/${id}`, { method: "DELETE" }),
  prices: (id: string, paidFromAccountId?: string) =>
    call<{ comparison: Comparison; board: HomeNeedsBoard }>(`/api/home-needs/${id}/prices`, {
      method: "POST", body: JSON.stringify({ paidFromAccountId }),
    }),
  // From an offer of its price search (the core takes the total and shop), or what was paid
  bought: (id: string, body: { comparisonId?: string; offerKey?: string; amount?: string; store?: string; paidFromAccountId: string }) =>
    call<{ payment: HomeNeedPayment; board: HomeNeedsBoard }>(`/api/home-needs/${id}/bought`, { method: "POST", body: JSON.stringify(body) }),
  undoBought: (id: string) => call<HomeNeedsBoard>(`/api/home-needs/${id}/bought`, { method: "DELETE" }),
};

export interface GroceryLine {
  key: string;
  name: string;
  pack: string | null;
  packs: number;
  typed: boolean; // typed in by a parent, not from the dinners
  savedCost: MoneyView | null;
  cost: MoneyView | null; // best shop × packs, else the saved cost; null when neither
  store: string | null;
  title: string | null;
  packPrice: MoneyView | null;
  link: string | null;
  source: OfferSource | null;
}

export interface GroceryPrices {
  weekLabel: string | null;
  fromPlan: boolean;
  lines: GroceryLine[];
  total: MoneyView;
  savedTotal: MoneyView;
  found: number;
  unpriced: number;
  shops: { store: string; lines: number; missing: number; total: MoneyView }[];
  groceryWeek: MoneyView | null;
  groceryLeft: MoneyView | null;
  source: OfferSource;
  checkedAt: string;
  pricesFrom: string;
  facts: string[];
}

export const groceries = {
  prices: (extras: string[]) =>
    call<GroceryPrices>("/api/meals/shop", { method: "POST", body: JSON.stringify({ extras }) }),
};

// "Buy it for me" as a demo order: no real shop order, no real money. The core records the payment so the budgets
// show it; Cancel takes it back (and puts a home need back on the list).
export interface DemoOrder {
  id: string;
  kind: "HOME_NEED" | "GROCERIES";
  ref: string; // "DEMO-482193"
  store: string; // one shop, or "3 shops"
  items: { name: string; store: string; title: string; packs: number; cost: MoneyView; link: string | null }[];
  total: MoneyView;
  status: "PLACED" | "CANCELLED";
  arrivesOn: string;
  paidFrom: string | null;
  homeNeedId: string | null;
  paymentId: string | null;
  placedAt: string;
  left: string[]; // grocery lines no shop had, to buy somewhere else
  note: string;
  warning: string | null;
}

export const orders = {
  recent: () => call<DemoOrder[]>("/api/orders"),
  homeNeed: (body: { needId: string; comparisonId: string; offerKey: string; paidFromAccountId: string }) =>
    call<{ order: DemoOrder; board: HomeNeedsBoard }>("/api/orders/home-need", { method: "POST", body: JSON.stringify(body) }),
  // store: everything at one shop; leave it out for the cheapest shop for each line
  groceries: (body: { extras: string[]; store?: string; paidFromAccountId: string }) =>
    call<DemoOrder>("/api/orders/groceries", { method: "POST", body: JSON.stringify(body) }),
  cancel: (id: string) => call<DemoOrder>(`/api/orders/${id}`, { method: "DELETE" }),
};
