"use client";

import { useEffect, useState } from "react";
import { core, day, PayPending } from "@/lib/live";

// Pay day: the app can't see the bank, so it asks. Until a parent says the pay is in (or types the balance again on
// a later day), the core keeps adding it to the typed balance, so the bills after pay day are paid from it and the
// number doesn't go below zero just because the salary hasn't landed yet. "Not yet" only hides the card for today.
const HIDE_KEY = "ffc-pay-not-yet";

export function PayArrived({ pending, onChanged }: { pending: PayPending[]; onChanged: () => void }) {
  const [hidden, setHidden] = useState<string[]>([]);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    try {
      const saved = JSON.parse(localStorage.getItem(HIDE_KEY) ?? "{}") as { on?: string; keys?: string[] };
      if (saved.on === new Date().toDateString() && Array.isArray(saved.keys)) setHidden(saved.keys);
    } catch {
      /* nothing saved */
    }
  }, []);

  const key = (p: PayPending) => `${p.incomeId}:${p.on}`;
  const pay = pending.find((p) => !hidden.includes(key(p)));
  if (!pay) return null;

  async function yes() {
    setBusy(true);
    setError(null);
    try {
      await core.payArrived(pay!.incomeId, pay!.on);
      onChanged();
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setBusy(false);
    }
  }

  function notYet() {
    const keys = [...hidden, key(pay!)];
    setHidden(keys);
    try {
      localStorage.setItem(HIDE_KEY, JSON.stringify({ on: new Date().toDateString(), keys }));
    } catch {
      /* private mode: hidden until the page reloads */
    }
  }

  return (
    <section className="card" aria-label="Has your pay arrived?" style={{ display: "grid", gap: 6 }}>
      <span className="card-title">Has your {pay.name} arrived?</span>
      <p style={{ margin: 0 }}>
        {pay.name} of {pay.amount.text} was due on {day(pay.on)}. Until you say it&apos;s in, the app adds it to your
        balance, so the bills after pay day come out of it.
      </p>
      <p className="muted" style={{ margin: 0, fontSize: 13 }}>
        Tap yes only once the money shows in your bank app and in the balance you typed.
      </p>
      <div className="tip-actions">
        <button type="button" onClick={yes} disabled={busy}>{busy ? "Saving…" : "Yes, it's in"}</button>
        <button type="button" className="text" onClick={notYet} disabled={busy}>Not yet</button>
      </div>
      {error && <p className="error" role="alert">{error}</p>}
    </section>
  );
}
