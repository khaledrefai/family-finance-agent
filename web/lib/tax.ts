"use client";

// The tax pot: a share a parent chooses to keep from pay that tax isn't taken out of (freelance, commission, a sole
// trader). Types mirror core/ TaxService. The core keeps the share on each pay day, plans on the rest and counts down to
// the country's next due date. Nothing here does money maths, and the app never suggests a rate.

import { call } from "./api";
import type { MoneyView } from "./live";

export interface TaxCountry {
  code: string;
  known: boolean;
  noPersonalTax: boolean;
  headline: string;
  detail: string;
  dueNote: string | null;
  sources: { label: string; url: string }[];
  checkedOn: string | null;
  notAdvice: string;
}

export interface TaxIncome {
  id: string;
  name: string;
  kind: "FIXED" | "VARIABLE" | "ONE_OFF";
  amount: MoneyView;
  pct: number | null;
  since: string | null;
  monthly: MoneyView | null;
  keptSoFar: MoneyView | null;
}

export interface TaxKept { name: string; on: string; pay: MoneyView; kept: MoneyView; inBalance: boolean }
export interface TaxPayment { id: string; paidOn: string; amount: MoneyView; note: string | null }

export interface TaxView {
  country: TaxCountry;
  active: boolean;
  keptApart: boolean;
  ownDueOn: string | null;
  nextDue: string | null;
  daysToDue: number | null;
  kept: MoneyView | null;
  paid: MoneyView | null;
  left: MoneyView | null;
  heldInAccounts: MoneyView | null;
  monthly: MoneyView | null;
  byDue: MoneyView | null;
  note: string | null;
  incomes: TaxIncome[];
  recent: TaxKept[];
  payments: TaxPayment[];
}

const send = <T>(method: string, path: string, body?: unknown) =>
  call<T>(path, { method, body: body === undefined ? undefined : JSON.stringify(body) });

export const MAX_TAX_PCT = 60;

export const taxApi = {
  view: () => call<TaxView>("/api/tax"),
  // pct 1 to 60 switches the pot on for that income; null switches it off
  share: (incomeId: string, pct: number | null, since?: string) =>
    send<TaxView>("PUT", `/api/tax/income/${incomeId}`, { pct, since }),
  pay: (b: { amount: string; paidOn: string; note?: string }) => send<TaxView>("POST", "/api/tax/payments", b),
  undoPay: (id: string) => send<TaxView>("DELETE", `/api/tax/payments/${id}`),
  settings: (b: { keptApart: boolean; ownDueOn?: string | null }) => send<TaxView>("PUT", "/api/tax/settings", b),
};
