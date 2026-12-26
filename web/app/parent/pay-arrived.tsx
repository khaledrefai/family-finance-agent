"use client";

import { useEffect, useState } from "react";
import { core, day, PayPending } from "@/lib/live";

// Pay day: the app can't see the bank, so it asks. "Yes, it's in" adds the pay to the account it landed in, like a
// line in a cash book, so a balance typed before it came is still right. "It's already in the balance I typed" is for
// a parent who typed the new balance. "Not yet" only hides the card for today; the pay still counts as on its way.
const HIDE_KEY = "ffc-pay-not-yet";

export type SpendableAccount = { id: string; label: string };

export function PayArrived({ pending, accounts, onChanged }: {
  pending: PayPending[]; accounts: SpendableAccount[]; onChanged: () => void;
}) {
  const [hidden, setHidden] = useState<string[]>([]);
  const [asking, setAsking] = useState(false);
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

  async function arrived(accountId?: string) {
    setBusy(true);
    setError(null);
    try {
      await core.payArrived(pay!.incomeId, pay!.on, accountId);
      setAsking(false);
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
      {!asking ? (
        <>
          <p style={{ margin: 0 }}>
            {pay.name} of {pay.amount.text} was due on {day(pay.on)}. Until it is in, only the money already in your
            accounts counts as free to spend.
          </p>
          <div className="tip-actions">
            <button type="button" onClick={() => setAsking(true)} disabled={busy}>Yes, it&apos;s in</button>
            <button type="button" className="text" onClick={notYet} disabled={busy}>Not yet</button>
          </div>
        </>
      ) : (
        <>
          <p style={{ margin: 0 }}>Where did it land? The app adds {pay.amount.text} to that balance.</p>
          <div style={{ display: "grid", gap: 6 }}>
            {accounts.map((a) => (
              <button key={a.id} type="button" onClick={() => arrived(a.id)} disabled={busy}>
                {busy ? "Saving…" : `Add it to ${a.label}`}
              </button>
            ))}
            <button type="button" className="text" onClick={() => arrived()} disabled={busy}>
              I&apos;ve already typed my new balance with it
            </button>
            <button type="button" className="text" onClick={() => setAsking(false)} disabled={busy}>Back</button>
          </div>
        </>
      )}
      {error && <p className="error" role="alert">{error}</p>}
    </section>
  );
}
