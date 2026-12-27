"use client";

import Link from "next/link";
import { useCallback, useEffect, useState } from "react";
import { Account, core, day, PayPending } from "@/lib/live";
import { Counts, FreshPlan, FreshProgress, freshStart } from "@/lib/fresh-start";
import { Back, BudgetBar, Loading, Masthead, TRUST } from "../../../ui";
import { useSession } from "../../../use-session";
import { cur } from "@/lib/api";
import { savedNote } from "@/lib/saved";

// "Start over": for a family that lost track of where some money went. The parent types what is really in each
// current account and in cash now; the core works out the spending it can't place (saved as "Not sure where") and a
// fresh plan until pay day. Goals, bills, the kids' stars and past payments are not touched.
type Step = "count" | "preview" | "progress";

export default function StartOverPage() {
  const { me } = useSession("PARENT");
  const [accounts, setAccounts] = useState<Account[] | null>(null);
  const [progress, setProgress] = useState<FreshProgress | null>(null);
  const [typed, setTyped] = useState<Record<string, string>>({});
  const [plan, setPlan] = useState<FreshPlan | null>(null);
  const [step, setStep] = useState<Step>("count");
  const [busy, setBusy] = useState(false);
  const [note, setNote] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [payPending, setPayPending] = useState<PayPending[]>([]);
  const [payIn, setPayIn] = useState(false);

  const load = useCallback(async () => {
    try {
      const [a, p, cf] = await Promise.all([core.accounts(), freshStart.current(), core.cashflow().catch(() => null)]);
      setPayPending(cf?.untilNextIncome?.payPending ?? []);
      setAccounts(a.filter((x) => x.kind === "CASH" || (x.kind === "BANK" && !x.savings)));
      setProgress(p ?? null);
      if (p) setStep("progress");
    } catch (e) {
      setError((e as Error).message);
      setAccounts([]);
    }
  }, []);
  useEffect(() => {
    if (me) load();
  }, [me, load]);

  if (!me || accounts === null) return <Loading />;

  const counts: Counts = accounts.map((a) => ({ accountId: a.id, balance: (typed[a.id] ?? "").trim() }))
    .filter((c) => c.balance !== "");

  async function preview(e: React.FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      setPlan(await freshStart.preview(counts, payIn));
      setStep("preview");
      window.scrollTo({ top: 0 });
    } catch (err) {
      setError((err as Error).message);
    } finally {
      setBusy(false);
    }
  }

  async function start() {
    setBusy(true);
    setError(null);
    try {
      const s = await freshStart.start(counts, payIn);
      setProgress(s.progress);
      setStep("progress");
      setTyped({});
      setNote(savedNote(`Started over. Your balance${accounts!.length > 1 ? "s are" : " is"} saved as of today`
        + (s.plan.unplaced.minor > 0 ? `, and ${s.plan.unplaced.text} is saved as "Not sure where".` : ".")));
      window.scrollTo({ top: 0 });
    } catch (err) {
      setError((err as Error).message);
    } finally {
      setBusy(false);
    }
  }

  async function end() {
    setBusy(true);
    try {
      await freshStart.end();
      setProgress(null);
      setStep("count");
      setNote(savedNote("The fresh plan is ended. Your usual budgets carry on."));
    } catch (err) {
      setError((err as Error).message);
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="stack">
      <Back href="/parent/family" label="Family" />
      <Masthead title="Start over" sub="Lost track of some money? Begin again from what you really have now." />
      {note && <p role="status" className="muted">{note}</p>}

      {step === "progress" && progress && (
        <ProgressView p={progress} busy={busy} onAgain={() => { setStep("count"); setNote(null); }} onEnd={end} />
      )}

      {step === "count" && (
        accounts.length === 0 ? (
          <section className="card" style={{ display: "grid", gap: 8 }}>
            <p style={{ margin: 0 }}>First add your current account or cash, so the app knows where your money is.</p>
            <Link href="/parent/money/accounts" className="link">Add an account ›</Link>
          </section>
        ) : (
          <form className="stack" onSubmit={preview}>
            <section className="card" style={{ display: "grid", gap: 6 }}>
              <span className="card-title">What is really there now?</span>
              <p className="muted" style={{ margin: 0 }}>
                Open your bank app and count your cash. Type what you see. Nothing else changes: your goals, bills,
                the kids&apos; stars and past payments stay as they are.
              </p>
            </section>
            <section className="card setup-form">
              {accounts.map((a) => (
                <label key={a.id}>
                  <span><b>{a.label}</b>{a.last4 ? ` ···${a.last4}` : ""}</span>
                  <span className="muted" style={{ fontSize: 13 }}>Last typed {a.balance.text} on {day(a.asOf)}</span>
                  <input inputMode="decimal" value={typed[a.id] ?? ""} maxLength={14}
                    placeholder={a.kind === "CASH" ? "Cash in your wallet, like 150" : "In the account now, like 4,200"}
                    onChange={(e) => setTyped({ ...typed, [a.id]: e.target.value })} />
                </label>
              ))}
              <p className="muted" style={{ margin: 0, fontSize: 13 }}>Leave one empty if you are not sure: the app keeps what it expects there.</p>
              {payPending.map((pay) => (
                <fieldset key={pay.incomeId + pay.on} style={{ border: 0, padding: 0, margin: 0, display: "grid", gap: 4 }}>
                  <legend style={{ padding: 0 }}><b>Is your {pay.name} of {pay.amount.text} ({day(pay.on)}) in what you typed?</b></legend>
                  <label style={{ display: "flex", gap: 8, alignItems: "center" }}>
                    <input type="radio" name="pay-in" checked={!payIn} onChange={() => setPayIn(false)} style={{ width: "auto" }} />
                    Not yet, it is still on its way
                  </label>
                  <label style={{ display: "flex", gap: 8, alignItems: "center" }}>
                    <input type="radio" name="pay-in" checked={payIn} onChange={() => setPayIn(true)} style={{ width: "auto" }} />
                    Yes, it&apos;s already in
                  </label>
                </fieldset>
              ))}
              <button type="submit" disabled={busy || counts.length === 0}>{busy ? "Working it out…" : "See my fresh plan"}</button>
            </section>
            {progress && <button type="button" className="text" onClick={() => setStep("progress")}>Back to the fresh plan</button>}
          </form>
        )
      )}

      {step === "preview" && plan && (
        <PreviewView plan={plan} busy={busy} onBack={() => setStep("count")} onStart={start} />
      )}

      {error && <p className="error" role="alert">{error}</p>}
      <p className="trust">{TRUST}</p>
    </div>
  );
}

function PreviewView({ plan, busy, onBack, onStart }: { plan: FreshPlan; busy: boolean; onBack: () => void; onStart: () => void }) {
  const until = plan.nextPayOn ? `until ${plan.nextPayLabel ?? "pay"} on ${day(plan.nextPayOn)}` : "until the month ends";
  return (
    <>
      <section className="hero" aria-label="Your fresh plan">
        <p className="hero-label">{plan.state === "SHORT" ? "Short before pay day" : "To live on each day"}</p>
        <p className="hero-amount">
          <span className="cur">{cur()}</span>{plan.state === "SHORT" ? plan.shortBy.text.replace(`${cur()} `, "") : plan.perDay.text.replace(`${cur()} `, "")}
        </p>
        <p className="hero-sub">{plan.headline}</p>
      </section>

      {plan.notes.map((n) => <p key={n} className="warn-line" style={{ margin: 0 }}>{n}</p>)}

      <section className="card">
        <span className="card-title">Where the money is now</span>
        <div className="rows">
          {plan.accounts.map((a) => (
            <div key={a.accountId} className="row" style={{ display: "grid", gap: 2 }}>
              <span style={{ display: "flex", justifyContent: "space-between" }}><span>{a.label}</span><b>{a.now.text}</b></span>
              <span className="muted" style={{ fontSize: 13 }}>
                {a.recordedSince.minor !== 0
                  ? `Expected ${a.expected.text}: ${a.lastTyped.text} on ${day(a.lastTypedOn)}, less ${a.recordedSince.text} of payments added since.`
                  : `The app had ${a.lastTyped.text} from ${day(a.lastTypedOn)}.`}
                {a.unplaced.minor > 0 ? ` ${a.unplaced.text} we can't place.` : ""}
                {a.extra.minor > 0 ? ` ${a.extra.text} more than expected.` : ""}
              </span>
            </div>
          ))}
          <div className="row total"><span>You have</span><b>{plan.moneyNow.text}</b></div>
          {plan.payComing.map((p) => (
            <div key={p.name + p.on} className="row">
              <span>{p.name} <span className="muted">· {day(p.on)}{p.note ? ` · ${p.note}` : ""}</span></span>
              <b>+{p.amount.text}</b>
            </div>
          ))}
        </div>
      </section>

      <section className="card">
        <span className="card-title">Must pay {until.replace("until", "before")}</span>
        {plan.dues.length === 0 ? <p className="muted" style={{ margin: "6px 0 0" }}>No bills are due before then.</p> : (
          <div className="rows">
            {plan.dues.map((d) => (
              <div key={d.name + d.on} className="row">
                <span>{d.name} <span className="muted">· {day(d.on)}{d.note ? ` · ${d.note}` : ""}</span></span>
                <b>{d.amount.text}</b>
              </div>
            ))}
            <div className="row total"><span>Bills</span><b>{plan.mustPay.text}</b></div>
          </div>
        )}
      </section>

      {plan.state !== "SHORT" && (
        <section className="card">
          <span className="card-title">Your {plan.days} days, budget by budget</span>
          <div className="rows">
            {plan.lines.map((l) => (
              <div key={l.category} className="row">
                <span>{l.label}{plan.state === "TIGHT" && l.usual.minor > 0 && l.amount.minor < l.usual.minor
                  ? <span className="muted"> · usually {l.usual.text}</span> : null}</span>
                <b>{l.amount.minor === 0 ? "Wait until pay day" : l.amount.text}</b>
              </div>
            ))}
            {plan.spare.minor > 0 && <div className="row"><span className="muted">Spare, keep as a cushion</span><b>{plan.spare.text}</b></div>}
            <div className="row total"><span>Left to live on</span><b>{plan.left.text}</b></div>
          </div>
        </section>
      )}

      <section className="card">
        <span className="card-title">What helps</span>
        <ul style={{ margin: "6px 0 0", paddingLeft: 18, display: "grid", gap: 6 }}>
          {plan.tips.map((t) => <li key={t}>{t}</li>)}
        </ul>
      </section>

      <button type="button" onClick={onStart} disabled={busy}>{busy ? "Starting over…" : "Start over with this plan"}</button>
      <button type="button" className="text" onClick={onBack}>Change the numbers</button>
    </>
  );
}

function ProgressView({ p, busy, onAgain, onEnd }: { p: FreshProgress; busy: boolean; onAgain: () => void; onEnd: () => void }) {
  return (
    <>
      <section className="hero" aria-label="Fresh plan so far">
        <p className="hero-label">Fresh plan, until {day(p.until)}</p>
        <p className="hero-amount"><span className="cur">{cur()}</span>{p.perDayNow.text.replace(`${cur()} `, "")}<span className="cur"> a day</span></p>
        <p className="hero-sub">{p.headline}</p>
      </section>
      <section className="card" style={{ display: "grid", gap: 12 }}>
        <span className="card-title">Spent since you started over on {day(p.startedOn)}</span>
        {p.lines.filter((l) => l.amount.minor > 0).map((l) => {
          const base = Math.max(1, l.amount.minor);
          const fill = Math.min(75, (75 * l.spent.minor) / base);
          const past = l.over.minor > 0 ? Math.min(25, (75 * l.over.minor) / base) : 0;
          return <BudgetBar key={l.category} name={l.label} spentMinor={l.spent.minor} limitMinor={l.amount.minor}
            fill={fill} past={past} overMinor={l.over.minor} />;
        })}
        {p.lines.some((l) => l.amount.minor === 0) && (
          <p className="muted" style={{ margin: 0, fontSize: 14 }}>
            Waiting until pay day: {p.lines.filter((l) => l.amount.minor === 0).map((l) => l.label).join(", ")}
            {p.lines.some((l) => l.amount.minor === 0 && l.spent.minor > 0) ? `. Spent on them anyway: ${p.lines.filter((l) => l.amount.minor === 0 && l.spent.minor > 0).map((l) => `${l.label} ${l.spent.text}`).join(", ")}.` : "."}
          </p>
        )}
        <div className="row total" style={{ margin: 0 }}><span>Left of {p.left.text}</span><b>{p.leftNow.text}</b></div>
        {p.unplaced.minor > 0 && <p className="muted" style={{ margin: 0, fontSize: 13 }}>{p.unplaced.text} is saved as &quot;Not sure where&quot;. It doesn&apos;t count here.</p>}
      </section>
      <Link href="/parent/money/add" className="link">Add a spend now ›</Link>
      <button type="button" className="quiet" onClick={onAgain} disabled={busy}>Start over again</button>
      <button type="button" className="text" onClick={onEnd} disabled={busy}>End the fresh plan</button>
    </>
  );
}
