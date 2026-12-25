"use client";

// In-app feedback and the parents' short "would you pay?" interview. Types mirror FeedbackController in core/.
// Answers from the seeded demo family are saved but never counted in the results.

import { call, getToken } from "./api";

export interface InterviewAnswers {
  trackToday: string;
  hardestPart: string;
  mostUseful: string;
  wouldPay: "YES" | "MAYBE" | "NO";
  maxMonthlyAed: number;
  worthPayingFor: string;
  recommend: number;
  followUpOk: boolean;
}

export const EMPTY_ANSWERS: InterviewAnswers = {
  trackToday: "", hardestPart: "", mostUseful: "", wouldPay: "" as InterviewAnswers["wouldPay"], maxMonthlyAed: -1,
  worthPayingFor: "", recommend: -1, followUpOk: false,
};

export const TRACK_TODAY: [string, string][] = [
  ["BANK_APP", "My bank's app"],
  ["SPREADSHEET", "A spreadsheet"],
  ["OTHER_APP", "Another budgeting app"],
  ["NOTEBOOK", "Notebook or notes app"],
  ["IN_MY_HEAD", "In my head"],
  ["NOT_REALLY", "I don't really track it"],
];

export const MOST_USEFUL: [string, string][] = [
  ["KIDS_ASK", "Kids ask before they buy"],
  ["FREE_UNTIL_PAYDAY", "What's free until pay day"],
  ["RECEIPTS", "Reading receipts and statements"],
  ["PRICE_COMPARE", "Comparing prices"],
  ["DINNERS", "Weekly dinners and shopping list"],
  ["SUMMARY", "The monthly family summary"],
  ["GOALS", "Goals and savings buckets"],
  ["NOTHING_YET", "Nothing yet"],
];

export const PRICES: [number, string][] = [
  [0, "Free only"],
  [9, "AED 9"],
  [19, "AED 19"],
  [29, "AED 29"],
  [49, "AED 49+"],
];

// What a kid can pick as their favourite part (stored as `liked`)
export const KID_LIKES: [string, string][] = [
  ["GOAL_JAR", "My goal jar"],
  ["STARS", "Stars"],
  ["ASKING", "Asking my parents"],
  ["CAMEL", "The camel"],
  ["PRICES", "Finding prices"],
];

export interface DemoTesterSummary {
  interviews: number; wouldPay: Count[]; maxMonthlyAed: Count[]; payPlannedPriceOrMore: number;
  payPlannedPriceOrMorePercent: number; medianMaxMonthlyAed: number | null; nps: number | null;
  averageRecommend: number | null; trackToday: Count[]; mostUseful: Count[]; hardestParts: string[];
  worthPayingFor: string[]; followUpOk: number;
}

export interface Count { key: string; n: number; percent: number }
export interface FeedbackComment { at: string; role: "PARENT" | "CHILD"; rating: number; liked: string | null; comment: string; screen: string | null }
export interface FeedbackResults {
  families: number; interviews: number; wouldPay: Count[]; maxMonthlyAed: Count[];
  payPlannedPriceOrMore: number; payPlannedPriceOrMorePercent: number; plannedPriceAed: number;
  medianMaxMonthlyAed: number | null; nps: number | null; averageRecommend: number | null;
  trackToday: Count[]; mostUseful: Count[]; hardestParts: string[]; worthPayingFor: string[]; followUpOk: number;
  parentRatings: number; parentAverage: number | null; kidRatings: number; kidAverage: number | null;
  kidLiked: Count[]; comments: FeedbackComment[];
  demoTesters: DemoTesterSummary; // people who only tried the demo, from the public page /feedback
}

export const feedbackApi = {
  give: (rating: number, comment: string, screen: string, liked?: string | null) =>
    call<void>("/api/feedback", { method: "POST", body: JSON.stringify({ rating, comment, screen, liked: liked ?? null }) }),
  interview: () => call<InterviewAnswers | undefined>("/api/feedback/interview"),
  answer: (a: InterviewAnswers) => call<InterviewAnswers>("/api/feedback/interview", { method: "PUT", body: JSON.stringify(a) }),
  /** The public page: no account, so no token is sent (an old one in the browser must not get in the way). */
  async demoTester(answers: InterviewAnswers, name: string, contact: string, website: string) {
    let res: Response;
    try {
      res = await fetch("/api/public/feedback", {
        method: "POST", headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ answers, name, contact, website }),
      });
    } catch {
      throw new Error("Can't connect right now. Check your internet and try again.");
    }
    if (!res.ok) {
      const body = await res.json().catch(() => ({}));
      throw new Error(typeof body.detail === "string" && res.status < 500 ? body.detail : "Something went wrong on our side. Try again in a moment.");
    }
  },
  results: () => call<FeedbackResults>("/api/feedback/results"),
  /** Downloads a CSV with the login token (a plain link would not send it). */
  async download(what: "interviews" | "feedback" | "demo") {
    const token = getToken();
    const res = await fetch(`/api/feedback/export.csv?what=${what}`, { headers: token ? { Authorization: `Bearer ${token}` } : {} });
    if (!res.ok) throw new Error("The download didn't work. Try again in a moment.");
    const url = URL.createObjectURL(await res.blob());
    const a = document.createElement("a");
    a.href = url;
    a.download = `${what}-${new Date().toISOString().slice(0, 10)}.csv`;
    a.click();
    URL.revokeObjectURL(url);
  },
};

/** Words for a stored key, e.g. "KIDS_ASK" → "Kids ask before they buy". */
export function labelOf(list: [string | number, string][], key: string | number): string {
  return list.find(([k]) => String(k) === String(key))?.[1] ?? String(key);
}
