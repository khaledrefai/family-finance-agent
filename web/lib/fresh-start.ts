"use client";

// "Start over": the parent types what is really in the accounts and cash now; the core's FreshStartEngine works out
// the spending it can't place and a fresh plan until pay day. These types mirror it. Nothing here does money maths.

import { call } from "./api";
import type { MoneyView } from "./live";

export type FreshState = "OK" | "TIGHT" | "SHORT";

export interface FreshAccount {
  accountId: string; label: string; last4: string | null; lastTyped: MoneyView; lastTypedOn: string;
  recordedSince: MoneyView; expected: MoneyView; now: MoneyView; unplaced: MoneyView; extra: MoneyView;
}
export interface FreshDue { name: string; on: string; amount: MoneyView; note: string | null }
export interface FreshLine { category: string; label: string; essential: boolean; usual: MoneyView; amount: MoneyView }

export interface FreshPlan {
  today: string; until: string; nextPayOn: string | null; nextPayLabel: string | null; days: number;
  accounts: FreshAccount[]; moneyNow: MoneyView; unplaced: MoneyView; extra: MoneyView;
  /** Pay that has come but isn't in what was typed yet: added to the money now. */
  payComing: FreshDue[]; payComingTotal: MoneyView; dues: FreshDue[];
  mustPay: MoneyView; left: MoneyView; perDay: MoneyView; perWeek: MoneyView; usualTotal: MoneyView;
  spare: MoneyView; shortBy: MoneyView; state: FreshState; lines: FreshLine[]; headline: string;
  notes: string[]; tips: string[];
}

export interface ProgressLine {
  category: string; label: string; amount: MoneyView; spent: MoneyView; left: MoneyView; over: MoneyView; percent: number;
}
export interface FreshProgress {
  id: string; startedOn: string; until: string; daysLeft: number; left: MoneyView; spent: MoneyView;
  leftNow: MoneyView; perDayNow: MoneyView; unplaced: MoneyView; over: boolean; lines: ProgressLine[]; headline: string;
}

export type Counts = { accountId: string; balance: string }[];

export const freshStart = {
  current: () => call<FreshProgress | undefined>("/api/fresh-start"),
  /** {@code payIn}: a pay day has come and its money is already in what was typed. */
  preview: (accounts: Counts, payIn = false) =>
    call<FreshPlan>("/api/fresh-start/preview", { method: "POST", body: JSON.stringify({ accounts, payIn }) }),
  start: (accounts: Counts, payIn = false) =>
    call<{ plan: FreshPlan; progress: FreshProgress }>("/api/fresh-start", { method: "POST", body: JSON.stringify({ accounts, payIn }) }),
  end: () => call<void>("/api/fresh-start", { method: "DELETE" }),
};
