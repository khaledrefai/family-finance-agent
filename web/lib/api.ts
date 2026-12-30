// Tiny typed wrapper around the core API. Types mirror the Java records in core/.
// Money is always in hundredths (amountMinor): 30000 = AED 300.00. The UI only formats it, never calculates.
// The family's currency (AED unless a parent changed it) comes from /api/me; aed() and cur() use it.

export type Role = "PARENT" | "CHILD";
export type RequestStatus = "PENDING" | "APPROVED" | "REJECTED" | "CANCELLED" | "BLOCKED";

export interface Me {
  memberId: string;
  displayName: string;
  role: Role;
  ageBand: string;
  familyId: string;
  familyName: string;
  currency: string; // ISO 4217, "AED" unless a parent changed it
  country: string; // ISO 3166 alpha-2, "AE" unless a parent changed it
  uaeFeatures: boolean; // false outside the UAE or not in dirhams: price search, outings, dinners and gold price are off
  setupDone: boolean; // false while a new family is still going through /setup
  demo: boolean; // the seeded demo family: only it ever sees the sample figures in lib/sample.ts
  feedbackAdmin?: boolean; // the app owner (FEEDBACK_ADMINS): can open the feedback results
  plan?: "FREE" | "PLUS"; // Family Plus brings voice chat; the demo family is always PLUS
}

export interface SpendingRequest {
  id: string;
  requesterId: string;
  kind: "SPEND" | "ASK_TO_BUY" | "CHALLENGE" | "REWARD";
  title: string;
  amountMinor: number;
  currency: string;
  category?: string;
  productUrl?: string; // the shop's page, from a price comparison (nobody pastes links)
  status: RequestStatus;
  agentSummary?: string;
  createdAt: string;
  // A parent's list only: for a child's waiting request, whose demo money pays on a yes ("Layla's wallet"); null = a parent pays
  childPays?: string | null;
  // The price comparison offer it was made from: shop, price, delivery, total, when checked
  offer?: {
    store: string; price: string; delivery: string | null; total: string; source: "LIVE" | "CACHE" | "SEEDED";
    verified: boolean; checkedAt: string; offersCompared: number;
    product?: string; // the shop's full title (the request's title is a short name)
  } | null;
}

export interface MemberView {
  id: string;
  displayName: string;
  role: Role;
  ageBand: string;
  username: string | null; // a child's login name, only sent to parents
}

const TOKEN_KEY = "ffa.token";

export function getToken(): string | null {
  try {
    return sessionStorage.getItem(TOKEN_KEY);
  } catch {
    return null;
  }
}

export function setToken(token: string | null) {
  try {
    if (token) sessionStorage.setItem(TOKEN_KEY, token);
    else sessionStorage.removeItem(TOKEN_KEY);
  } catch {
    /* private mode: stay logged in for this page only */
  }
}

export class ApiError extends Error {
  constructor(public status: number, message: string) {
    super(message);
  }
}

// No call waits forever: the web server gives up on the core or the agents after 60 seconds, so after a bit more
// than that the browser stops waiting too and the screen can say so.
const CALL_TIMEOUT_MS = 65_000;

export async function call<T>(path: string, init: RequestInit = {}): Promise<T> {
  const token = getToken();
  let res: Response;
  const signal = init.signal ?? AbortSignal.timeout(CALL_TIMEOUT_MS);
  try {
    res = await fetch(path, {
      ...init,
      signal,
      headers: {
        "Content-Type": "application/json",
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
        ...init.headers,
      },
    });
  } catch (err) {
    if ((err as Error)?.name === "TimeoutError") {
      throw new ApiError(0, "This is taking too long. Try again in a moment.");
    }
    // The browser says "Failed to fetch" here, which means nothing to a family member.
    throw new ApiError(0, "Can't connect right now. Check your internet and try again.");
  }
  if (!res.ok) {
    const body = await res.json().catch(() => ({}));
    // Only plain-sentence details are shown; validation lists and server errors get a fixed line.
    const detail = typeof body.detail === "string" && res.status < 500 ? body.detail : null;
    throw new ApiError(res.status, detail ?? "Something went wrong on our side. Try again in a moment.");
  }
  return res.status === 204 ? (undefined as T) : res.json();
}

export const api = {
  login: (username: string, password: string) =>
    call<{ accessToken: string; role: Role }>("/api/auth/login", {
      method: "POST",
      body: JSON.stringify({ username, password }),
    }),
  me: async () => {
    const who = await call<Me>("/api/me");
    setFamilyCurrency(who.currency, who.uaeFeatures);
    return who;
  },
  members: () => call<MemberView[]>("/api/family/members"),
  setKidPassword: (id: string, password: string) =>
    call<void>(`/api/family/members/${id}/password`, { method: "PUT", body: JSON.stringify({ password }) }),
  requests: () => call<SpendingRequest[]>("/api/requests"),
  createRequest: (title: string, amountMinor: number) =>
    call<SpendingRequest>("/api/requests", {
      method: "POST",
      body: JSON.stringify({ kind: "SPEND", title, amountMinor }),
    }),
  // Ask for one offer of a price comparison: the core takes the title, total and shop from it, not from here
  requestOffer: (comparisonId: string, offerKey: string, title: string) =>
    call<SpendingRequest>("/api/requests", {
      method: "POST",
      body: JSON.stringify({ kind: "ASK_TO_BUY", title, amountMinor: 0, comparisonId, offerKey }),
    }),
  decide: (id: string, decision: "approve" | "reject") =>
    call<SpendingRequest>(`/api/requests/${id}/${decision}`, { method: "POST" }),
};

// One step an agent took to answer: which agent or tool, what it was asked, and what it found.
export interface AgentStep {
  agent: string; // Bookkeeper, Gatekeeper, Shopper, Planner, Core (a money engine lookup) or Router (AI off)
  tool: string;
  said: string;
  result: string;
  ok: boolean;
  changes: boolean; // saved a draft or logged something; a draft still needs a parent's tap
  refs?: string[]; // payments this step recorded, which the parent can undo
}

export interface ChatReply {
  agent: string;
  reply: string;
  steps: AgentStep[];
  planned: boolean; // true: the AI chose the steps; false: the keyword router picked one agent
}

// The weekly money check: what it proposes, for a parent's tap
export interface Proposal {
  id: string;
  kind: "NOTE" | "BUDGET" | "NUDGE";
  title: string;
  body: string;
  why: string[];
  link: string | null;
  childId: string | null;
  childName: string | null;
  childMessage: string | null;
  status: "PROPOSED" | "APPROVED" | "DISMISSED";
  createdAt: string;
  decidedBy: string | null;
  decidedAt: string | null;
  triggeredBy: "SCHEDULE" | "MESSAGE" | "EVENT" | null;
}

export interface CheckResult {
  summary: string;
  proposals: Proposal[];
  factsChecked: number;
  aiChose: boolean;
}

// "What the agents did": one run, with every call it made to the core
export interface AgentRun {
  id: string;
  agent: string;
  triggeredBy: string | null;
  status: "RUNNING" | "SUCCEEDED" | "FAILED";
  inputSummary: string | null;
  outputSummary: string | null;
  model: string | null;
  llmUsed: boolean | null;
  fallbackReason: string | null;
  latencyMs: number | null;
  inputTokens: number | null;
  outputTokens: number | null;
  startedAt: string;
  finishedAt: string | null;
  calls: { tool: string; changesState: boolean; status: string; httpStatus: number | null; at: string }[];
}

export const agentsApi = {
  runs: (limit = 30) => call<AgentRun[]>(`/api/agent-runs?limit=${limit}`),
  proposals: (all = false) => call<Proposal[]>(`/api/agent-proposals${all ? "?all=true" : ""}`),
  approve: (id: string) => call<Proposal>(`/api/agent-proposals/${id}/approve`, { method: "POST" }),
  dismiss: (id: string) => call<Proposal>(`/api/agent-proposals/${id}/dismiss`, { method: "POST" }),
};

// The agent service (Python). It calls the core with the same token, so it can't do more than the member can.
export const agent = {
  chat: (message: string) =>
    call<ChatReply>("/agent/chat", { method: "POST", body: JSON.stringify({ message }) }),
  // Run the weekly money check now (it also runs by itself every Sunday morning)
  check: () => call<CheckResult>("/agent/check", { method: "POST", body: JSON.stringify({ trigger: "MESSAGE" }) }),
  nudge: () => call<{ nudge: string | null }>("/agent/nudge"),
};

// ------------------------------------------------------------------ the family's currency

const CURRENCY_KEY = "ffa.currency";
export const PLACE_EVENT = "ffa-place"; // sent when the family's currency or UAE features change
let familyCurrency = "AED";
let familyUae = true;
try {
  const saved = typeof sessionStorage === "undefined" ? null : sessionStorage.getItem(CURRENCY_KEY);
  if (saved) [familyCurrency, familyUae] = [saved.slice(0, 3), saved.slice(4) !== "0"];
} catch {
  // no storage: AED until /api/me answers
}

export function setFamilyCurrency(code: string, uae = true) {
  const changed = familyCurrency !== (code || "AED").trim() || familyUae !== uae;
  familyCurrency = (code || "AED").trim();
  familyUae = uae;
  if (changed && typeof window !== "undefined") window.dispatchEvent(new Event(PLACE_EVENT));
  try {
    sessionStorage.setItem(CURRENCY_KEY, `${familyCurrency}:${uae ? "1" : "0"}`);
  } catch {
    // ignore
  }
}

// "AED", "GBP"... the family's currency code, for labels like "Amount (AED)".
export function cur() {
  return familyCurrency;
}

// True for UAE families paying in dirhams: price search, outings, weekly dinners and the daily gold price work.
export function uaeFeatures() {
  return familyUae;
}

export function formatMoney(minor: number, currency = familyCurrency) {
  return `${currency} ${(minor / 100).toFixed(2)}`;
}

// "AED 34,500" or "AED 12.50" (in the family's currency). Formatting only; the figure comes from the core or the sample data.
export function aed(minor: number, { cents = false }: { cents?: boolean } = {}) {
  const value = Math.abs(minor) / 100;
  const text = value.toLocaleString("en-US", {
    minimumFractionDigits: cents ? 2 : 0,
    maximumFractionDigits: cents ? 2 : 0,
  });
  return `${minor < 0 ? "−" : ""}${familyCurrency} ${text}`;
}

// The same, without the currency, for chart labels where the currency is said once above.
export function plain(minor: number) {
  const text = (Math.abs(minor) / 100).toLocaleString("en-US", { maximumFractionDigits: 0 });
  return `${minor < 0 ? "−" : ""}${text}`;
}

// Claude and ChatGPT: the /connect page (OAuth sign-in, the core is the server) and the family's connected apps
export interface ConnectedApp {
  id: string;
  app: string; // the assistant's own name, as it registered ("Claude", "ChatGPT")
  memberId: string;
  memberName: string;
  connectedAt: string;
  lastUsedAt: string;
}

export const connectApi = {
  client: (clientId: string, redirectUri: string) =>
    call<{ clientId: string; clientName: string }>(
      `/api/oauth/client?client_id=${encodeURIComponent(clientId)}&redirect_uri=${encodeURIComponent(redirectUri)}`),
  approve: (body: { clientId: string; redirectUri: string; codeChallenge: string; codeChallengeMethod: string; state: string | null }) =>
    call<{ redirect: string }>("/api/oauth/authorize", { method: "POST", body: JSON.stringify(body) }),
  connections: () => call<ConnectedApp[]>("/api/oauth/connections"),
  disconnect: (id: string) => call<void>(`/api/oauth/connections/${id}`, { method: "DELETE" }),
};
