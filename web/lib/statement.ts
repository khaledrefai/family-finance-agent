"use client";

// The family's money statement, like a bank statement. Types mirror core/ StatementService. Every amount and total is
// the core's: the page only lays them out. Moves between boxes never count as money in or out.

import { call } from "./api";
import type { MoneyView } from "./live";

export type Flow = "IN" | "OUT" | "MOVE" | "BALANCE";

export interface StatementLine {
  key: string;
  on: string;
  flow: Flow;
  kind: "SPENT" | "MONEY_IN" | "MOVE" | "PAY" | "BILL" | "BALANCE";
  title: string;
  detail: string | null;
  amount: MoneyView;
  /** For one box: true when the money came into it, false when it left. Null for all boxes. */
  intoBox: boolean | null;
  box: string | null;
  toBox: string | null;
  who: string | null;
  source: string | null;
  /** A saved payment or move: it opens on Add spending to be corrected. */
  paymentId: string | null;
  balanceAfter: MoneyView | null;
  gap: MoneyView | null;
  note: string | null;
}

export interface StatementBox { id: string; kind: "BANK" | "CREDIT_CARD" | "CASH"; label: string }

export interface Statement {
  month: string;
  monthLabel: string;
  running: boolean;
  previous: string | null;
  next: string | null;
  accountId: string | null;
  accountKind: StatementBox["kind"] | null;
  scopeLabel: string;
  boxes: StatementBox[];
  moneyIn: MoneyView;
  moneyOut: MoneyView;
  net: MoneyView;
  movedIn: MoneyView | null;
  movedOut: MoneyView | null;
  unexplained: MoneyView;
  unexplainedCount: number;
  balanceNow: MoneyView | null;
  count: number;
  lines: StatementLine[];
}

export const statementApi = {
  get: (account?: string | null, month?: string | null) => {
    const q = new URLSearchParams();
    if (account) q.set("account", account);
    if (month) q.set("month", month);
    const s = q.toString();
    return call<Statement>(`/api/statement${s ? `?${s}` : ""}`);
  },
};

/** Where a saved payment or move opens to be corrected (built in the "correct a saved payment" change). */
export const editHref = (paymentId: string) => `/parent/money/add?edit=${encodeURIComponent(paymentId)}`;

/** The page's own address, for links between boxes and months. */
export const statementHref = (account?: string | null, month?: string | null) => {
  const q = new URLSearchParams();
  if (account) q.set("account", account);
  if (month) q.set("month", month);
  const s = q.toString();
  return `/parent/money/statement${s ? `?${s}` : ""}`;
};
