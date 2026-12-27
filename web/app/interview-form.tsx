"use client";

import { useState } from "react";
import { InterviewAnswers, MOST_USEFUL, PRICES, TRACK_TODAY } from "@/lib/feedback";
import { showSaved } from "@/lib/saved";

// The seven short questions, shared by a parent's own feedback page and the public page for demo testers (/feedback).
// Questions 2 and 6 are optional; the rest need an answer before it can be sent.
export function Chips({ options, value, onPick }: { options: [string | number, string][]; value: string | number; onPick: (k: string) => void }) {
  return (
    <div className="chips">
      {options.map(([k, label]) => (
        <button key={k} type="button" className={`chip${String(value) === String(k) ? " on" : ""}`}
          aria-pressed={String(value) === String(k)} onClick={() => onPick(String(k))}>{label}</button>
      ))}
    </div>
  );
}

export function InterviewForm({ start, save: send, onSaved, demo = false, children, onFollowUp }: {
  start: InterviewAnswers;
  save: (a: InterviewAnswers) => Promise<unknown>;
  onSaved: (a: InterviewAnswers) => void;
  demo?: boolean; // someone who only tried the demo family: question 3 asks what they liked, not what helped
  children?: React.ReactNode; // extra fields shown above the button (the public page's name and contact)
  onFollowUp?: (ok: boolean) => void; // told when the "you can contact me" box changes
}) {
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
      await send(a);
      showSaved("Saved. Thank you for your answers.");
      onSaved(a);
    } catch (err) {
      setError((err as Error).message);
    } finally {
      setBusy(false);
    }
  }

  return (
    <form onSubmit={save} style={{ gap: 18 }}>
      <fieldset className="q">
        <legend><span className="q-n">1</span>{demo ? "How do you keep track of family money today?" : "Before this app, how did you keep track of family money?"}</legend>
        <Chips options={TRACK_TODAY} value={a.trackToday} onPick={(k) => set({ trackToday: k })} />
      </fieldset>

      <label>
        <span style={{ color: "var(--ink)", fontWeight: 600, fontSize: 15 }}><span className="q-n">2</span>What is the hardest part of family money for you?</span>
        <textarea value={a.hardestPart} maxLength={500} onChange={(e) => set({ hardestPart: e.target.value })}
          placeholder="One sentence is enough" />
      </label>

      <fieldset className="q">
        <legend><span className="q-n">3</span>{demo ? "Which part of the app would help your family most?" : "Which part of the app helped you most?"}</legend>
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
        <input type="checkbox" checked={a.followUpOk} onChange={(e) => { set({ followUpOk: e.target.checked }); onFollowUp?.(e.target.checked); }} />
        {demo ? "You can contact me for a short 10-minute chat about the app." : "You can email me for a short 10-minute chat about the app."}
      </label>
      {children}

      <button type="submit" disabled={busy}>{busy ? "Saving…" : "Send my answers"}</button>
      {error && <p className="error" role="alert" style={{ margin: 0 }}>{error}</p>}
    </form>
  );
}
