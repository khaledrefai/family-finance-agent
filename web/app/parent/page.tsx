"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { aed, api, MemberView, plain, cur } from "@/lib/api";
import { advice as adviceApi, BudgetMonth, CardCheck, core, dayLongMonth, Overview, useAccounts, useLive, useMoney, WaysToSave } from "@/lib/live";
import { waysToSave } from "@/lib/sample";
import { Chit } from "../chit";
import { MoneyCheck } from "../money-check";
import { BellLink } from "../live-ui";
import { notifyApi, WeekPlan } from "@/lib/push";
import { useLiveEvents } from "@/lib/live-stream";
import { CardWarning, Icon, Loading, Masthead, PayFrom, TRUST, WhySheet } from "../ui";
import { useSession } from "../use-session";
import { FeedbackBanner } from "../feedback-banner";
import { FreshProgress, freshStart } from "@/lib/fresh-start";
import { PayArrived } from "./pay-arrived";
import { BeforePay } from "./before-pay";

// Today answers one question: does anything need me? In this order: the big picture (what is free until pay day,
// then money you have, spent against budgets and saved in goals, and the one thing to do next), pay that came in,
// Needs you (waiting requests, then only the alerts that need a look), what comes out before pay day (Paid on each),
// ways to save (folded until asked for), and what was decided (folded too).
// A covered bill stays in Coming up; colour only marks what is short or over.
// The Waiting list updates live: when a kid asks on their phone, it lands here without a reload (week 5).
// Requests, bills, cards, free cash and the big picture come from the core's money engine.
// Overspend alerts come from the budget engine, and "Ways to save" from the engine with the Planner's words.
// The month the summary link names: today's month in the UAE, like the core's clock.
const THIS_MONTH = new Intl.DateTimeFormat("en-GB", { month: "long", timeZone: "Asia/Dubai" }).format(new Date());

export default function TodayPage() {
  const { me, requests, error, setError, reload } = useSession("PARENT");
  const [members, setMembers] = useState<MemberView[]>([]);
  const [justDecided, setJustDecided] = useState<string | null>(null);
  // Ways to save: each tip can be dismissed or snoozed to next month. Live, the core keeps that for the family.
  // The tips show one at a time; Next idea moves along.
  const [tipState, setTipState] = useState<Record<string, "dismissed" | "snoozed">>({});
  const [snoozed, setSnoozed] = useState(false);
  const [ideaAt, setIdeaAt] = useState(0);
  const [ideaWhy, setIdeaWhy] = useState<Idea | null>(null);
  // Which account a parent would pay a request from. Sample default until requests carry it.
  const [payFrom, setPayFrom] = useState<Record<string, string>>({});
  const [allDecided, setAllDecided] = useState(false);
  const [freeWhy, setFreeWhy] = useState(false);
  const [showIdeas, setShowIdeas] = useState(false);

  const { monthly, bills, raw: cashflow, live: moneyLive, reload: reloadMoney } = useMoney(!!me);
  const { accounts, live: accountsLive } = useAccounts(!!me);
  // The big picture: every figure and the next step come from the core, which also sees the waiting requests
  const { data: overview, setData: setOverview } = useLive<Overview | null>(() => core.overview(), null, !!me);
  const reloadOverview = () => { core.overview().then(setOverview).catch(() => {}); };
  const refreshMoney = () => { reloadMoney(); reloadOverview(); };
  const { data: budgetMonth } = useLive<BudgetMonth | null>(() => adviceApi.budgets(), null, !!me);
  const { data: ways, live: waysLive, setData: setWays } = useLive<WaysToSave | null>(() => adviceApi.waysToSave(), null, !!me);
  // An open "Start over" plan leads, right under the free money: a day's amount until pay day
  const { data: freshPlan } = useLive<FreshProgress | null>(async () => (await freshStart.current()) ?? null, null, !!me);
  const { data: week, setData: setWeek } = useLive<WeekPlan | null>(() => notifyApi.week(), null, !!me);
  // A new bill or budget alert, or a wallet payment, can change this week's figures
  useLiveEvents(["BILL_DUE", "CARD_DUE", "OVERSPEND", "WEEKLY_PLAN", "REQUEST_DECIDED", "REQUEST_WAITING"], () => {
    notifyApi.week().then(setWeek).catch(() => {});
    reloadOverview();
  }, !!me);

  useEffect(() => {
    if (me) api.members().then(setMembers).catch(() => {});
  }, [me]);

  const nameOf = (id: string) => members.find((m) => m.id === id)?.displayName ?? "Someone";

  async function decide(id: string, decision: "approve" | "reject") {
    try {
      await api.decide(id, decision);
      setJustDecided(id);
      await reload();
      reloadOverview();
    } catch (err) {
      setError((err as Error).message);
    }
  }

  async function tip(key: string, action: "dismissed" | "snoozed") {
    if (action === "snoozed") setSnoozed(true);
    if (!waysLive) {
      setTipState((s) => ({ ...s, [key]: action }));
      return;
    }
    try {
      setWays(await (action === "dismissed" ? adviceApi.dismiss(key) : adviceApi.snooze(key)));
    } catch (err) {
      setError((err as Error).message);
    }
  }

  if (!me) return <Loading />;

  // A real family never sees the demo family's sample tips or goal
  const tips = (waysLive && ways
    ? ways.tips
    : me.demo ? waysToSave.tips.map((t) => ({ key: t.id, title: t.title, text: t.text, why: t.why })) : []
  ).filter((t) => !tipState[t.key]);
  const tipMonth = waysLive && ways ? ways.monthLabel : waysToSave.month;
  const ideas: Idea[] = tips.map((t) => ({ key: t.key, title: t.title, text: t.text, why: t.why }));
  const idea = ideas.length ? ideas[ideaAt % ideas.length] : null;
  const pending = requests.filter((r) => r.status === "PENDING");
  const decided = requests.filter((r) => r.status !== "PENDING" && r.id !== justDecided);
  const fresh = requests.find((r) => r.id === justDecided);
  const nextBill = bills[0];
  const tightCard = accounts.find((a) => a.bill && !a.bill.ok);
  const defaultCard = accounts.find((a) => a.kind === "CREDIT_CARD")?.id ?? "visa";

  // Only what needs a look: a bill the reserve won't cover, a card bill that won't be covered, budget alerts.
  const alerts: { key: string; href: string; tone: "warn" | "bad"; icon: "calendar" | "card" | "warn"; title: string; text?: string }[] = [];
  if (moneyLive && nextBill?.state === "short") {
    alerts.push({
      key: "bill", href: "/parent/bills", tone: (nextBill.daysLeft ?? 0) > 14 ? "warn" : "bad", icon: "calendar",
      title: `${nextBill.name} due ${nextBill.daysLeft === 1 ? "tomorrow" : `in ${nextBill.daysLeft} days`}`,
      text: `${aed(nextBill.amountMinor)} still to put aside before ${nextBill.due}. Money shows the month by month plan.`,
    });
  }
  if (tightCard?.bill) {
    alerts.push({
      key: "card", href: "/parent/money/accounts", tone: "bad", icon: "card",
      title: `${tightCard.label} bill due ${tightCard.bill.due}`,
      text: `${aed(tightCard.bill.soFarMinor)} so far, ${aed(tightCard.bill.freeByDueMinor)} free by then.`,
    });
  }
  budgetMonth?.alerts.forEach((b) => alerts.push({
    key: b.category, href: "/parent/money/budgets", tone: b.state === "OVER" ? "bad" : "warn", icon: "warn", title: b.alert ?? b.label,
  }));
  const needsYou = pending.length + alerts.length;
  // Without a bank balance typed in, "free until pay day" would only count bills against nothing, so it goes
  // below zero. Then Today leads with the month and asks for the balance instead.
  const afterPay = cashflow?.untilNextIncome?.freeAfterPay ?? null;
  const pendingPay = cashflow?.untilNextIncome?.payPending?.[0] ?? null;
  const spendable = accountsLive
    ? accounts.filter((a) => a.kind === "CASH" || (a.kind === "BANK" && !a.savings)).map((a) => ({ id: a.id, label: a.label }))
    : [];
  const noBalance = accountsLive && !accounts.some((a) => a.kind === "BANK" || a.kind === "CASH");
  const beforePayShown = !noBalance && !freshPlan && !!cashflow?.untilNextIncome;

  return (
    <div className="stack">
      <Masthead
        title={`Hi ${me.displayName}`}
        sub={me.familyName}
        action={<BellLink />}
      />
      {error && <p className="error" role="alert">{error}</p>}

      <section className="hero" aria-label="Free money">
        {freshPlan ? (
          <>
            {/* After "Start over" the fresh plan's number leads, so Today and the plan never disagree */}
            <p className="hero-label">Fresh plan: left to live on until {dayLongMonth(freshPlan.until)}</p>
            <p className="hero-amount"><span className="cur">{cur()}</span>{plain(freshPlan.leftNow.minor)}</p>
            <p className="hero-sub">
              {freshPlan.over ? freshPlan.headline : `About ${freshPlan.perDayNow.text} a day. Bills before pay day are already taken out.`}
            </p>
            <Link href="/parent/plan/start-over" className="hero-link">See the fresh plan</Link>
          </>
        ) : noBalance ? (
          <>
            <p className="hero-label">Free this month, after bills and budgets</p>
            <p className="hero-amount"><span className="cur">{cur()}</span>{plain(monthly.freeMinor)}</p>
            <p className="hero-sub">
              <Link href="/parent/money/accounts" className="hero-link">Type today&apos;s bank balance</Link> to see what is free until pay day.
            </p>
          </>
        ) : (
          <>
            {afterPay && pendingPay ? (
              <>
                {/* Pay that hasn't landed can't be spent: the big number is what is really there now */}
                <p className="hero-label">Free to spend now</p>
                <p className="hero-amount"><span className="cur">{cur()}</span>{plain(monthly.freeUntilPaydayMinor)}</p>
                <p className="hero-sub">
                  {pendingPay.name} isn&apos;t in your account yet. Once it is, about {afterPay.text} is free
                  {monthly.payday ? ` until pay day on ${monthly.payday}` : ""}.
                </p>
              </>
            ) : (
              <>
                <p className="hero-label">Free to spend until pay day</p>
                <p className="hero-amount"><span className="cur">{cur()}</span>{plain(monthly.freeUntilPaydayMinor)}</p>
                <p className="hero-sub">
                  {monthly.payday ? `Pay day is ${monthly.payday}. ` : ""}{overview ? "" : "After bills, budgets and what is set aside for the big ones."}
                </p>
              </>
            )}
          </>
        )}
        {overview && <BigPicture o={overview} />}
        {!freshPlan && <button type="button" className="hero-link text" onClick={() => setFreeWhy(true)}>What does free mean?</button>}
        {!noBalance && !freshPlan && (
          <Link href="/parent/plan/start-over" className="hero-link">Doesn&apos;t match your bank? Start over</Link>
        )}
      </section>

      {overview && <NextStep step={overview.next} />}

      {!noBalance && (cashflow?.untilNextIncome?.payPending?.length ?? 0) > 0 && (
        <div id="pay-arrived">
          <PayArrived pending={cashflow!.untilNextIncome.payPending!} accounts={spendable} onChanged={refreshMoney} />
        </div>
      )}

      <section id="needs-you">
        <h2 className="first section-head">
          Needs you
          {needsYou > 0 && <span className="count">{needsYou}</span>}
        </h2>
        {fresh && <Chit request={fresh} from={`${nameOf(fresh.requesterId)} asked`} landed />}
        {needsYou === 0 && <p className="empty">Nothing needs you right now. When one of the kids asks for something, it lands here.</p>}
        {pending.map((r) => {
          const from = payFrom[r.id] ?? defaultCard;
          return (
            <Chit key={r.id} request={r} from={`${nameOf(r.requesterId)} asks`} stamp={false}
              corner={<Link href={`/parent/why?id=${r.id}`} className="link">Why this?</Link>}>
              {r.requesterId !== me.memberId && r.childPays ? (
                <>
                  <p className="chit-note">On a yes, it is paid from {r.childPays} (demo money).</p>
                  <div className="chit-actions">
                    <button onClick={() => decide(r.id, "approve")}>Approve</button>
                    <button className="decline" onClick={() => decide(r.id, "reject")}>Decline</button>
                  </div>
                </>
              ) : r.requesterId !== me.memberId ? (
                <>
                  <PayFrom value={from} accounts={accounts} onChange={(id) => setPayFrom((p) => ({ ...p, [r.id]: id }))} />
                  {accountsLive
                    ? <LiveCardWarning accountId={from} amountMinor={r.amountMinor} isCard={accounts.find((a) => a.id === from)?.kind === "CREDIT_CARD"} />
                    : <CardWarning accountId={from} compact />}
                  <div className="chit-actions">
                    <button onClick={() => decide(r.id, "approve")}>Approve</button>
                    <button className="decline" onClick={() => decide(r.id, "reject")}>Decline</button>
                  </div>
                </>
              ) : (
                <p className="chit-note">You asked for this, so the other parent decides.</p>
              )}
            </Chit>
          );
        })}
        {alerts.length > 0 && (
          <div className="list">
            {alerts.map((a) => (
              <Link key={a.key} href={a.href} className={`list-item tone-${a.tone}`}>
                <span className="dot-icon" aria-hidden="true"><Icon name={a.icon} size={18} /></span>
                <span className="body">
                  <b>{a.title}</b>
                  {a.text && <span className="muted">{a.text}</span>}
                </span>
                <span className="chev" aria-hidden="true">›</span>
              </Link>
            ))}
          </div>
        )}
      </section>

      {!noBalance && !freshPlan && cashflow?.untilNextIncome && (
        <BeforePay dues={cashflow.untilNextIncome.dues ?? []} free={cashflow.untilNextIncome.free}
          payday={monthly.payday} typedBeforePay={cashflow.untilNextIncome.typedBeforePay ?? null}
          accounts={spendable} onChanged={refreshMoney} />
      )}
      <p className="muted" style={{ margin: 0 }}><Link href="/parent/bills" className="link">All bills and pay day ›</Link></p>

      <FeedbackBanner memberId={me.memberId} demo={me.demo} />

      {!me.demo && (
        <StartHere
          familyId={me.familyId}
          hasBalance={accountsLive && !noBalance}
          hasSpending={(budgetMonth?.spent.minor ?? 0) > 0}
          kids={members.filter((m) => m.role === "CHILD").map((m) => m.displayName)}
        />
      )}

      <MoneyCheck compact />

      {(!beforePayShown || (week && (week.headline || week.slowDown.length > 0))) && <section className="card" style={{ display: "grid", gap: 6 }}>
        <div className="row" style={{ padding: 0 }}>
          <span className="card-title">{beforePayShown ? "This week" : "Coming up"}</span>
          {week && <span className="muted">{week.label}</span>}
        </div>
        {week && !noBalance && <p style={{ fontSize: 15 }}>{week.headline}</p>}
        <div className="rows">
          {!beforePayShown && bills.slice(0, 3).map((b) => (
            <div className="row" key={b.name + b.due}>
              <span>{b.name}<span className="muted" style={{ display: "block" }}>{b.due}</span></span>
              <span style={{ textAlign: "right" }}>
                <b>{aed(b.amountMinor, { cents: b.amountMinor % 100 !== 0 })}</b>
                <span className={`muted${b.state === "short" ? " over" : ""}`} style={{ display: "block" }}>{b.state === "short" ? "Short" : "Reserved"}</span>
              </span>
            </div>
          ))}
        </div>
        {week && week.slowDown.length > 0 && (
          <>
            <p className="label" style={{ margin: "6px 0 0" }}>Go easy on these this week</p>
            <div className="rows">
              {week.slowDown.map((b) => (
                <div className="row" key={`slow-${b.label}`}>
                  <span>{b.label}<span className="muted" style={{ display: "block" }}>{b.note}</span></span>
                  <b>{b.amount.minor === 0 ? "Pause" : b.amount.text}</b>
                </div>
              ))}
            </div>
          </>
        )}
        {!beforePayShown && <Link href="/parent/bills" className="link">All bills</Link>}
      </section>}

      {idea && !showIdeas && (
        <button type="button" className="disclosure" aria-expanded={false} onClick={() => setShowIdeas(true)}>
          <span className="section-head">Ways to save <span className="count calm">{ideas.length}</span></span>
          <span className="muted">Show</span>
        </button>
      )}
      {idea && showIdeas && (
        <section className="card idea" aria-live="polite">
          <div className="row" style={{ padding: 0 }}>
            <span className="card-title">Ways to save</span>
            <span className="muted">{ideas.length > 1 ? `${(ideaAt % ideas.length) + 1} of ${ideas.length}` : tipMonth}</span>
            <button type="button" className="text" onClick={() => setShowIdeas(false)}>Hide</button>
          </div>
          {snoozed && <p className="muted" role="status">Snoozed tips come back next month.</p>}
          {idea && (
            <>
              <p className="label" style={{ margin: 0 }}>{idea.title}</p>
              <p>{idea.text}</p>
              <div className="tip-actions">
                <button type="button" className="text" onClick={() => setIdeaWhy(idea)}>Why this?</button>
                <button type="button" className="text" onClick={() => tip(idea.key, "snoozed")}>Snooze a month</button>
                <button type="button" className="text" onClick={() => tip(idea.key, "dismissed")}>Dismiss</button>
                {ideas.length > 1 && <button type="button" className="text" onClick={() => setIdeaAt((i) => i + 1)}>Next idea</button>}
              </div>
              {idea.key === "outings" && <Link href="/parent/plan/outings" className="link">Plan cheaper outings ›</Link>}
              <p className="trust">Information only, not financial advice.</p>
            </>
          )}
        </section>
      )}


      {decided.length > 0 && (
        <section>
          <button type="button" className="disclosure" aria-expanded={allDecided} onClick={() => setAllDecided((v) => !v)}>
            <span className="section-head">Decided <span className="count calm">{decided.length}</span></span>
            <span className="muted">{allDecided ? "Hide" : "Show"}</span>
          </button>
          {allDecided && (
            <div style={{ marginTop: 12 }}>
              {decided.map((r) => (
                <Chit key={r.id} request={r} from={nameOf(r.requesterId)} small />
              ))}
            </div>
          )}
        </section>
      )}

      <Link href="/parent/summary" className="link">See {THIS_MONTH}&apos;s family summary so far</Link>
      <p className="trust">{TRUST}</p>
      {freeWhy && (
        <WhySheet
          title="What free means"
          groups={[
            {
              heading: `The whole of ${THIS_MONTH}`,
              rows: [
                { label: "Coming in", value: aed(monthly.incomeMinor) },
                { label: "Bills and reserves", value: aed(-monthly.commitmentsMinor) },
                { label: "Everyday budgets", value: aed(-monthly.everydayMinor) },
                { label: "Free this month", value: aed(monthly.freeMinor), good: monthly.freeMinor >= 0 },
              ],
            },
            ...(cashflow && !noBalance ? [{
              heading: monthly.payday ? `Until pay day, ${monthly.payday}` : "Until pay day",
              rows: [
                ...cashflow.untilNextIncome.why.map((l) => ({ label: l.label, value: l.amount.text })),
                { label: "Free to spend now", value: aed(monthly.freeUntilPaydayMinor), good: monthly.freeUntilPaydayMinor >= 0, over: monthly.freeUntilPaydayMinor < 0 },
                ...(afterPay && pendingPay ? [{ label: `Free once ${pendingPay.name} is in`, value: afterPay.text }] : []),
              ],
            }] : []),
          ]}
          footer="Free until pay day is what you can spend now without touching money the bills need. The month figure is what the plan leaves for goals and fun once every bill and budget is paid."
          onClose={() => setFreeWhy(false)}
        />
      )}

      {ideaWhy && (
        <WhySheet
          title="Why this tip"
          groups={[{ heading: "The numbers behind it", rows: ideaWhy.why }]}
          onClose={() => setIdeaWhy(null)}
        />
      )}
    </div>
  );
}

// A new family's first week: three things that make the rest of the app make sense. Each one ticks itself when
// the app can see it is done (a bank balance, one spending); the kids' logins are ticked by hand. The card goes
// when all three are done, or when the parent closes it. Kept per browser: it is only a hint.
function StartHere({ familyId, hasBalance, hasSpending, kids }: { familyId: string; hasBalance: boolean; hasSpending: boolean; kids: string[] }) {
  const key = `ffa.start.${familyId}`;
  const [state, setState] = useState<{ logins?: boolean; closed?: boolean } | null>(null);
  useEffect(() => {
    try {
      setState(JSON.parse(localStorage.getItem(key) ?? "{}"));
    } catch {
      setState({});
    }
  }, [key]);
  const save = (next: { logins?: boolean; closed?: boolean }) => {
    setState(next);
    try {
      localStorage.setItem(key, JSON.stringify(next));
    } catch {
      /* only a hint: fine if it comes back */
    }
  };
  if (!state || state.closed) return null;
  const steps = [
    { id: "balance", done: hasBalance, title: "Type today's bank balance", text: "Then Today can say what is free until pay day.", href: "/parent/money/accounts" },
    { id: "spend", done: hasSpending, title: "Add one spending", text: "A receipt photo, or type it: \"groceries 240\".", href: "/parent/money/add" },
    ...(kids.length ? [{
      id: "logins", done: !!state.logins, title: `Give ${kids.join(" and ")} their logins`,
      text: "They log in on their own phone and tell the camel what they buy.", href: null,
    }] : []),
  ];
  if (steps.every((x) => x.done)) return null;
  return (
    <section className="card start-here" aria-label="Start here">
      <div className="row" style={{ padding: 0 }}>
        <span className="card-title">Start here</span>
        <button type="button" className="text" onClick={() => save({ ...state, closed: true })}>Hide</button>
      </div>
      <ol className="start-steps">
        {steps.map((x) => (
          <li key={x.id} className={x.done ? "done" : undefined}>
            <span className="tick" aria-hidden="true">{x.done ? "✓" : ""}</span>
            <span>
              {x.href && !x.done ? <Link href={x.href} className="link"><b>{x.title}</b></Link> : <b>{x.title}</b>}
              <span className="muted" style={{ display: "block" }}>{x.text}</span>
              {x.id === "logins" && !x.done && (
                <button type="button" className="text" onClick={() => save({ ...state, logins: true })}>Done</button>
              )}
            </span>
          </li>
        ))}
      </ol>
    </section>
  );
}

type Idea = { key: string; title: string; text: string; why: { label: string; value: string }[] };

// The engine's card check for one request on one card: shown only when the bill would not be covered.
function LiveCardWarning({ accountId, amountMinor, isCard }: { accountId: string; amountMinor: number; isCard: boolean }) {
  const [check, setCheck] = useState<CardCheck | null>(null);
  useEffect(() => {
    setCheck(null);
    if (!isCard || amountMinor <= 0) return;
    core.cardCheck(accountId, (amountMinor / 100).toFixed(2)).then(setCheck).catch(() => setCheck(null));
  }, [accountId, amountMinor, isCard]);
  return (
    <CardWarning accountId={accountId} compact live={check && {
      card: check.card, due: dayLongMonth(check.dueOn), withMinor: check.billWith.minor, freeByDueMinor: check.freeByDue.minor, fits: check.fits,
    }} />
  );
}

// The big picture under the free number: three figures a parent can tap for the details. Saved sits in the goals and
// may be in the same bank accounts, so it is never added to what you have.
function BigPicture({ o }: { o: Overview }) {
  return (
    <div className="big-picture" aria-label="Big picture">
      <Link href="/parent/money/accounts" className="bp-tile">
        <span className="bp-label">You have</span>
        <b className="bp-value">{o.hasBalance ? o.have.text : "Not typed yet"}</b>
        <span className="bp-sub">
          {o.cards > 0 && o.owedOnCards.minor > 0 ? `Cards owe ${o.owedOnCards.text}` : "Banks and cash"}
        </span>
      </Link>
      <Link href="/parent/money/budgets" className="bp-tile">
        <span className="bp-label">Paid out this month</span>
        <b className="bp-value">{o.paidOut.text}</b>
        <span className={`bp-sub${o.overBudget ? " bp-over" : ""}`}>
          {o.budgeted.minor > 0 ? `${o.spent.text} of ${o.budgeted.text} budgets` : "No budgets yet"}
          {o.outsideBudgets.minor > 0 ? `, ${o.outsideBudgets.text} outside them` : ""}
        </span>
        {o.budgeted.minor > 0 && (
          <span className="bp-bar" aria-hidden="true"><span style={{ width: `${Math.min(o.spentPercent, 100)}%` }} className={o.overBudget ? "over" : undefined} /></span>
        )}
      </Link>
      <Link href="/parent/plan" className="bp-tile">
        <span className="bp-label">Saved</span>
        <b className="bp-value">{o.saved.text}</b>
        <span className="bp-sub">
          {o.goals > 0 ? `of ${o.savedTarget.text} in ${o.goals === 1 ? "1 goal" : `${o.goals} goals`}` : "No goals yet"}
        </span>
        {o.goals > 0 && (
          <span className="bp-bar" aria-hidden="true"><span style={{ width: `${Math.min(o.savedPercent, 100)}%` }} /></span>
        )}
      </Link>
    </div>
  );
}

// Do this next: only the most urgent step, as the core picked it, with one button.
function NextStep({ step }: { step: Overview["next"] }) {
  return (
    <section className={`card next-step tone-${step.tone}`} aria-label="Do this next">
      <span className="label" style={{ margin: 0 }}>Do this next</span>
      <b className="next-title">{step.title}</b>
      <span className="muted">{step.text}</span>
      {step.href && step.button && (
        step.href.startsWith("#")
          ? <a href={step.href} className="btn quiet next-btn">{step.button}</a>
          : <Link href={step.href} className="btn quiet next-btn">{step.button}</Link>
      )}
    </section>
  );
}
