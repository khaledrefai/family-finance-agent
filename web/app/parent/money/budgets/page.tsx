"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { aed, cur } from "@/lib/api";
import { advice, AllOut, BUCKET_STYLE, BucketSpend, BucketSpendTable, BudgetMonth, MoneyView, useLive } from "@/lib/live";
import { MealsBoard, mealsApi } from "@/lib/meals";
import { budgets } from "@/lib/sample";
import { BudgetBar, Loading } from "../../../ui";
import { useSession } from "../../../use-session";
import { MoneyHeader } from "../money-tabs";

// Budgets: spent so far against each limit, and six months of everyday spending against the budget.
// The bars and the overspend alerts are live (tap one for its payments) from the budget engine, and this week's food from the saved dinner plan;
// the history is a sample.
export default function BudgetsPage() {
  const { me } = useSession("PARENT");
  const { data: month, live } = useLive<BudgetMonth | null>(() => advice.budgets(), null, !!me);
  // Everything paid out this month, budgets or not: charity, pocket money, shopping and bills marked paid too
  const { data: allOut } = useLive<AllOut | null>(() => advice.allOut(), null, !!me);
  // Planned, spent and left for every money bucket, with its budgets underneath
  const { data: byBucket } = useLive<BucketSpendTable | null>(() => advice.byBucket(), null, !!me);
  const [meals, setMeals] = useState<MealsBoard | null>(null);
  useEffect(() => {
    if (me) mealsApi.board().then(setMeals).catch(() => {});
  }, [me]);
  if (!me) return <Loading />;
  const bars = live && month
    ? month.lines.map((l) => ({ name: l.label, spentMinor: l.spent.minor, limitMinor: l.limit.minor, fill: l.fillBp / 100,
        past: l.pastBp / 100, overMinor: l.over.minor || undefined, href: `/parent/money/budgets/spending?c=${l.category}` }))
    : budgets.items;

  return (
    <div className="stack">
      <MoneyHeader sub={live && month ? `${month.monthLabel} · ${month.daysLeft} days to go` : `October · ${budgets.daysLeft} days to go`} />

      {byBucket && <PlanVsSpent t={byBucket} />}

      {allOut && <EverythingOut a={allOut} />}

      <section className="card">
        <div className="row" style={{ padding: 0 }}>
          <p className="card-title">Spent so far against each budget</p>
          {live && <Link href="/parent/money/budgets/change" className="link">Change budgets ›</Link>}
        </div>
        <p className="muted" style={{ margin: "2px 0 6px" }}>The dark line is the limit. Red is over it.{live && " Tap a budget to see every payment in it."}</p>
        {bars.map((b) => (
          <BudgetBar key={b.name} {...b} />
        ))}
        {live && month?.alerts.map((b) => (
          <p key={b.category} className={b.state === "OVER" ? "over" : undefined} style={{ fontSize: 14, margin: "6px 0 0" }}>{b.alert}</p>
        ))}
        <p className="trust" style={{ marginTop: 6 }}>All amounts in {cur()}, from receipts, statements and payments you added.</p>
      </section>

      {meals && <FoodWeek meals={meals} />}
    </div>
  );
}

// One simple table: each money bucket with what was planned, spent and is left this month, and its budgets under it.
// Tap a budget for its payments. Goals and set aside for investing keep money, so they have no spent number.
function PlanVsSpent({ t }: { t: BucketSpendTable }) {
  return (
    <section className="card" aria-label="Planned and spent by bucket" style={{ display: "grid", gap: 6 }}>
      <div className="row" style={{ padding: 0 }}>
        <span className="card-title">Planned and spent by bucket</span>
        <Link href="/parent/plan/buckets" className="link">Buckets ›</Link>
      </div>
      <p className="muted" style={{ margin: 0 }}>
        {t.monthLabel} so far, in {cur()}. Red is over the plan.{!t.confirmed && " The buckets aren't confirmed yet, so planned is the suggested split."}
      </p>
      <table className="pvs">
        <thead>
          <tr><th scope="col">Bucket</th><th scope="col">Planned</th><th scope="col">Spent</th><th scope="col">Left</th></tr>
        </thead>
        {t.buckets.map((b) => <BucketRows key={b.kind} b={b} />)}
        <tfoot>
          <tr><th scope="row">All buckets</th><td>{num(t.planned)}</td><td>{num(t.spent)}</td><td>{num(t.left)}</td></tr>
        </tfoot>
      </table>
      <p className="trust" style={{ marginTop: 4 }}>Each payment counts once. A payment that pays a bill counts under Commitments, and spending with no budget comes out of Fun.</p>
    </section>
  );
}

// The core's own amount text without the currency code (the card says the currency once), so the columns add up exactly
function num(m: MoneyView) {
  return m.text.replace(/^[A-Z]{3}\s*/, "");
}

function Left({ left, over }: { left: MoneyView | null; over: MoneyView | null }) {
  if (!left) return <td className="muted">–</td>;
  if (over && over.minor > 0) return <td className="over" aria-label={`over by ${aed(over.minor)}`}>−{num(over)}</td>;
  return <td>{num(left)}</td>;
}

function BucketRows({ b }: { b: BucketSpend }) {
  const style = BUCKET_STYLE[b.kind];
  return (
    <tbody>
      <tr className="pvs-bucket">
        <th scope="row">
          <span className="swatch" style={{ background: style?.color, display: "inline-block", marginRight: 6 }} aria-hidden="true" />
          {b.label}
        </th>
        <td>{num(b.planned)}</td>
        <td className={b.over && b.over.minor > 0 ? "over" : undefined}>{b.spent ? num(b.spent) : <span className="muted">–</span>}</td>
        <Left left={b.left} over={b.over} />
      </tr>
      {b.rows.map((r) => {
        const name = r.category ? (
          <Link href={`/parent/money/budgets/spending?c=${r.category}`} className="link">{r.label}</Link>
        ) : r.label;
        return (
          <tr key={r.label} className="pvs-line">
            <th scope="row">{name}</th>
            <td>{r.planned ? num(r.planned) : <span className="muted">{r.note ?? "–"}</span>}</td>
            <td className={r.over && r.over.minor > 0 ? "over" : undefined}>{num(r.spent)}</td>
            <Left left={r.left} over={r.over} />
          </tr>
        );
      })}
      {b.note && (
        <tr className="pvs-note"><td colSpan={4} className="muted">{b.note}</td></tr>
      )}
    </tbody>
  );
}

// This week's food: the saved dinner plan's shopping list against the week's grocery money, and its delivery nights
function FoodWeek({ meals }: { meals: MealsBoard }) {
  const saved = meals.saved;
  const deliveries = saved ? saved.nights.filter((n) => n.kind === "DELIVERY").length : 0;
  return (
    <section className="card" style={{ display: "grid", gap: 6 }}>
      <div className="row" style={{ padding: 0 }}>
        <span className="card-title">This week&apos;s food</span>
        {meals.groceryWeek && <span className="muted">{meals.groceryWeek.text} for groceries</span>}
      </div>
      {saved ? (
        <>
          <p className="muted">{saved.weekLabel}</p>
          <div className="rows">
            <div className="row"><span>Dinner shopping list</span><b>{saved.shopping?.text}</b></div>
            {saved.plan?.weekLeft && <div className="row"><span>Left for breakfasts, lunch boxes and the house</span><b>{saved.plan.weekLeft.text}</b></div>}
            {deliveries > 0 && (
              <div className="row"><span>Delivery {deliveries === 1 ? "night" : "nights"}, {deliveries} planned (eating out)</span><b>{saved.delivery?.text}</b></div>
            )}
          </div>
          <Link href="/parent/plan/meals" className="link">See the week&apos;s dinners</Link>
        </>
      ) : (
        <>
          <p style={{ fontSize: 14, margin: 0 }}>No dinners planned for this week yet. A plan picks dinners that suit everyone and makes the shopping list.</p>
          <Link href="/parent/plan/meals" className="link">Plan this week&apos;s dinners</Link>
        </>
      )}
    </section>
  );
}

// Everything paid out this month in one list, biggest first: budgets and the rest (charity, pocket money, shopping,
// bills marked paid). Tap one to see its payments. Every total is the core's.
function EverythingOut({ a }: { a: AllOut }) {
  const shown = a.groups.filter((g) => g.spent.minor > 0);
  return (
    <section className="card" aria-label="Everything paid out" style={{ display: "grid", gap: 6 }}>
      <div className="row" style={{ padding: 0 }}>
        <span className="card-title">Everything paid out</span>
        <b className="num">{a.total.text}</b>
      </div>
      <p className="muted" style={{ margin: 0 }}>
        {a.monthLabel}{a.running ? " so far" : ""}: {a.inBudgets.text} in budgets
        {a.outsideBudgets.minor > 0 ? `, ${a.outsideBudgets.text} outside them` : ""}
        {a.bills.minor > 0 ? `, ${a.bills.text} in bills marked paid` : ""}.
      </p>
      {shown.length === 0 ? (
        <p style={{ fontSize: 14, margin: 0 }}>Nothing paid out yet this month. Use the + button to add spending.</p>
      ) : (
        <div className="list">
          {shown.map((g) => (
            <Link key={g.category} href={`/parent/money/budgets/spending?c=${g.category}`} className="list-item">
              <span className="body">
                <b>{g.label}</b>
                <span className="muted">
                  {g.count === 1 ? "1 payment" : `${g.count} payments`}
                  {g.budget ? ` · budget ${g.limit?.text}` : g.category === "BILLS" ? "" : " · no budget"}
                </span>
              </span>
              <b className="num">{g.spent.text}</b>
              <span className="chev" aria-hidden="true">›</span>
            </Link>
          ))}
        </div>
      )}
      <p className="trust" style={{ marginTop: 4 }}>Moves between your own accounts and the kids&apos; own spending aren&apos;t counted.</p>
    </section>
  );
}
