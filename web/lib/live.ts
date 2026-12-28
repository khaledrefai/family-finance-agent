"use client";

// Real figures from the core's money engine (week 2), turned into the same shapes the screens already
// draw from lib/sample.ts. Each hook starts with the sample figures and swaps in the family's own as
// soon as the core answers, so a screen never shows an empty state while it loads, and `live` says
// which one is on screen (the "Sample figures" note only shows when it is false).
// Nothing here works out money: every amount and share is the engine's, the code only reshapes it.

import { useCallback, useEffect, useState } from "react";
import { ApiError, call, getToken, cur } from "./api";
import * as sample from "./sample";

// ---------------------------------------------------------------- what the core sends (mirrors core/ records)

export interface MoneyView {
  minor: number;
  currency: string;
  text: string;
}

interface PlanLine {
  label: string;
  amount: MoneyView;
  note?: string | null;
}

interface Section {
  total: MoneyView;
  lines: PlanLine[];
}

interface Upcoming {
  commitmentId: string | null;
  name: string;
  dueOn: string;
  daysLeft: number;
  amount: MoneyView;
  state: "FROM_PAY" | "RESERVED" | "SHORT";
  shortBy: MoneyView | null;
  label: string | null;
}

export interface DueView { name: string; on: string; amount: MoneyView; note: string | null; commitmentId: string | null }

export interface PayPending { incomeId: string; name: string; on: string; amount: MoneyView }

export interface Cashflow {
  monthLabel: string;
  income: Section;
  commitments: Section;
  everyday: Section;
  free: MoneyView;
  saving: Section;
  spare: MoneyView;
  steps: { label: string; amount: MoneyView; fromBp: number; toBp: number; kind: string }[];
  untilNextIncome: {
    nextIncomeOn: string | null; nextIncomeLabel: string | null; free: MoneyView; why: PlanLine[];
    /** Pay that has come but isn't in the typed balance yet: still added until a parent says it's in. */
    payPending?: PayPending[];
    /** While pay is pending: what is free until the next pay day once it lands. `free` is then capped at the money there now. */
    freeAfterPay?: MoneyView | null;
    /** What comes out of the money in hand before the next pay; a bill with commitmentId can be marked paid. */
    dues?: DueView[];
    /** A pay a parent said is in while every balance was typed before it: ask for today's balance. */
    typedBeforePay?: string | null;
  };
  nextCommitment: Upcoming | null;
  upcoming: Upcoming[];
  months: { month: string; label: string; free: MoneyView; spare: MoneyView; shareOfMax: number; tight: boolean; negative: boolean }[];
  notes: string[];
}

export interface CardBill {
  statementOn: string;
  dueOn: string;
  bill: MoneyView;
  freeByDue: MoneyView;
  ok: boolean;
  shortBy: MoneyView;
}

export interface Account {
  id: string;
  kind: sample.AccountKind;
  label: string;
  last4: string | null;
  ownerName: string | null;
  balance: MoneyView;
  asOf: string;
  savings: boolean;
  limit: MoneyView | null;
  usedPercent: number;
  statementDay: number | null;
  dueDay: number | null;
  bill: CardBill | null;
  // Bank and cash: the balance last typed, and what payments and moves recorded since changed it by
  // (balance is the running balance, typed + sinceTyped). Null sinceTyped for a card.
  typed?: MoneyView | null;
  sinceTyped?: MoneyView | null;
}

export interface CardCheck {
  accountId: string;
  card: string;
  dueOn: string;
  billWith: MoneyView;
  freeByDue: MoneyView;
  fits: boolean;
  shortBy: MoneyView;
  line: string;
}

interface Bucket {
  kind: string;
  label: string;
  about: string;
  shareBp: number;
  amount: MoneyView;
  fromBp: number;
  toBp: number;
  needed: MoneyView | null;
  items: { label: string; amount: MoneyView; shareBp: number; tierLabel: string | null; note: string | null }[];
}

export interface Buckets {
  planId: string | null;
  status: "DRAFT" | "ACTIVE" | "ARCHIVED" | null;
  proposedBy: "PLANNER" | "ENGINE" | "PARENT";
  month: string;
  income: MoneyView;
  buckets: Bucket[];
  warnings: string[];
}

export interface Goal {
  id: string;
  name: string;
  tier: string;
  target: MoneyView;
  saved: MoneyView;
  percent: number;
  monthly: MoneyView | null;
  targetDate: string | null;
  fullBy: string | null;
}

export interface PlanOptions {
  goalId: string;
  goalName: string;
  target: MoneyView;
  options: { id: string; name: string; monthly: MoneyView; readyMonth: string; meetsDate: boolean; fits: boolean; tightestMonth: string; spareInTightest: MoneyView; monthsShort: number; monthsChecked: number }[];
  recommended: string | null;
  recommendedReason: string | null;
}

export interface Assessment {
  amount: MoneyView;
  verdict: "FITS" | "TIGHT" | "DOES_NOT_FIT";
  freeUntilPay: MoneyView | null;
  nextIncomeOn: string | null;
  freeAfter: MoneyView | null;
  nextCommitment: string | null;
  needsParent: boolean;
  approvalLimit: MoneyView | null;
  // jar: what the goal jar it was saved for pays first (jarName "Headphones"), null when no goal matches
  kid: {
    name: string; wallet: MoneyView; walletCovers: boolean; walletAfter: MoneyView; jarName: string | null; jar: MoneyView | null;
    /** The price in weeks of the kid's own pocket money (core: AffordabilityService.KidSide); null with no pocket money set. */
    pocketWeekly?: MoneyView | null; weeksOfPocket?: number | null; weeksToSave?: number | null;
  } | null;
  blocked: boolean;
  rules: RuleCheck | null;
  card: CardCheck | null;
  facts: string[];
}

// ---------------------------------------------------------------- week 4: family rules, budgets, ways to save

export type RuleOutcome = "OK" | "NEEDS_PARENT" | "BLOCKED";

export interface RuleCheck {
  outcome: RuleOutcome;
  hits: { ruleId: string; kind: string; rule: string; outcome: RuleOutcome; detail: string }[];
}

export interface FamilyRule {
  id: string;
  kind: "BLOCK_CATEGORY" | "BLOCK_ALLERGEN" | "APPROVAL_LIMIT" | "CATEGORY_LIMIT" | "MONTHLY_CAP";
  kindLabel: string;
  status: "DRAFT" | "ACTIVE" | "ARCHIVED";
  said: string | null;
  label: string;
  forChildName: string | null;
  limit: MoneyView | null;
  draftedBy: "LLM" | "RULES" | "PARENT" | null;
  chips: string[];
  replaces: string[];
}

export interface BudgetLine {
  category: string;
  label: string;
  limit: MoneyView;
  spent: MoneyView;
  percent: number;
  left: MoneyView;
  over: MoneyView;
  usual: MoneyView | null;
  state: "OK" | "ABOVE_USUAL" | "HEADING_OVER" | "OVER";
  alert: string | null;
  fillBp: number;
  pastBp: number;
}

export interface BudgetMonth {
  monthLabel: string;
  daysLeft: number;
  limit: MoneyView;
  spent: MoneyView;
  lines: BudgetLine[];
  alerts: BudgetLine[];
}

// A saved payment as the edit screen shows it (GET /api/payments/{id}). move: a move between the family's own boxes.
// fullEdit false: read from a statement or receipt, so only its budget and shop can change. canDelete: typed in.
export interface EditablePayment {
  id: string;
  move: boolean;
  occurredOn: string;
  amount: MoneyView;
  category: string;
  categoryLabel: string;
  description: string;
  merchant: string | null;
  paidFromAccountId: string | null;
  transferToAccountId: string | null;
  source: string;
  fullEdit: boolean;
  canDelete: boolean;
  billPaid: string | null;
}

export interface PocketKid {
  memberId: string;
  name: string;
  weekly: MoneyView | null;
  balance: MoneyView;
}

// The core's payment categories (AccountService.CATEGORIES) with the words a parent sees
export const PAYMENT_CATEGORIES: { key: string; label: string }[] = [
  { key: "GROCERIES", label: "Groceries" }, { key: "EATING_OUT", label: "Eating out" }, { key: "ENTERTAINMENT", label: "Entertainment" },
  { key: "TRANSPORT", label: "Transport" }, { key: "SHOPPING", label: "Shopping" }, { key: "HOTEL", label: "Hotel" },
  { key: "HEALTH", label: "Health" }, { key: "HOME", label: "Home" },
  { key: "PARENTS_POCKET", label: "Parents' pocket money" }, { key: "CHARITY", label: "Charity" }, { key: "DEBT", label: "Paying off a debt" },
  { key: "OTHER", label: "Other" },
];

// Every payment in one budget's bar for a month (GET /api/budgets/{category}/spending): the core adds them up
export interface BudgetSpend {
  id: string | null; // null: a bill marked paid with no payment saved behind it (nothing to change)
  on: string;
  shop: string | null;
  description: string;
  amount: MoneyView;
  who: string | null;
  source: string; // "Receipt", "Statement", "Typed in", "Demo sample", "…, receipt added"
  paidFrom: string | null;
  items: { description: string; amount: MoneyView; credit: boolean }[];
}

export interface BudgetSpending {
  budget: boolean; // false: a category with no monthly budget (charity, pocket money, ...) or the bills marked paid
  category: string;
  label: string;
  month: string;
  monthLabel: string;
  running: boolean;
  limit: MoneyView;
  spent: MoneyView;
  left: MoneyView;
  over: MoneyView;
  count: number;
  spends: BudgetSpend[];
}

export interface WaysToSave {
  month: string;
  monthLabel: string;
  tips: { key: string; title: string; text: string; writtenBy: "LLM" | "RULES" | "ENGINE"; facts: string[]; why: { label: string; value: string }[] }[];
  hidden: number;
  needsWords: boolean;
}

/** GET /api/budgets/all-out: everything the parents paid out in a month, budgets or not. Totals are the core's. */
export interface AllOut {
  month: string;
  monthLabel: string;
  running: boolean;
  total: MoneyView;
  inBudgets: MoneyView;
  budgeted: MoneyView;
  outsideBudgets: MoneyView;
  bills: MoneyView;
  groups: { category: string; label: string; spent: MoneyView; count: number; budget: boolean; limit: MoneyView | null; sharePercent: number }[];
}

export const rulesApi = {
  list: () => call<FamilyRule[]>("/api/rules"),
  // Turning a rule on or off is a parent's tap here; the core refuses it from an agent.
  confirm: (id: string) => call<FamilyRule>(`/api/rules/${id}/confirm`, { method: "POST" }),
  off: (id: string) => call<void>(`/api/rules/${id}/off`, { method: "POST" }),
};

// Planned, spent and left for each money bucket this month, with its budgets underneath (GET /api/budgets/by-bucket).
// spent is null for a bucket that keeps money rather than spends it (goals, set aside for investing).
// planned is null on a row of spending with no budget. Every number is the core's.
export interface BucketSpendRow {
  category: string | null; label: string; planned: MoneyView | null; spent: MoneyView;
  left: MoneyView | null; over: MoneyView | null; percent: number; note: string | null;
}
export interface BucketSpend {
  kind: string; label: string; planned: MoneyView; spent: MoneyView | null; left: MoneyView | null;
  over: MoneyView | null; percent: number; note: string | null; rows: BucketSpendRow[];
}
export interface BucketSpendTable {
  monthLabel: string; confirmed: boolean; planned: MoneyView; spent: MoneyView; left: MoneyView; buckets: BucketSpend[];
}

export const advice = {
  budgets: () => call<BudgetMonth>("/api/budgets"),
  byBucket: () => call<BucketSpendTable>("/api/budgets/by-bucket"),
  allOut: () => call<AllOut>("/api/budgets/all-out"),
  spending: (category: string, month?: string | null) =>
    call<BudgetSpending>(`/api/budgets/${encodeURIComponent(category)}/spending${month ? `?month=${month}` : ""}`),
  // The agent writes this month's words once (Claude, checked against the engine's numbers); if the agent
  // service can't answer, the core's own card is shown.
  waysToSave: () => call<WaysToSave>("/agent/ways-to-save", { method: "POST" }).catch(() => call<WaysToSave>("/api/ways-to-save")),
  dismiss: (key: string) => call<WaysToSave>(`/api/ways-to-save/${key}/dismiss`, { method: "POST" }),
  snooze: (key: string) => call<WaysToSave>(`/api/ways-to-save/${key}/snooze`, { method: "POST" }),
};

// ---------------------------------------------------------------- week 3: documents, findings, gold, wealth

export interface DocLine {
  no: number;
  date: string | null;
  description: string;
  amount: MoneyView;
  credit: boolean;
  category: string | null;
  status: "NEW" | "ALREADY_LOGGED" | "ITEM";
  matchNote: string | null;
  possibleDuplicate: boolean;
}

export interface Doc {
  id: string;
  kind: "RECEIPT" | "INVOICE" | "BANK_STATEMENT" | "CARD_STATEMENT";
  fileName: string;
  contentType: string;
  status: "UPLOADED" | "EXTRACTED" | "CONFIRMED" | "FAILED";
  uploadedAt: string;
  uploadedBy: string;
  accountId: string | null;
  accountLabel: string | null;
  accountLast4: string | null;
  matchReason: string | null;
  readBy: "LLM" | "RULES" | "PARENT" | null;
  merchant: string | null;
  date: string | null;
  total: MoneyView | null;
  category: string | null;
  closingBalance: MoneyView | null;
  note: string | null;
  matchedNote: string | null;
  counts: { lines: number; added: number; alreadyLogged: number; possibleDuplicates: number };
  newTotal: MoneyView;
  itemsTotal: MoneyView | null;
  lines: DocLine[];
  summary: string;
}

export interface Finding {
  key: string;
  kind: "DUPLICATE" | "SUBSCRIPTION";
  title: string;
  detail: string;
  amount: MoneyView;
  facts: string[];
}

export type Purity = "24K" | "22K" | "21K" | "18K";

export interface GoldPrice {
  purity: Purity;
  perGram: MoneyView;
  asOf: string;
  source: string;
  seeded: boolean;
  typedByFamily: boolean;
}

export interface GoldHolding {
  id: string;
  description: string;
  grams: string;
  purity: Purity;
  paid: MoneyView;
  boughtOn: string;
  seller: string | null;
  bucket: "GOALS" | "INVEST_ASIDE";
  goalId: string | null;
  goalName: string;
  jewellery: boolean;
  value: MoneyView;
  belowPaid: boolean;
}

export interface Gold {
  value: MoneyView;
  paid: MoneyView;
  grams: { purity: Purity; grams: string; value: MoneyView }[];
  byGoal: { goalId: string; name: string; grams: string; value: MoneyView }[];
  holdings: GoldHolding[];
  prices: GoldPrice[];
  priceAsOf: string;
  priceSource: string;
  priceIsSample: boolean;
  makingNote: string;
}

export interface Wealth {
  total: MoneyView;
  owned: MoneyView;
  owed: MoneyView;
  asOf: string;
  steps: { label: string; amount: MoneyView; fromBp: number; toBp: number; kind: string; asOf: string | null; asOfLatest: string | null }[];
  note: string;
}

/** Sends a file as multipart (the browser sets the boundary), with the same error wording as `call`. */
async function upload(file: File, kind: string, accountId?: string): Promise<Doc> {
  const form = new FormData();
  form.append("file", file);
  form.append("kind", kind);
  if (accountId) form.append("accountId", accountId);
  const token = getToken();
  let res: Response;
  try {
    res = await fetch("/api/documents", { method: "POST", body: form, headers: token ? { Authorization: `Bearer ${token}` } : {} });
  } catch {
    throw new ApiError(0, "Can't connect right now. Check your internet and try again.");
  }
  if (!res.ok) {
    const body = await res.json().catch(() => ({}));
    const detail = typeof body.detail === "string" && res.status < 500 ? body.detail : null;
    throw new ApiError(res.status, detail ?? (res.status === 413 ? "That file is over 5 MB. Try a smaller photo." : "Something went wrong on our side. Try again in a moment."));
  }
  return res.json();
}

/** A demo file from the core, dated to match the seeded family, ready to upload like any other file. */
async function sampleFile(name: "receipt" | "statement"): Promise<File> {
  const token = getToken();
  const res = await fetch(`/api/documents/samples/${name}`, { headers: token ? { Authorization: `Bearer ${token}` } : {} });
  if (!res.ok) throw new ApiError(res.status, "Couldn't get the demo file. Try again in a moment.");
  const text = await res.text();
  return name === "receipt"
    ? new File([text], "carrefour-receipt.txt", { type: "text/plain" })
    : new File([text], "visa-statement.csv", { type: "text/csv" });
}

export const docs = {
  list: () => call<Doc[]>("/api/documents"),
  get: (id: string) => call<Doc>(`/api/documents/${id}`),
  upload,
  sampleFile,
  // The Bookkeeper agent reads the file into a draft. Nothing counts until a parent confirms.
  read: (id: string) => call<{ documentId: string | null; status: Doc["status"] | null; reply: string }>(`/agent/documents/${id}/read`, { method: "POST" }),
  confirm: (id: string, body: { accountId?: string; category?: string; updateBalance?: boolean }) =>
    call<Doc>(`/api/documents/${id}/confirm`, { method: "POST", body: JSON.stringify(body) }),
  discard: (id: string) => call<void>(`/api/documents/${id}/discard`, { method: "POST" }),
  findings: () => call<Finding[]>("/api/findings"),
  decide: (key: string, action: "DUPLICATE" | "KEEP" | "ADD" | "IGNORE") =>
    call<Finding[]>("/api/findings/decide", { method: "POST", body: JSON.stringify({ key, action }) }),
};

export const goldApi = {
  get: () => call<Gold>("/api/gold"),
  log: (body: { description?: string; grams: string; purity: Purity; paid: string; boughtOn?: string; seller?: string; goalId?: string; bucket?: string; jewellery?: boolean }) =>
    call<GoldHolding>("/api/gold", { method: "POST", body: JSON.stringify(body) }),
  setPrice: (purity: Purity, perGram: string) => call<GoldPrice>("/api/gold/price", { method: "POST", body: JSON.stringify({ purity, perGram }) }),
  wealth: () => call<Wealth>("/api/wealth"),
};

/** GET /api/overview: the big picture on Today. Every figure and the next step are worked out by the core. */
export interface Overview {
  hasBalance: boolean;
  have: MoneyView;
  owedOnCards: MoneyView;
  cards: number;
  paidOut: MoneyView;
  outsideBudgets: MoneyView;
  spent: MoneyView;
  budgeted: MoneyView;
  spentPercent: number;
  overBudget: boolean;
  saved: MoneyView;
  savedTarget: MoneyView;
  savedPercent: number;
  goals: number;
  next: { kind: string; title: string; text: string; button: string | null; href: string | null; tone: "bad" | "warn" | "ok" };
}

export const core = {
  overview: () => call<Overview>("/api/overview"),
  cashflow: () => call<Cashflow>("/api/plan/cashflow"),
  /** "Yes, it's in": this pay day's money has reached the account, so the balance already holds it. */
  /** {@code accountId}: where it landed, to add it to that running balance; left out = the typed balance holds it. */
  payArrived: (incomeId: string, on: string, accountId?: string) =>
    call<Cashflow>(`/api/plan/income/${incomeId}/arrived`, { method: "POST", body: JSON.stringify({ on, accountId }) }),
  /** A bill payment is done (today, or early). {@code accountId}: paid from there, so it comes off that balance. */
  billPaid: (commitmentId: string, dueOn: string, accountId?: string) =>
    call<Cashflow>(`/api/plan/commitments/${commitmentId}/paid`, { method: "POST", body: JSON.stringify({ dueOn, accountId }) }),
  billUnpaid: (commitmentId: string, dueOn: string) =>
    call<Cashflow>(`/api/plan/commitments/${commitmentId}/paid?dueOn=${dueOn}`, { method: "DELETE" }),
  accounts: () => call<Account[]>("/api/accounts"),
  // The family's cash box, made empty if there is none yet (a family set up with no cash on hand has none)
  cashBox: () => call<Account>("/api/accounts/cash", { method: "POST" }),
  // The kids a parent can give pocket money to, with their weekly amount from the plan and their wallet now
  pocketKids: () => call<PocketKid[]>("/api/pocket-money"),
  buckets: () => call<Buckets>("/api/plan/buckets"),
  confirmBuckets: () => call<Buckets>("/api/plan/buckets/confirm", { method: "POST" }),
  goals: () => call<Goal[]>("/api/plan/goals"),
  options: (goalId: string) => call<PlanOptions>("/api/plan/options", { method: "POST", body: JSON.stringify({ goalId }) }),
  setPace: (goalId: string, monthly: string) =>
    call<Goal>(`/api/plan/goals/${goalId}/pace`, { method: "POST", body: JSON.stringify({ monthly }) }),
  cardCheck: (accountId: string, amount: string) =>
    call<CardCheck>(`/api/accounts/${accountId}/card-check?amount=${encodeURIComponent(amount)}`),
  assess: (amount: string, requesterId?: string, paidFromAccountId?: string, title?: string, category?: string) =>
    call<Assessment>("/api/requests/assess", { method: "POST", body: JSON.stringify({ amount, requesterId, paidFromAccountId, title, category }) }),
  setBalance: (accountId: string, balance: string) =>
    call<Account>(`/api/accounts/${accountId}/balance`, { method: "POST", body: JSON.stringify({ balance }) }),
  // transferToAccountId: a move between the family's own boxes (cash out of the bank, a card bill paid). Never spending.
  // Pocket money: category POCKET_MONEY with forMemberId (the child); the core also puts it in the child's wallet
  pay: (body: { amount: string; description?: string; merchant?: string; category?: string; paidFromAccountId: string; occurredOn?: string; transferToAccountId?: string; forMemberId?: string }) =>
    // warning: the payment is more than the account or card had left; it is still recorded.
    // billPaid: the bill this payment pays (rent, DEWA...), now marked paid so the plan doesn't take it off again
    call<{ id: string; paidFrom: string; amount: MoneyView; leftBefore: MoneyView | null; warning: string | null; description: string;
      billPaid?: string | null }>(
      "/api/payments", { method: "POST", body: JSON.stringify(body) }),
  // A saved payment for the edit screen (Add spending ?edit=<id>), and the correction (only the fields sent change)
  payment: (id: string) => call<EditablePayment>(`/api/payments/${id}`),
  changePayment: (id: string, body: { amount?: string; description?: string; merchant?: string; category?: string; paidFromAccountId?: string;
    occurredOn?: string; transferToAccountId?: string }) =>
    call<{ id: string; paidFrom: string; amount: MoneyView; category: string; warning: string | null; billPaid?: string | null }>(
      `/api/payments/${id}`, { method: "PATCH", body: JSON.stringify(body) }),
  // Takes back a payment a parent typed in (Add spending, or told in Chat)
  undoPayment: (id: string) => call<void>(`/api/payments/${id}`, { method: "DELETE" }),
};

// ---------------------------------------------------------------- one hook per screen's data

/** Starts with `fallback`, then shows the core's answer. Keeps the sample if the core can't answer. */
export function useLive<T>(load: () => Promise<T>, fallback: T, enabled = true) {
  const [data, setData] = useState<T>(fallback);
  const [live, setLive] = useState(false);
  const reload = useCallback(async () => {
    try {
      setData(await load());
      setLive(true);
    } catch {
      /* the sample stays on screen, labelled as sample */
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);
  useEffect(() => {
    if (enabled) reload();
  }, [enabled, reload]);
  return { data, live, reload, setData };
}

export function useMoney(enabled = true) {
  const { data, live, reload } = useLive(async () => fromCashflow(await core.cashflow()), {
    monthly: sample.monthly,
    cashflow: sample.cashflow,
    bills: sample.bills as Bill[],
    raw: null as Cashflow | null,
  }, enabled);
  return { ...data, live, reload };
}

export function useAccounts(enabled = true) {
  const { data, live } = useLive(async () => (await core.accounts()).map(fromAccount), sample.accounts as AccountRow[], enabled);
  return { accounts: data, live };
}

export function useBuckets(enabled = true) {
  return useLive(async () => fromBuckets(await core.buckets()), sample.buckets as BucketsView, enabled);
}

// ---------------------------------------------------------------- core shape -> screen shape

export type Bill = { name: string; due: string; amountMinor: number; state: "reserved" | "short"; daysLeft?: number };
export type AccountRow = (typeof sample.accounts)[number];
export type BucketsView = Omit<typeof sample.buckets, "list"> & {
  list: { id: string; name: string; color: string; amountMinor: number; percent: number; from: number; to: number; about: string; optional?: boolean; items: { label: string; amountMinor: number; share: number; tier?: sample.Tier; note?: string }[] }[];
  proposedBy?: string;
  warnings?: string[];
};

const DAY = new Intl.DateTimeFormat("en-GB", { weekday: "short", day: "numeric", month: "short", timeZone: "UTC" });
const DAY_MONTH = new Intl.DateTimeFormat("en-GB", { day: "numeric", month: "short", timeZone: "UTC" });
const LONG = new Intl.DateTimeFormat("en-GB", { weekday: "long", day: "numeric", month: "long", timeZone: "UTC" });
const DAY_LONG_MONTH = new Intl.DateTimeFormat("en-GB", { day: "numeric", month: "long", timeZone: "UTC" });

/** "2026-11-13" -> "Fri 13 Nov". Dates from the core are plain days, so they are read as UTC. */
export const day = (iso: string) => DAY.format(new Date(iso + "T00:00:00Z")).replace(",", "");
export const dayMonth = (iso: string) => DAY_MONTH.format(new Date(iso + "T00:00:00Z"));
export const longDay = (iso: string) => LONG.format(new Date(iso + "T00:00:00Z")).replace(",", "");
export const dayLongMonth = (iso: string) => DAY_LONG_MONTH.format(new Date(iso + "T00:00:00Z"));

const KIND_TO_BAR: Record<string, string> = { total: "total", s1: "s1", s2: "s2", s3: "s3" };

export function fromCashflow(cf: Cashflow) {
  const savingNames = cf.saving.lines.map((l) => `${l.label.toLowerCase()} ${l.amount.text.replace(`${cur()} `, "")}`);
  const savingLabel = savingNames.length ? `Saving: ${savingNames.join(" and ")}` : "Saving for goals";
  const monthly: typeof sample.monthly = {
    month: cf.monthLabel,
    incomeMinor: cf.income.total.minor,
    income: cf.income.lines.map((l) => ({ label: l.label, amountMinor: l.amount.minor })),
    commitmentsMinor: cf.commitments.total.minor,
    commitments: cf.commitments.lines.map((l) => ({ label: l.label, amountMinor: l.amount.minor })),
    everydayMinor: cf.everyday.total.minor,
    freeMinor: cf.free.minor,
    savingMinor: cf.saving.total.minor,
    savingLabel,
    spareMinor: cf.spare.minor,
    freeUntilPaydayMinor: cf.untilNextIncome.free.minor,
    payday: cf.untilNextIncome.nextIncomeOn ? longDay(cf.untilNextIncome.nextIncomeOn) : "",
    steps: cf.steps.map((s) => ({
      label: s.kind === "s3" ? savingLabel : s.label,
      amountMinor: s.amount.minor,
      from: s.fromBp / 100,
      to: s.toBp / 100,
      kind: KIND_TO_BAR[s.kind] ?? "total",
    })),
  };
  const cashflow: typeof sample.cashflow = {
    note: cf.notes[0] ?? "",
    months: cf.months.map((m) => ({ m: m.label, freeMinor: m.free.minor, share: m.shareOfMax, tight: m.tight })),
  };
  const bills: Bill[] = cf.upcoming.map((u) => ({
    name: u.label ? `${u.name}, ${u.label.toLowerCase()}` : u.name,
    due: day(u.dueOn),
    amountMinor: u.state === "SHORT" && u.shortBy ? u.shortBy.minor : u.amount.minor,
    state: u.state === "SHORT" ? "short" : "reserved",
    daysLeft: u.daysLeft,
  }));
  return { monthly, cashflow, bills, raw: cf };
}

export function fromAccount(a: Account): AccountRow {
  const card = a.kind === "CREDIT_CARD";
  return {
    id: a.id,
    kind: a.kind,
    label: a.label,
    last4: a.last4 ?? undefined,
    owner: a.ownerName ?? "Family",
    balanceMinor: card ? -a.balance.minor : a.balance.minor,
    asOf: dayMonth(a.asOf),
    limitMinor: a.limit?.minor,
    usedShare: card ? a.usedPercent : undefined,
    statementDay: a.statementDay ?? undefined,
    dueDay: a.dueDay ?? undefined,
    bill: a.bill
      ? { soFarMinor: a.bill.bill.minor, due: dayLongMonth(a.bill.dueOn), freeByDueMinor: a.bill.freeByDue.minor, ok: a.bill.ok }
      : undefined,
    savings: a.savings,
    typedMinor: card ? undefined : a.typed?.minor,
    sinceTypedMinor: card ? undefined : a.sinceTyped?.minor,
  };
}

export const BUCKET_STYLE: Record<string, { id: string; color: string; optional?: boolean }> = {
  COMMITMENTS: { id: "commitments", color: "var(--s1)" },
  EVERYDAY: { id: "everyday", color: "var(--s2)" },
  GOALS: { id: "goals", color: "var(--s3)" },
  INVEST_ASIDE: { id: "invest", color: "var(--s4)" },
  FUN: { id: "fun", color: "var(--s5)" },
  GIVING: { id: "giving", color: "var(--s6)", optional: true },
};

export function fromBuckets(b: Buckets): BucketsView {
  return {
    month: b.month,
    incomeMinor: b.income.minor,
    confirmed: b.status === "ACTIVE",
    proposedBy: b.proposedBy,
    warnings: b.warnings,
    tiers: sample.buckets.tiers,
    list: b.buckets.map((x) => ({
      ...BUCKET_STYLE[x.kind],
      name: x.label,
      amountMinor: x.amount.minor,
      percent: x.shareBp / 100,
      from: x.fromBp / 100,
      to: x.toBp / 100,
      about: x.about,
      items: x.items.map((it) => ({
        label: it.label,
        amountMinor: it.amount.minor,
        share: it.shareBp / 100,
        tier: (it.tierLabel ?? undefined) as sample.Tier | undefined,
        note: it.note ?? undefined,
      })),
    })),
  };
}

// ---------------------------------------------------------------- week 3 shapes

export type WealthView = typeof sample.wealth;

export function fromWealth(w: Wealth): WealthView {
  return {
    totalMinor: w.total.minor,
    asOf: dayMonth(w.asOf),
    steps: w.steps.map((s) => ({
      label: s.label,
      amountMinor: s.amount.minor,
      from: s.fromBp / 100,
      to: s.toBp / 100,
      kind: s.kind,
      asOf: !s.asOf ? "" : s.asOf === s.asOfLatest || !s.asOfLatest ? dayMonth(s.asOf) : `${dayMonth(s.asOf)} to ${dayMonth(s.asOfLatest)}`,
    })),
  };
}

export function useWealth(enabled = true) {
  const { data, live } = useLive(async () => fromWealth(await goldApi.wealth()), sample.wealth, enabled);
  return { wealth: data, live };
}

const TIME = new Intl.DateTimeFormat("en-GB", { day: "numeric", month: "short", hour: "2-digit", minute: "2-digit", hour12: false, timeZone: "Asia/Dubai" });
/** "2026-10-25T06:00:00Z" -> "25 Oct, 10:00" in UAE time. */
export const dayTime = (iso: string) => TIME.format(new Date(iso));

/** Plain words for a document's state, as the family sees it. */
export function docState(d: Doc): { label: string; tone: "good" | "wait" | "bad" | "muted" } {
  switch (d.status) {
    case "CONFIRMED":
      return { label: "Confirmed", tone: "good" };
    case "EXTRACTED":
      return { label: "Check and confirm", tone: "wait" };
    case "FAILED":
      return { label: "Couldn't read it", tone: "bad" };
    default:
      return { label: "Not read yet", tone: "muted" };
  }
}

export function docName(d: Doc) {
  if (d.kind === "RECEIPT" || d.kind === "INVOICE") return d.merchant ? `${d.merchant} receipt` : "Receipt";
  if (d.accountLabel) return `${d.accountLabel} statement`;
  return d.kind === "CARD_STATEMENT" ? "Card statement" : "Statement";
}

const mv = (minor: number): MoneyView => ({ minor, currency: "AED", text: aedText(minor) });
const aedText = (minor: number) =>
  `AED ${(minor / 100).toLocaleString("en-US", { minimumFractionDigits: minor % 100 ? 2 : 0, maximumFractionDigits: 2 })}`;

/** The mockup's gold figures in the core's shape, shown (labelled as sample) until the core answers. */
export const sampleGold: Gold = {
  value: mv(sample.gold.valueMinor),
  paid: mv(sample.gold.paidMinor),
  grams: sample.gold.totalGrams.map((g) => ({ purity: g.purity, grams: String(g.grams), value: mv(0) })),
  byGoal: [],
  holdings: sample.gold.purchases.map((p) => ({
    id: p.id, description: p.what, grams: String(p.grams), purity: p.purity, paid: mv(p.paidMinor), boughtOn: "", seller: p.shop,
    bucket: "GOALS", goalId: null, goalName: p.goal, jewellery: p.belowPaid, value: mv(p.valueMinor), belowPaid: p.belowPaid,
  })),
  prices: (["24K", "22K", "21K"] as const).map((p) => ({
    purity: p, perGram: mv(sample.gold.price[p]), asOf: "", source: sample.gold.priceSource, seeded: true, typedByFamily: false,
  })),
  priceAsOf: "",
  priceSource: sample.gold.priceSource,
  priceIsSample: true,
  makingNote: sample.gold.makingNote,
};

/** Where a saving pace does not fit: one month, several, or every month on the way. */
export function shortText(o: { tightestMonth: string; monthsShort: number; monthsChecked: number }) {
  if (o.monthsShort > 1 && o.monthsShort >= o.monthsChecked) return "Short every month.";
  if (o.monthsShort > 1) return `Short in ${o.monthsShort} months, most in ${o.tightestMonth}.`;
  return `Tight in ${o.tightestMonth}.`;
}

/** A goal's name in "Your … jar": "A scooter" -> "scooter", never "Your a scooter jar". */
export function jarLabel(name: string) {
  return name.replace(/^(a|an|the|my)\s+(?=\S)/i, "").toLowerCase();
}
