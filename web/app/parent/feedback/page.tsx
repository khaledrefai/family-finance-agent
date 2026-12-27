"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { EMPTY_ANSWERS, feedbackApi, InterviewAnswers } from "@/lib/feedback";
import { InterviewForm } from "../../interview-form";
import { Back, Loading, Masthead } from "../../ui";
import { useSession } from "../../use-session";
import { savedNote } from "@/lib/saved";

// Feedback for parents: a quick 1-5 rating with a comment (any time, as often as they like), and seven short
// questions, one of them "Would you pay for this?". One set of answers per parent; answering again replaces it.
// The answers go to whoever runs the app, to make it better. The demo family's answers are never counted.

export default function FeedbackPage() {
  const { me } = useSession("PARENT");
  const [answers, setAnswers] = useState<InterviewAnswers | null>(null);
  const [saved, setSaved] = useState(false);
  const [editing, setEditing] = useState(false);

  useEffect(() => {
    if (!me) return;
    feedbackApi.interview()
      .then((a) => { if (a) { setAnswers(a); setSaved(true); } else { setAnswers(EMPTY_ANSWERS); setEditing(true); } })
      .catch(() => { setAnswers(EMPTY_ANSWERS); setEditing(true); });
  }, [me]);

  if (!me || !answers) return <Loading />;

  return (
    <div className="stack">
      <Back href="/parent/family" label="Family" />
      <Masthead title="Tell us what you think" sub="It takes about two minutes. Your answers help make the app better." />

      <QuickRating />

      <section className="card" style={{ display: "grid", gap: 14 }} aria-labelledby="qs">
        <div>
          <h2 id="qs" className="card-title" style={{ margin: 0 }}>7 quick questions</h2>
          <p className="muted" style={{ margin: "4px 0 0" }}>
            {saved && !editing ? "Thank you, we have your answers." : "Questions 2 and 6 are optional."}
          </p>
        </div>
        {saved && !editing ? (
          <div className="actions" style={{ marginTop: 0 }}>
            <button type="button" className="quiet" onClick={() => setEditing(true)}>Change my answers</button>
          </div>
        ) : (
          <InterviewForm start={answers} save={feedbackApi.answer} onSaved={(a) => { setAnswers(a); setSaved(true); setEditing(false); }} />
        )}
      </section>

      {me.feedbackAdmin && (
        <Link href="/parent/feedback/results" className="link">See everyone&apos;s answers (only you can see this)</Link>
      )}
      {me.demo && (
        <p className="muted" style={{ fontSize: 13 }}>
          This is the demo family, so answers here are not counted. <Link href="/feedback" className="link">Answer on the demo testers&apos; page</Link> instead.
        </p>
      )}
    </div>
  );
}

function QuickRating() {
  const [rating, setRating] = useState(0);
  const [comment, setComment] = useState("");
  const [note, setNote] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function send(e: React.FormEvent) {
    e.preventDefault();
    if (!rating) { setNote("Pick a number from 1 to 5 first."); return; }
    setBusy(true);
    try {
      await feedbackApi.give(rating, comment, "/parent/feedback");
      setNote(savedNote("Thanks! Sent."));
      setRating(0);
      setComment("");
    } catch (err) {
      setNote((err as Error).message);
    } finally {
      setBusy(false);
    }
  }

  return (
    <section className="card">
      <form onSubmit={send}>
        <fieldset className="q">
          <legend>How is the app for your family so far?</legend>
          <div className="scale five" role="group">
            {[1, 2, 3, 4, 5].map((n) => (
              <button key={n} type="button" aria-pressed={rating === n} onClick={() => { setRating(n); setNote(null); }}>{n}</button>
            ))}
          </div>
          <div className="scale-ends"><span>1 Not good</span><span>5 Great</span></div>
        </fieldset>
        <label>
          Anything to tell us? (optional)
          <textarea value={comment} maxLength={1000} onChange={(e) => setComment(e.target.value)}
            placeholder="What worked, what was confusing, what is missing" />
        </label>
        <button type="submit" disabled={busy}>{busy ? "Sending…" : "Send"}</button>
        {note && <p className="muted" role="status" style={{ margin: 0 }}>{note}</p>}
      </form>
    </section>
  );
}
