"use client";

// Kids saving for a silver coin. The core does every sum (SilverEngine): the jar's progress, weeks of pocket money,
// the coin's value at today's price. These types mirror SilverService in core/.

import { call } from "./api";
import type { MoneyView } from "./live";

export interface SilverPrice { perOunce: MoneyView; asOf: string; source: string; sample: boolean }

export interface SilverJar {
  saved: MoneyView; target: MoneyView | null; left: MoneyView | null; percent: number; ready: boolean;
  weeksLeft: number | null; // weeks of my pocket money still to go; null = no weekly pocket money set
}

export interface SilverCoinView { id: string; ounces: number; paid: MoneyView; fromJar: MoneyView; boughtOn: string; valueToday: MoneyView | null }

export interface Silver {
  memberId: string; name: string;
  price: SilverPrice | null; // null: no price in the family's currency yet (a parent types one)
  jar: SilverJar | null; // null: no open jar (never started, or the coin was just bought)
  coins: SilverCoinView[]; ounces: number; coinsValue: MoneyView | null;
  wallet: MoneyView; pocketWeekly: MoneyView | null; weeksForOne: number | null;
  ounceGrams: string; note: string;
}

const post = <T,>(path: string, body: unknown) => call<T>(path, { method: "POST", body: JSON.stringify(body) });

export const silverApi = {
  mine: () => call<Silver>("/api/silver"),
  family: () => call<Silver[]>("/api/silver/family"),
  save: (amount: string) => post<Silver>("/api/silver/save", { amount }),
  takeBack: (amount: string) => post<Silver>("/api/silver/take-back", { amount }),
  bought: (memberId: string, paid: string) => post<Silver>(`/api/silver/${memberId}/bought`, { paid }),
  price: (perOunce: string) => post<SilverPrice>("/api/silver/price", { perOunce }),
};

/** "31 Dec" from the price's time. */
export function priceDay(asOf: string): string {
  return new Date(asOf).toLocaleDateString("en-GB", { day: "numeric", month: "short", timeZone: "Asia/Dubai" });
}
