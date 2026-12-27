"use client";

import { useEffect, useState } from "react";
import { Me, cur, uaeFeatures } from "@/lib/api";
import { day } from "@/lib/live";
import { Answers, interviewApi, InterviewDraft, Login, typed } from "@/lib/setup";
import { HOW_OFTEN, today } from "../plan-forms";
import { TRUST } from "../ui";
import { showSaved } from "@/lib/saved";

// The setup interview: a few questions about the family first, then one draft of everything (logins, income, bills,
// budgets) for the parent to check. The Planner picks how roomy each budget starts and says why; the core works out
// every amount. Nothing is saved until the parent presses Confirm.

const SAVED = "ffc.setup.interview";
const AGES = Array.from({ length: 18 }, (_, k) => k);
const DAYS = Array.from({ length: 31 }, (_, k) => k + 1);

type Child = Answers["children"][number];

function blank(me: Me): Answers {
  return {
    parents: [{ name: me.displayName }],
    children: [],
    home: { kind: "RENT", cheques: 4, nextCheque: today(30) },
    pay: [{ parent: 0, monthly: "", variable: false, payDay: 25 }],
    car: true,
    notes: "",
  };
}

// A password a parent can read out to a child or write down: two words and four digits
function suggestPassword(): string {
  const words = ["camel", "falcon", "palm", "dune", "pearl", "oasis", "dhow", "date", "sand", "star", "moon", "gazelle"];
  const r = new Uint32Array(3);
  crypto.getRandomValues(r);
  return `${words[r[0] % words.length]}-${words[r[1] % words.length]}-${String(1000 + (r[2] % 9000))}`;
}

export function Interview({ me, onDone, onSteps, onPhase }: {
  me: Me; onDone: () => void; onSteps: () => void; onPhase: (checking: boolean) => void;
}) {
  const [a, setA] = useState<Answers>(() => blank(me));
  const [draft, setDraft] = useState<InterviewDraft | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    try {
      const saved = sessionStorage.getItem(SAVED);
      if (saved) setA(JSON.parse(saved));
    } catch {
      // nothing saved, or saved by an older version: start fresh
    }
  }, []);
  useEffect(() => {
    sessionStorage.setItem(SAVED, JSON.stringify(a));
  }, [a]);
  useEffect(() => {
    onPhase(draft !== null);
  }, [draft, onPhase]);

  async function makeDraft(e: React.FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      setDraft(await interviewApi.draft(clean(a)));
      window.scrollTo(0, 0);
    } catch (err) {
      setError((err as Error).message);
    }
    setBusy(false);
  }

  if (draft) {
    return <Review draft={draft} answers={draft.answers ?? clean(a)} onBack={() => setDraft(null)}
      onDone={() => { sessionStorage.removeItem(SAVED); onDone(); }} />;
  }
  return <Questions a={a} setA={setA} busy={busy} error={error} onSubmit={makeDraft} onSteps={onSteps} />;
}

// Has this month's pay day come yet? Only then does "has it arrived?" make sense
const payDayPassed = (payDay: number) => new Date().getDate() >= payDay;

// The monthly bills the parent filled in, by the key the core uses for "not paid yet"
function monthlyBills(a: Answers): { key: string; label: string }[] {
  const filled = (v?: string) => (v ?? "").trim() !== "";
  return [
    a.home.kind === "MORTGAGE" && filled(a.home.mortgageMonthly) ? { key: "MORTGAGE", label: "Home loan" } : null,
    a.car && filled(a.carLoanMonthly) ? { key: "CAR_LOAN", label: "Car loan" } : null,
    filled(a.helperMonthly) ? { key: "HELPER", label: "Helper or nanny" } : null,
    filled(a.utilitiesMonthly) ? { key: "UTILITIES", label: uaeFeatures() ? "DEWA" : "Electricity and water" } : null,
    filled(a.phoneMonthly) ? { key: "PHONE", label: "Phone and internet" } : null,
  ].filter((b): b is { key: string; label: string } => b !== null);
}

// Leave out what doesn't apply, so the core only reads what the parent meant
function clean(a: Answers): Answers {
  const two = a.parents.length > 1 && a.parents[1].name.trim() !== "";
  const bills = monthlyBills(a).map((b) => b.key);
  return {
    ...a,
    parents: two ? a.parents : a.parents.slice(0, 1),
    pay: a.pay.filter((p) => p.monthly.trim() !== "" && (p.parent === 0 || two))
      .map((p) => (p.variable ? p : { ...p, carefulMonth: undefined }))
      .map((p) => (payDayPassed(p.payDay) ? p : { ...p, arrived: undefined })),
    children: a.children.map((c) => (c.inSchool ? c : { ...c, schoolFeeYearly: undefined })),
    carLoanMonthly: a.car ? a.carLoanMonthly : undefined,
    unpaid: (a.unpaid ?? []).filter((k) => bills.includes(k)),
  };
}

// ---------------------------------------------------------------- the questions

function Questions({ a, setA, busy, error, onSubmit, onSteps }: {
  a: Answers; setA: (a: Answers) => void; busy: boolean; error: string | null;
  onSubmit: (e: React.FormEvent) => void; onSteps: () => void;
}) {
  const two = a.parents.length > 1;
  const setChild = (k: number, c: Partial<Child>) => setA({ ...a, children: a.children.map((x, j) => (j === k ? { ...x, ...c } : x)) });
  const pay = (k: number) => a.pay.find((p) => p.parent === k) ?? { parent: k, monthly: "", variable: false, payDay: 25 };
  const setPay = (k: number, p: Partial<Answers["pay"][number]>) =>
    setA({ ...a, pay: [...a.pay.filter((x) => x.parent !== k), { ...pay(k), ...p }].sort((x, y) => x.parent - y.parent) });
  const home = a.home;
  const setHome = (h: Partial<Answers["home"]>) => setA({ ...a, home: { ...home, ...h } });

  return (
    <form className="stack" onSubmit={onSubmit}>
      <p className="lede" style={{ marginBottom: 0 }}>
        A few questions about your family. From your answers the app drafts the logins, income, bills and first budgets.
        You check all of it before anything is saved.
      </p>

      {/* 1. the family */}
      <section className="panel setup-form">
        <strong>Who is in the family</strong>
        <div className="two">
          <label>
            Your first name
            <input value={a.parents[0].name} onChange={(e) => setA({ ...a, parents: [{ ...a.parents[0], name: e.target.value }, ...a.parents.slice(1)] })} maxLength={80} required />
          </label>
          {two && (
            <label>
              The other parent
              <input value={a.parents[1].name} onChange={(e) => setA({ ...a, parents: [a.parents[0], { ...a.parents[1], name: e.target.value }] })}
                maxLength={80} placeholder="First name" required />
            </label>
          )}
        </div>
        <label className="check">
          <input type="checkbox" checked={two} onChange={(e) => setA({
            ...a, parents: e.target.checked ? [a.parents[0], { name: "" }] : a.parents.slice(0, 1),
          })} />
          <span>There is another parent who should use the app</span>
        </label>

        {a.children.map((c, k) => (
          <div key={k} className="card" style={{ display: "grid", gap: 10, padding: 12 }}>
            <div className="two">
              <label>
                Child&apos;s first name
                <input value={c.name} onChange={(e) => setChild(k, { name: e.target.value })} maxLength={80} required />
              </label>
              <label>
                Age
                <select value={c.age ?? ""} onChange={(e) => setChild(k, { age: e.target.value === "" ? null : Number(e.target.value) })} required>
                  <option value="" disabled>Pick</option>
                  {AGES.map((n) => <option key={n} value={n}>{n}</option>)}
                </select>
              </label>
            </div>
            <label className="check">
              <input type="checkbox" checked={c.inSchool} onChange={(e) => setChild(k, { inSchool: e.target.checked })} />
              <span>Goes to a school we pay fees for</span>
            </label>
            {c.inSchool && (
              <div className="two">
                <label>
                  School fees a year ({cur()})
                  <input inputMode="decimal" value={c.schoolFeeYearly ?? ""} onChange={(e) => setChild(k, { schoolFeeYearly: e.target.value })}
                    placeholder="45,000" maxLength={14} required />
                </label>
                <label>
                  Paid
                  <select value={c.terms ?? 3} onChange={(e) => setChild(k, { terms: Number(e.target.value) })}>
                    <option value={3}>Each term (3 a year)</option>
                    <option value={1}>Once a year</option>
                  </select>
                </label>
              </div>
            )}
            <button type="button" className="text" style={{ justifySelf: "start" }}
              onClick={() => setA({ ...a, children: a.children.filter((_, j) => j !== k) })}>Remove {c.name || "this child"}</button>
          </div>
        ))}
        {a.children.length < 6 && (
          <button type="button" className="quiet" onClick={() => setA({ ...a, children: [...a.children, { name: "", age: null, inSchool: true, terms: 3 }] })}>
            {a.children.length ? "Add another child" : "Add a child"}
          </button>
        )}
        <span className="muted" style={{ fontSize: 13 }}>Kids from 6 get their own login. Younger ones count in the budgets.</span>
      </section>

      {/* 2. the home */}
      <section className="panel setup-form">
        <strong>Your home</strong>
        <div className="chips" role="radiogroup" aria-label="Your home" style={{ marginBottom: 0 }}>
          {([["RENT", "We rent"], ["MORTGAGE", "Home loan"], ["OWNED", "We own it"], ["FAMILY", "Family home, no rent"]] as const).map(([k, label]) => (
            <button key={k} type="button" role="radio" aria-checked={home.kind === k} className={`chip${home.kind === k ? " on" : ""}`}
              onClick={() => setHome({ kind: k })}>{label}</button>
          ))}
        </div>
        {home.kind === "RENT" && (
          <>
            <div className="two">
              <label>
                Rent a year ({cur()})
                <input inputMode="decimal" value={home.rentYearly ?? ""} onChange={(e) => setHome({ rentYearly: e.target.value })} placeholder="120,000" maxLength={14} required />
              </label>
              <label>
                Paid in
                <select value={home.cheques ?? 4} onChange={(e) => setHome({ cheques: Number(e.target.value) })}>
                  {[1, 2, 4, 6, 12].map((n) => <option key={n} value={n}>{n} {n === 1 ? "cheque" : "cheques"}</option>)}
                </select>
              </label>
            </div>
            <label>
              Next cheque
              <input type="date" value={home.nextCheque ?? ""} min={today(1)} onChange={(e) => setHome({ nextCheque: e.target.value })} />
            </label>
          </>
        )}
        {home.kind === "MORTGAGE" && (
          <label>
            Home loan each month ({cur()})
            <input inputMode="decimal" value={home.mortgageMonthly ?? ""} onChange={(e) => setHome({ mortgageMonthly: e.target.value })} placeholder="7,500" maxLength={14} required />
          </label>
        )}
      </section>

      {/* 3. pay */}
      <section className="panel setup-form">
        <strong>Money coming in</strong>
        {(two ? [0, 1] : [0]).map((k) => {
          const p = pay(k);
          const who = k === 0 ? "Your" : `${a.parents[1].name || "The other parent"}'s`;
          return (
            <div key={k} style={{ display: "grid", gap: 10 }}>
              <div className="two">
                <label>
                  {who} take-home pay a month ({cur()})
                  <input inputMode="decimal" value={p.monthly} onChange={(e) => setPay(k, { monthly: e.target.value })}
                    placeholder={k === 0 ? "28,000" : "Leave empty if none"} maxLength={14} required={k === 0} />
                </label>
                <label>
                  Pay day
                  <select value={p.payDay} onChange={(e) => setPay(k, { payDay: Number(e.target.value) })}>
                    {DAYS.map((d) => <option key={d} value={d}>{d}</option>)}
                  </select>
                </label>
              </div>
              <label className="check">
                <input type="checkbox" checked={p.variable} onChange={(e) => setPay(k, { variable: e.target.checked })} />
                <span>It changes month to month (commission or sales)</span>
              </label>
              {payDayPassed(p.payDay) && p.monthly.trim() !== "" && (
                <div style={{ display: "grid", gap: 6 }}>
                  <span>Is this month&apos;s pay in the bank yet?</span>
                  <div className="chips" role="radiogroup" aria-label={`${who} pay this month`} style={{ marginBottom: 0 }}>
                    {([[true, "Yes, it's in"], [false, "Not yet"]] as const).map(([v, label]) => (
                      <button key={label} type="button" role="radio" aria-checked={(p.arrived ?? true) === v}
                        className={`chip${(p.arrived ?? true) === v ? " on" : ""}`} onClick={() => setPay(k, { arrived: v })}>{label}</button>
                    ))}
                  </div>
                </div>
              )}
              {p.variable && (
                <label>
                  A careful month, a slow one ({cur()}, optional)
                  <input inputMode="decimal" value={p.carefulMonth ?? ""} onChange={(e) => setPay(k, { carefulMonth: e.target.value })} maxLength={14} />
                </label>
              )}
            </div>
          );
        })}
      </section>

      {/* 4. the usual bills */}
      <section className="panel setup-form">
        <strong>Other regular bills</strong>
        <label className="check">
          <input type="checkbox" checked={a.car} onChange={(e) => setA({ ...a, car: e.target.checked })} />
          <span>We have a car</span>
        </label>
        <div className="two">
          {a.car && (
            <label>
              Car loan a month ({cur()})
              <input inputMode="decimal" value={a.carLoanMonthly ?? ""} onChange={(e) => setA({ ...a, carLoanMonthly: e.target.value })} placeholder="None" maxLength={14} />
            </label>
          )}
          <label>
            Helper or nanny a month ({cur()})
            <input inputMode="decimal" value={a.helperMonthly ?? ""} onChange={(e) => setA({ ...a, helperMonthly: e.target.value })} placeholder="None" maxLength={14} />
          </label>
          <label>
            {uaeFeatures() ? "DEWA" : "Electricity and water"} a month, roughly ({cur()})
            <input inputMode="decimal" value={a.utilitiesMonthly ?? ""} onChange={(e) => setA({ ...a, utilitiesMonthly: e.target.value })} placeholder="900" maxLength={14} />
          </label>
          <label>
            Phone and internet a month ({cur()})
            <input inputMode="decimal" value={a.phoneMonthly ?? ""} onChange={(e) => setA({ ...a, phoneMonthly: e.target.value })} placeholder="450" maxLength={14} />
          </label>
        </div>
        {monthlyBills(a).length > 0 && (
          <div style={{ display: "grid", gap: 6 }}>
            <span>Paid already this month? Untick any that are still to pay.</span>
            {monthlyBills(a).map((b) => {
              const unpaid = (a.unpaid ?? []).includes(b.key);
              return (
                <label className="check" key={b.key}>
                  <input type="checkbox" checked={!unpaid} onChange={(e) => setA({
                    ...a, unpaid: e.target.checked ? (a.unpaid ?? []).filter((x) => x !== b.key) : [...(a.unpaid ?? []), b.key],
                  })} />
                  <span>{b.label} is paid this month</span>
                </label>
              );
            })}
          </div>
        )}
        <label>
          Anything else we should know? (optional)
          <textarea value={a.notes ?? ""} onChange={(e) => setA({ ...a, notes: e.target.value })} maxLength={1500} rows={3}
            placeholder="For example: we pay 300 a month for the gym, and car insurance of 2,400 a year." />
        </label>
      </section>

      {/* 5. money today */}
      <section className="panel setup-form">
        <strong>Money you have today</strong>
        <span className="muted" style={{ fontSize: 13 }}>So the plan starts from what is really there, not from a full month.</span>
        <div className="two">
          <label>
            In the bank now, all current accounts ({cur()})
            <input inputMode="decimal" value={a.bankNow ?? ""} onChange={(e) => setA({ ...a, bankNow: e.target.value })} placeholder="2,500" maxLength={14} required />
          </label>
          <label>
            Cash at home ({cur()}, optional)
            <input inputMode="decimal" value={a.cashNow ?? ""} onChange={(e) => setA({ ...a, cashNow: e.target.value })} placeholder="None" maxLength={14} />
          </label>
        </div>
      </section>

      {error && <p className="error" role="alert">{error}</p>}
      <button type="submit" disabled={busy}>{busy ? "The Planner is arranging your budgets…" : "Draft our setup"}</button>
      <button type="button" className="text" style={{ justifySelf: "start" }} onClick={onSteps}>I&apos;d rather fill it in step by step</button>
    </form>
  );
}

// ---------------------------------------------------------------- the draft to check

function Review({ draft, answers, onBack, onDone }: { draft: InterviewDraft; answers: Answers; onBack: () => void; onDone: () => void }) {
  const d = draft.draft;
  const withLogin = d.people.filter((p) => p.login);
  const [logins, setLogins] = useState<Record<string, Login>>(() => Object.fromEntries(withLogin.map((p) => [p.key, {
    key: p.key, username: draft.usernames[p.key] ?? "", password: suggestPassword(), consent: false,
  }])));
  const [lines, setLines] = useState<Record<string, string>>(() => Object.fromEntries(d.budgets.lines.map((l) => [l.category, typed(l.amount)])));
  const [pocket, setPocket] = useState<Record<string, string>>(() => Object.fromEntries(d.pocket.map((p) => [p.key, typed(p.weekly)])));
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const setLogin = (key: string, l: Partial<Login>) => setLogins({ ...logins, [key]: { ...logins[key], ...l } });

  async function confirm() {
    setBusy(true);
    setError(null);
    try {
      await interviewApi.confirm({
        answers, levels: d.levels, reasons: d.reasons,
        lines: Object.entries(lines).map(([category, amount]) => ({ category, amount })),
        pocket: Object.entries(pocket).map(([key, weekly]) => ({ key, weekly })),
        logins: Object.values(logins),
      });
      showSaved("Saved. Your family plan is set up.");
      onDone();
    } catch (err) {
      setError((err as Error).message);
      setBusy(false);
    }
  }

  return (
    <>
      <p className="lede" style={{ marginBottom: 0 }}>
        Here is your family&apos;s setup, drafted from your answers. Change what you like, then confirm.
      </p>
      {draft.words && <p className="planner-words">{draft.words}</p>}
      {d.notes.map((n) => <p key={n} className="warn-line" style={{ margin: 0 }}>{n}</p>)}

      {/* the people and their logins */}
      <section className="card" style={{ paddingTop: 4, paddingBottom: 4 }}>
        <span className="card-title" style={{ display: "block", paddingTop: 10 }}>The family</span>
        {d.people.map((p) => {
          const l = logins[p.key];
          return (
            <div className="setup-line" key={p.key} style={{ gridTemplateColumns: "1fr" }}>
              <span><b>{p.name}</b> · {p.role === "PARENT" ? "parent" : `child, ${p.age}`} <span className="muted">· {p.note}</span></span>
              {l && (
                <div style={{ display: "grid", gap: 8 }}>
                  <div className="two">
                    <label>
                      Username
                      <input value={l.username} onChange={(e) => setLogin(p.key, { username: e.target.value })} autoCapitalize="none" maxLength={30} required />
                    </label>
                    <label>
                      Password
                      <input value={l.password} onChange={(e) => setLogin(p.key, { password: e.target.value })} autoComplete="off"
                        minLength={p.role === "CHILD" ? 6 : 8} maxLength={72} required />
                    </label>
                  </div>
                  {p.role === "PARENT" && (
                    <label>
                      Their email (optional)
                      <input type="email" value={l.email ?? ""} onChange={(e) => setLogin(p.key, { email: e.target.value })} maxLength={160} />
                    </label>
                  )}
                  {p.role === "CHILD" && (
                    <label className="check">
                      <input type="checkbox" checked={l.consent} onChange={(e) => setLogin(p.key, { consent: e.target.checked })} />
                      <span>
                        I am {p.name}&apos;s parent. I agree to them having their own account, and to the app&apos;s AI reading
                        what they type so it can answer them. We keep only their first name, age group and login.
                      </span>
                    </label>
                  )}
                </div>
              )}
            </div>
          );
        })}
        {withLogin.length > 0 && (
          <p className="muted" style={{ fontSize: 13, margin: "6px 0 10px" }}>Write the usernames and passwords down now, and give them to each person yourself.</p>
        )}
      </section>

      {d.moneyNow && (
        <section className="card" style={{ paddingTop: 4, paddingBottom: 4 }}>
          <span className="card-title" style={{ display: "block", paddingTop: 10 }}>Money you have today</span>
          <div className="row"><span>In the bank</span><b className="num">{d.moneyNow.bank.text}</b></div>
          {d.moneyNow.cash.minor > 0 && <div className="row"><span>Cash at home</span><b className="num">{d.moneyNow.cash.text}</b></div>}
          <p className="muted" style={{ margin: "6px 0 10px", fontSize: 13 }}>
            Saved as your current account{d.moneyNow.cash.minor > 0 ? " and cash" : ""}. Update them any time in Money, Accounts.
          </p>
        </section>
      )}

      {/* money in */}
      <section className="card" style={{ paddingTop: 4, paddingBottom: 4 }}>
        <span className="card-title" style={{ display: "block", paddingTop: 10 }}>Money coming in</span>
        {d.incomes.map((i) => (
          <div className="setup-line" key={i.name}>
            <span><b>{i.name}</b></span>
            <b className="num">{i.planned.text}</b>
            <span className="muted">{i.note} · next on {day(i.nextOn)}</span>
          </div>
        ))}
      </section>

      {/* bills */}
      {d.bills.length > 0 && (
        <section className="card" style={{ paddingTop: 4, paddingBottom: 4 }}>
          <span className="card-title" style={{ display: "block", paddingTop: 10 }}>Big regular bills</span>
          {d.bills.map((b) => (
            <div className="setup-line" key={b.name}>
              <span><b>{b.name}</b> · {b.kindLabel}</span>
              <b className="num">{b.amount.text}</b>
              <span className="muted">
                {b.frequency === "CUSTOM" ? `${b.dates.length} payments a year` : HOW_OFTEN[b.frequency] ?? b.frequency}
                {" "}· next on {day(b.nextDueOn)} · {b.why}
              </span>
            </div>
          ))}
          <div className="row total" style={{ padding: "10px 0" }}><span>Put aside for bills each month</span><b>{d.billsMonthly.text}</b></div>
        </section>
      )}

      {/* budgets the Planner arranged */}
      <section className="card" style={{ paddingTop: 4, paddingBottom: 4 }}>
        <span className="card-title" style={{ display: "block", paddingTop: 10 }}>First budgets, each month</span>
        {d.budgets.lines.map((l) => (
          <div className="setup-line" key={l.category}>
            <span><b>{l.label}</b> · {l.bucket === "FUN" ? "fun" : "everyday"}</span>
            <span className="money-input">
              <span>{cur()}</span>
              <input inputMode="decimal" aria-label={`${l.label} a month, ${cur()}`} value={lines[l.category] ?? ""}
                onChange={(e) => setLines({ ...lines, [l.category]: e.target.value })} maxLength={12} />
            </span>
            <span className="muted">{l.reason}</span>
          </div>
        ))}
        <p className="muted" style={{ margin: "6px 0 10px", fontSize: 13 }}>{d.budgets.note}</p>
      </section>

      {d.pocket.length > 0 && (
        <section className="card" style={{ paddingTop: 4, paddingBottom: 4 }}>
          <span className="card-title" style={{ display: "block", paddingTop: 10 }}>Pocket money each week</span>
          {d.pocket.map((p) => (
            <div className="setup-line" key={p.key}>
              <span><b>{p.name}</b></span>
              <span className="money-input">
                <span>{cur()}</span>
                <input inputMode="decimal" aria-label={`${p.name}'s pocket money a week, ${cur()}`} value={pocket[p.key] ?? ""}
                  onChange={(e) => setPocket({ ...pocket, [p.key]: e.target.value })} maxLength={10} />
              </span>
              <span className="muted">{p.reason}</span>
            </div>
          ))}
        </section>
      )}

      <p className="trust">{TRUST} This is a draft until you confirm it. You can change any of it later in Plan.</p>
      {error && <p className="error" role="alert">{error}</p>}
      <div className="actions">
        <button type="button" className="text" onClick={onBack} disabled={busy}>Back to the questions</button>
        <button type="button" onClick={confirm} disabled={busy}>{busy ? "Saving…" : "Confirm and go on"}</button>
      </div>
    </>
  );
}
