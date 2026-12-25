"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { feedbackApi } from "@/lib/feedback";

// The highlighted feedback card near the top of a parent's Today. Before a parent has answered the 7 short questions it
// asks for them; after, it stays as a small "Give feedback" line. "Not now" hides it for a week in this browser.
// Shown to every family. In the demo family (many testers share one login) it opens the public page /feedback,
// where answers are counted as "tried the demo".
export function FeedbackBanner({ memberId, demo = false }: { memberId: string; demo?: boolean }) {
  const key = `ffa.feedback-later.${memberId}`;
  const [state, setState] = useState<"hidden" | "ask" | "answered">("hidden");
  useEffect(() => {
    let later = 0;
    try {
      later = Number(localStorage.getItem(key) ?? 0);
    } catch {
      /* fine: show it anyway */
    }
    if (Date.now() < later) return;
    if (demo) { setState("ask"); return; }   // demo testers share one login: they answer on the public page
    feedbackApi.interview().then((a) => setState(a ? "answered" : "ask")).catch(() => setState("ask"));
  }, [key, demo]);
  if (state === "hidden") return null;
  const notNow = () => {
    setState("hidden");
    try {
      localStorage.setItem(key, String(Date.now() + 7 * 24 * 3600 * 1000));
    } catch {
      /* fine: it shows again next time */
    }
  };
  if (state === "answered") {
    return (
      <section className="feedback-banner compact" aria-label="Give feedback">
        <span className="feedback-dot" aria-hidden="true">★</span>
        <span>Thanks for your answers! Anything else to tell us?</span>
        <Link href="/parent/feedback" className="btn">Give feedback</Link>
      </section>
    );
  }
  return (
    <section className="feedback-banner" aria-label="Tell us what you think">
      <div className="feedback-head">
        <span className="feedback-dot" aria-hidden="true">★</span>
        <div>
          <p className="card-title" style={{ margin: 0 }}>Two minutes to help us?</p>
          <p style={{ margin: "4px 0 0" }}>7 short questions about the app, like &ldquo;Would you pay for this?&rdquo;</p>
        </div>
      </div>
      <div className="actions" style={{ marginTop: 0 }}>
        <Link href={demo ? "/feedback" : "/parent/feedback"} className="btn">Give feedback</Link>
        <button type="button" className="text" onClick={notNow}>Not now</button>
      </div>
    </section>
  );
}
