"use client";

// The camel's money lessons for kids. The core holds the lessons and checks the answers (LessonService), so the right
// answer is never in the page and only a right answer earns stars, once. These types mirror LessonService in core/.

import { call } from "./api";

export type TryWhere = "BOUGHT" | "WANT" | "GOAL" | "SILVER" | "NONE";

export interface Lesson {
  key: string; title: string; art: string; cards: string[]; question: string; choices: string[];
  tryIt: string; tryWhere: TryWhere; stars: number; done: boolean;
}

export interface Lessons { lessons: Lesson[]; done: number; total: number; nextKey: string | null }

export interface Answer { right: boolean; says: string; starsGiven: number; done: boolean; doneCount: number; total: number }

export interface KidLessons { memberId: string; name: string; done: number; total: number; finished: string[] }

export const lessonsApi = {
  mine: () => call<Lessons>("/api/lessons"),
  answer: (key: string, choice: number) =>
    call<Answer>(`/api/lessons/${encodeURIComponent(key)}/answer`, { method: "POST", body: JSON.stringify({ choice }) }),
  family: () => call<KidLessons[]>("/api/lessons/family"),
};

/** Where a lesson's "Try it" goes in the kid app. */
export function tryHref(where: TryWhere): string | null {
  switch (where) {
    case "BOUGHT": return "/child/ask?do=bought";
    case "WANT": return "/child/ask?do=want";
    case "GOAL": return "/child";
    case "SILVER": return "/child/silver";
    default: return null;
  }
}
