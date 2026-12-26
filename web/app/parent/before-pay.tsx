"use client";

import Link from "next/link";
import { useState } from "react";
import { core, day, DueView, MoneyView } from "@/lib/live";
import type { SpendableAccount } from "./pay-arrived";

// What comes out of the money in hand before the next pay, bill by bill, so a short cycle shows why. Each regular bill
// can be marked paid (on its day, or early from last month's pay) so the plan doesn't take it off again. The money
// engine does the sums; this only lists its lines and sends the parent's tap.
export function BeforePay({ dues, free, payday, typedBeforePay, accounts, onChanged }: {
  dues: DueView[]; free: MoneyView; payday: string; typedBeforePay: string | null; accounts: SpendableAccount[];
  onChanged: () => void;
}) {
  const [open, setOpen] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const short = free.minor < 0;
  if (dues.length === 0 && !typedBeforePay) return null;

  async function paid(d: DueView, accountId?: string) {
    setBusy(true);
    setError(null);
    try {
      await core.billPaid(d.commitmentId!, d.on, accountId);
      setOpen(null);
      onChanged();
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setBusy(false);
    }
  }

  return (
    <section className="card" aria-label="Before pay day" style={{ display: "grid", gap: 8 }}>
      {typedBeforePay && (
        <p className="warn-line" style={{ margin: 0 }}>
          Your bank balance was typed before your {typedBeforePay} came in, so these numbers are too low.{" "}
          <Link href="/parent/money/accounts" className="link">Type today&apos;s balance ›</Link>
        </p>
      )}
      <span className="card-title">
        {short ? `Short by ${free.text.replace("-", "")} before pay day${payday ? ` on ${payday}` : ""}`
          : `Comes out before pay day${payday ? ` on ${payday}` : ""}`}
      </span>
      {short && <p className="muted" style={{ margin: 0 }}>These are what make it short. Already paid one? Tap Paid.</p>}
      <div className="rows">
        {dues.map((d) => {
          const k = `${d.commitmentId ?? d.name}:${d.on}`;
          return (
            <div key={k} className="row" style={{ display: "grid", gap: 4 }}>
              <span style={{ display: "flex", justifyContent: "space-between", gap: 8 }}>
                <span>{d.name} <span className="muted">· {day(d.on)}{d.note ? ` · ${d.note}` : ""}</span></span>
                <b>{d.amount.text}</b>
              </span>
              {d.commitmentId && open !== k && (
                <button type="button" className="text" style={{ justifySelf: "start" }} onClick={() => setOpen(k)}>Paid</button>
              )}
              {d.commitmentId && open === k && (
                <span style={{ display: "grid", gap: 6 }}>
                  {accounts.map((a) => (
                    <button key={a.id} type="button" onClick={() => paid(d, a.id)} disabled={busy}>
                      {busy ? "Saving…" : `Paid from ${a.label}: take it off that balance`}
                    </button>
                  ))}
                  <button type="button" className="text" onClick={() => paid(d)} disabled={busy}>
                    Paid, and my typed balance already shows it
                  </button>
                  <button type="button" className="text" onClick={() => setOpen(null)} disabled={busy}>Back</button>
                </span>
              )}
            </div>
          );
        })}
      </div>
      {error && <p className="error" role="alert">{error}</p>}
    </section>
  );
}
