"use client";

import { useCallback, useEffect, useState } from "react";
import { cur } from "@/lib/api";
import { day } from "@/lib/live";
import { MAX_TAX_PCT, TaxIncome, TaxView, taxApi } from "@/lib/tax";
import { savedNote } from "@/lib/saved";
import { Back, Loading, Masthead, TRUST } from "../../../ui";
import { useSession } from "../../../use-session";
import { today } from "../../../plan-forms";

// The tax pot, for pay that tax isn't taken out of (freelance, commission, a sole trader). A parent picks the share
// for each such income; the core keeps it on every pay day, plans the month on the rest and counts down to the
// country's next due date. What the country page says comes from the core's TaxRules, with the official link.
// The app never works out anyone's tax and never suggests a rate.
export default function TaxPotPage() {
  const { me } = useSession("PARENT");
  const [v, setV] = useState<TaxView | null>(null);
  const [note, setNote] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  const load = useCallback(async () => {
    try {
      setV(await taxApi.view());
    } catch (e) {
      setError((e as Error).message);
    }
  }, []);
  useEffect(() => {
    if (me) load();
  }, [me, load]);

  if (!me || !v) return error ? <p className="error" role="alert">{error}</p> : <Loading />;

  const run = async (f: () => Promise<TaxView>, said: string) => {
    setError(null);
    try {
      setV(await f());
      setNote(savedNote(said));
    } catch (e) {
      setError((e as Error).message);
      throw e;
    }
  };
  const c = v.country;

  return (
    <div className="stack">
      <Back href="/parent/bills" label="Spending" />
      <Masthead title="Tax pot" sub="For pay that tax isn't taken out of, kept aside until it's due" />

      <section className="card" style={{ display: "grid", gap: 8 }}>
        <span className="card-title">{c.headline}</span>
        <p style={{ margin: 0 }}>{c.detail}</p>
        {c.dueNote && <p className="muted" style={{ margin: 0 }}>Usual due dates: {c.dueNote}.</p>}
        {c.sources.length > 0 && (
          <ul style={{ margin: 0, paddingLeft: 18 }}>
            {c.sources.map((s) => (
              <li key={s.url}><a href={s.url} target="_blank" rel="noopener noreferrer" className="link">{s.label}</a></li>
            ))}
          </ul>
        )}
        <p className="muted" style={{ margin: 0, fontSize: 13 }}>
          {c.checkedOn ? `Checked on ${day(c.checkedOn)}. ` : ""}{c.notAdvice}
        </p>
      </section>

      {v.active && v.left && (
        <section className="card strong" style={{ display: "grid", gap: 6 }} aria-live="polite">
          <span className="card-title">In the pot now</span>
          <b className="num" style={{ fontSize: 32 }}>{v.left.text}</b>
          {v.nextDue && (
            <span>
              Next due <b>{day(v.nextDue)}</b>{v.daysToDue !== null ? `, in ${v.daysToDue} ${v.daysToDue === 1 ? "day" : "days"}` : ""}
              {v.byDue ? <>. By then: about <b className="num">{v.byDue.text}</b></> : null}
            </span>
          )}
          {!v.nextDue && <span className="muted">Type the date your tax is due below, and the pot counts down to it.</span>}
          <div className="rows">
            <div className="row"><span>Kept since it started</span><b className="num">{v.kept?.text}</b></div>
            <div className="row"><span>Tax paid</span><b className="num">{v.paid?.text}</b></div>
            <div className="row"><span>Added in a usual month</span><b className="num">{v.monthly?.text}</b></div>
          </div>
          {v.note && <p className="muted" style={{ margin: 0 }}>{v.note}</p>}
        </section>
      )}

      <h2>Pay tax isn&apos;t taken out of</h2>
      <p className="muted" style={{ marginTop: -6 }}>
        Salary from an employer usually has tax taken out already, so leave it off. Choose the share yourself: a tax
        adviser or the tax office can tell you what is right.
      </p>
      <section className="card" style={{ paddingTop: 4, paddingBottom: 4 }}>
        {v.incomes.length === 0 && <p className="empty">Add your income first, under Income and bills.</p>}
        {v.incomes.map((i) => (
          <ShareLine key={i.id} income={i}
            onSave={(pct, since) => run(() => taxApi.share(i.id, pct, since),
              pct ? `${i.name}: ${pct}% is kept for tax from each pay. The plan now uses the rest.` : `${i.name} no longer keeps a share for tax.`)} />
        ))}
      </section>

      {v.active && (
        <>
          <h2>Tax paid</h2>
          <PayForm onPay={(b) => run(() => taxApi.pay(b), `Recorded. It comes out of the pot.`)} />
          {v.payments.length > 0 && (
            <section className="card" style={{ paddingTop: 4, paddingBottom: 4 }}>
              {v.payments.map((p) => (
                <div key={p.id} className="setup-line">
                  <span><b>{day(p.paidOn)}</b>{p.note ? ` · ${p.note}` : ""}</span>
                  <b className="num">{p.amount.text}</b>
                  <button type="button" className="text" style={{ justifySelf: "start", paddingLeft: 0 }}
                    onClick={() => run(() => taxApi.undoPay(p.id), "That payment is removed.").catch(() => {})}>Undo</button>
                </div>
              ))}
            </section>
          )}

          {v.recent.length > 0 && (
            <>
              <h2>Kept lately</h2>
              <section className="card" style={{ paddingTop: 4, paddingBottom: 4 }}>
                <div className="rows">
                  {v.recent.map((k) => (
                    <div key={k.name + k.on} className="row">
                      <span>{k.name} · {day(k.on)}{k.inBalance ? "" : <span className="muted"> · not in your balance yet</span>}</span>
                      <b className="num">{k.kept.text}</b>
                    </div>
                  ))}
                </div>
              </section>
            </>
          )}
        </>
      )}

      <h2>Where it&apos;s kept and when it&apos;s due</h2>
      <Settings v={v} onSave={(b) => run(() => taxApi.settings(b), "Saved.")} />

      {note && <p role="status" className="muted">{note}</p>}
      {error && <p className="error" role="alert">{error}</p>}
      <p className="trust">{TRUST} The share comes off each pay before budgets and buckets.</p>
    </div>
  );
}

function ShareLine({ income, onSave }: { income: TaxIncome; onSave: (pct: number | null, since?: string) => Promise<void> }) {
  const [open, setOpen] = useState(false);
  const [pct, setPct] = useState(income.pct ? String(income.pct) : "");
  const [since, setSince] = useState(income.since ?? today());
  const [busy, setBusy] = useState(false);
  const kind = income.kind === "VARIABLE" ? "Commission or sales" : income.kind === "ONE_OFF" ? "One-off" : "Fixed pay";

  async function save(e: React.FormEvent) {
    e.preventDefault();
    const n = Number(pct);
    if (!Number.isInteger(n) || n < 1 || n > MAX_TAX_PCT) return;
    setBusy(true);
    try {
      await onSave(n, since);
      setOpen(false);
    } catch {
      /* the page shows the error */
    } finally {
      setBusy(false);
    }
  }
  async function off() {
    setBusy(true);
    try {
      await onSave(null);
      setPct("");
      setOpen(false);
    } catch {
      /* the page shows the error */
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="setup-line">
      <span><b>{income.name}</b> · {kind}</span>
      <b className="num">{income.pct ? `${income.pct}% kept` : "No share kept"}</b>
      <span className="muted">
        {income.pct && income.monthly
          ? `About ${income.monthly.text} a month · ${income.keptSoFar?.text ?? ""} kept since ${income.since ? day(income.since) : ""}`
          : `${income.amount.text} as typed`}
      </span>
      {open ? (
        <form className="panel setup-form edit-line" onSubmit={save}>
          <div className="two">
            <label>
              Share to keep (%)
              <input inputMode="numeric" value={pct} onChange={(e) => setPct(e.target.value.replace(/[^0-9]/g, ""))}
                maxLength={2} required aria-describedby={`pct-${income.id}`} />
            </label>
            <label>
              Count pay from
              <input type="date" value={since} max={today()} onChange={(e) => setSince(e.target.value)} required />
            </label>
          </div>
          <span id={`pct-${income.id}`} className="muted" style={{ fontSize: 13 }}>1 to {MAX_TAX_PCT}%. Pay from that day on is counted.</span>
          <div className="actions">
            <button type="button" className="text" onClick={() => setOpen(false)}>Cancel</button>
            <button type="submit" disabled={busy}>{busy ? "Saving…" : "Save"}</button>
          </div>
          {income.pct && (
            <button type="button" className="text" onClick={off} disabled={busy}>Tax is taken out of this, stop keeping a share</button>
          )}
        </form>
      ) : (
        <button type="button" className="text" style={{ justifySelf: "start", paddingLeft: 0 }} onClick={() => setOpen(true)}>
          {income.pct ? "Change" : "Tax isn't taken out of this"}
        </button>
      )}
    </div>
  );
}

function PayForm({ onPay }: { onPay: (b: { amount: string; paidOn: string; note?: string }) => Promise<void> }) {
  const [f, setF] = useState({ amount: "", paidOn: today(), note: "" });
  const [busy, setBusy] = useState(false);

  async function submit(e: React.FormEvent) {
    e.preventDefault();
    setBusy(true);
    try {
      await onPay({ amount: f.amount, paidOn: f.paidOn, note: f.note || undefined });
      setF({ amount: "", paidOn: today(), note: "" });
    } catch {
      /* the page shows the error */
    } finally {
      setBusy(false);
    }
  }

  return (
    <form className="panel setup-form" onSubmit={submit}>
      <div className="two">
        <label>
          Amount paid ({cur()})
          <input inputMode="decimal" value={f.amount} onChange={(e) => setF({ ...f, amount: e.target.value })} maxLength={14} required />
        </label>
        <label>
          Paid on
          <input type="date" value={f.paidOn} max={today()} onChange={(e) => setF({ ...f, paidOn: e.target.value })} required />
        </label>
      </div>
      <label>
        Note (optional)
        <input value={f.note} onChange={(e) => setF({ ...f, note: e.target.value })} maxLength={120} placeholder="For example, January payment" />
      </label>
      <div className="actions">
        <button type="submit" disabled={busy}>{busy ? "Saving…" : "I paid this tax"}</button>
      </div>
    </form>
  );
}

function Settings({ v, onSave }: { v: TaxView; onSave: (b: { keptApart: boolean; ownDueOn?: string | null }) => Promise<void> }) {
  const [apart, setApart] = useState(v.keptApart);
  const [due, setDue] = useState(v.ownDueOn ?? "");
  const [busy, setBusy] = useState(false);

  async function submit(e: React.FormEvent) {
    e.preventDefault();
    setBusy(true);
    try {
      await onSave({ keptApart: apart, ownDueOn: due || null });
    } catch {
      /* the page shows the error */
    } finally {
      setBusy(false);
    }
  }

  return (
    <form className="panel setup-form" onSubmit={submit}>
      <label style={{ display: "flex", gap: 10, alignItems: "flex-start" }}>
        <input type="checkbox" checked={apart} onChange={(e) => setApart(e.target.checked)} style={{ width: "auto", minHeight: 0, marginTop: 4 }} />
        <span>
          I move the pot to a savings account
          <span className="muted" style={{ display: "block", fontWeight: 400 }}>
            Otherwise it stays in your current account, and the app doesn&apos;t count it as free to spend.
          </span>
        </span>
      </label>
      <label>
        My own due date (optional)
        <input type="date" value={due} min={today()} onChange={(e) => setDue(e.target.value)} />
        <span className="muted" style={{ fontWeight: 400 }}>
          {v.country.known ? "Leave it empty to use the usual dates above." : "Your country's dates aren't in the app yet, so type yours."}
        </span>
      </label>
      <div className="actions">
        <button type="submit" disabled={busy}>{busy ? "Saving…" : "Save"}</button>
      </div>
    </form>
  );
}
