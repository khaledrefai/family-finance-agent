"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { feedbackApi, InterviewAnswers, MOST_USEFUL, PRICES, TRACK_TODAY } from "@/lib/feedback";
import { Back, Loading, Masthead } from "../../ui";
import { useSession } from "../../use-session";

// Feedback for parents: a quick 1-5 rating with a comment (any time, as often as they like), and seven short
// questions, one of them "Would you pay for this?". One set of answers per parent; answering again replaces it.
// The answers go to whoever runs the app, to make it better. The demo family's answers are never counted.
const EMPTY: InterviewAnswers = {
  trackToday: "", hardestPart: "", mostUseful: "", wouldPay: "" as InterviewAnswers["wouldPay"], maxMonthlyAed: -1,
  worthPayingFor: "", recommend: -1, followUpOk: false,
};

export default function FeedbackPage() {
  const { me } = useSession("PARENT");
  const [answers, setAnswers] = useState<InterviewAnswers | null>(null);
  const [saved, setSaved] = useState(false);
  const [editing, setEditing] = useState(false);

  useEffect(() => {
    if (!me) return;
    feedbackApi.interview()
      .then((a) => { if (a) { setAnswers(a); setSaved(true); } else { setAnswers(EMPTY); setEditing(true); } })
      .catch(() => { setAnswers(EMPTY); setEditing(true); });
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
          <InterviewForm start={answers} onSaved={(a) => { setAnswers(a); setSaved(true); setEditing(false); }} />
        )}
      </section>

      {me.feedbackAdmin && (
        <Link href="/parent/feedback/results" className="link">See everyone&apos;s answers (only you can see this)</Link>
      )}
      {me.demo && <p className="muted" style={{ fontSize: 13 }}>This is the demo family, so these answers are not counted.</p>}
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
      setNote("Thanks! Sent.");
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

function Chips({ options, value, onPick }: { options: [string | number, string][]; value: string | number; onPick: (k: string) => void }) {
  return (
    <div className="chips">
      {options.map(([k, label]) => (
        <button key={k} type="button" className={`chip${String(value) === String(k) ? " on" : ""}`}
          aria-pressed={String(value) === String(k)} onClick={() => onPick(String(k))}>{label}</button>
      ))}
    </div>
  );
}

function InterviewForm({ start, onSaved }: { start: InterviewAnswers; onSaved: (a: InterviewAnswers) => void }) {
  const [a, setA] = useState<InterviewAnswers>(start);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const set = (p: Partial<InterviewAnswers>) => { setA((x) => ({ ...x, ...p })); setError(null); };

  async function save(e: React.FormEvent) {
    e.preventDefault();
    const missing = [
      !a.trackToday && "1", !a.mostUseful && "3", !a.wouldPay && "4", a.maxMonthlyAed < 0 && "5", a.recommend < 0 && "7",
    ].filter(Boolean);
    if (missing.length) { setError(`Please answer question ${missing.join(", ")}.`); return; }
    setBusy(true);
    try {
      onSaved(await feedbackApi.answer(a));
    } catch (err) {
      setError((err as Error).message);
    } finally {
      setBusy(false);
    }
  }

  return (
    <form onSubmit={save} style={{ gap: 18 }}>
      <fieldset className="q">
        <legend><span className="q-n">1</span>Before this app, how did you keep track of family money?</legend>
        <Chips options={TRACK_TODAY} value={a.trackToday} onPick={(k) => set({ trackToday: k })} />
      </fieldset>

      <label>
        <span style={{ color: "var(--ink)", fontWeight: 600, fontSize: 15 }}><span className="q-n">2</span>What is the hardest part of family money for you?</span>
        <textarea value={a.hardestPart} maxLength={500} onChange={(e) => set({ hardestPart: e.target.value })}
          placeholder="One sentence is enough" />
      </label>

      <fieldset className="q">
        <legend><span className="q-n">3</span>Which part of the app helped you most?</legend>
        <Chips options={MOST_USEFUL} value={a.mostUseful} onPick={(k) => set({ mostUseful: k })} />
      </fieldset>

      <fieldset className="q">
        <legend><span className="q-n">4</span>Would you pay for this app?</legend>
        <p className="muted" style={{ margin: 0, fontSize: 13 }}>
          The free plan stays free. A paid family plan would add unlimited questions to the assistant, more receipt and
          statement uploads, and price comparisons, for the whole family.
        </p>
        <Chips options={[["YES", "Yes"], ["MAYBE", "Maybe"], ["NO", "No"]]} value={a.wouldPay}
          onPick={(k) => set({ wouldPay: k as InterviewAnswers["wouldPay"], ...(k === "NO" ? { maxMonthlyAed: 0 } : {}) })} />
      </fieldset>

      <fieldset className="q">
        <legend><span className="q-n">5</span>What is the most you would pay a month, for the whole family?</legend>
        <Chips options={PRICES} value={a.maxMonthlyAed} onPick={(k) => set({ maxMonthlyAed: Number(k) })} />
      </fieldset>

      <label>
        <span style={{ color: "var(--ink)", fontWeight: 600, fontSize: 15 }}>
          <span className="q-n">6</span>{a.wouldPay === "NO" ? "What would change your mind?" : "What would make it worth paying for?"}
        </span>
        <textarea value={a.worthPayingFor} maxLength={500} onChange={(e) => set({ worthPayingFor: e.target.value })}
          placeholder="A feature, a price, a promise" />
      </label>

      <fieldset className="q">
        <legend><span className="q-n">7</span>How likely are you to tell another parent about it?</legend>
        <div className="scale" role="group">
          {Array.from({ length: 11 }, (_, n) => (
            <button key={n} type="button" aria-pressed={a.recommend === n} onClick={() => set({ recommend: n })}>{n}</button>
          ))}
        </div>
        <div className="scale-ends"><span>0 Not at all</span><span>10 For sure</span></div>
      </fieldset>

      <label className="check">
        <input type="checkbox" checked={a.followUpOk} onChange={(e) => set({ followUpOk: e.target.checked })} />
        You can email me for a short 10-minute chat about the app.
      </label>

      <button type="submit" disabled={busy}>{busy ? "Saving…" : "Send my answers"}</button>
      {error && <p className="error" role="alert" style={{ margin: 0 }}>{error}</p>}
    </form>
  );
}
