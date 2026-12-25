"use client";

import Link from "next/link";
import { useState } from "react";
import { EMPTY_ANSWERS, feedbackApi } from "@/lib/feedback";
import { InterviewForm } from "../interview-form";

// The public feedback page for people who tried the demo family (a link sent on WhatsApp). No account needed:
// the same seven questions as the in-app ones, counted apart as "tried the demo" on the owner's results page.
// The "website" field is hidden from people; a bot that fills it is thanked and nothing is kept.
export default function DemoTesterFeedbackPage() {
  const [sent, setSent] = useState(false);
  const [name, setName] = useState("");
  const [contact, setContact] = useState("");
  const [website, setWebsite] = useState("");
  const [followUp, setFollowUp] = useState(false);

  if (sent) {
    return (
      <div className="stack" style={{ paddingTop: 32 }}>
        <section className="feedback-banner" role="status">
          <div className="feedback-head">
            <span className="feedback-dot" aria-hidden="true">★</span>
            <div>
              <p className="card-title" style={{ margin: 0 }}>Thank you!</p>
              <p style={{ margin: "4px 0 0" }}>Your answers help make Family Finance Coach better for families in the UAE.</p>
            </div>
          </div>
        </section>
        <p><Link href="/login" className="link">Back to the app</Link></p>
      </div>
    );
  }

  return (
    <div className="stack" style={{ paddingTop: 24 }}>
      <header>
        <h1 style={{ marginBottom: 6 }}>Tell us what you think</h1>
        <p className="muted" style={{ margin: 0 }}>
          You tried Family Finance Coach with the demo family. 7 short questions, about two minutes. No account needed.
        </p>
      </header>
      <section style={{ display: "grid", gap: 6 }}>
        <p className="label" style={{ margin: 0 }}>Haven&apos;t tried it yet? Log in as the demo family, then come back:</p>
        <div className="actions" style={{ marginTop: 0 }}>
          <Link href="/login?as=omar" className="btn quiet">Omar, the dad</Link>
          <Link href="/login?as=layla" className="btn quiet">Layla, 13</Link>
        </div>
      </section>
      <section className="card">
        <InterviewForm
          start={EMPTY_ANSWERS}
          demo
          save={(a) => feedbackApi.demoTester(a, name, contact, website)}
          onSaved={() => setSent(true)}
          onFollowUp={setFollowUp}
        >
          {followUp && (
            <div style={{ display: "grid", gap: 10 }}>
              <label>
                Your name (optional)
                <input value={name} maxLength={80} onChange={(e) => setName(e.target.value)} autoComplete="name" />
              </label>
              <label>
                WhatsApp number or email (optional)
                <input value={contact} maxLength={160} onChange={(e) => setContact(e.target.value)} />
              </label>
            </div>
          )}
          <label className="hp" aria-hidden="true">
            Website
            <input tabIndex={-1} autoComplete="off" value={website} onChange={(e) => setWebsite(e.target.value)} />
          </label>
        </InterviewForm>
      </section>
      <p className="muted" style={{ fontSize: 13 }}>
        We only use your answers to improve the app. Your name and contact are kept only if you tick the box.
      </p>
    </div>
  );
}
