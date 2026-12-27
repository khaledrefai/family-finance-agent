"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { aed, cur } from "@/lib/api";
import { advice, AllOut, BudgetMonth, useLive } from "@/lib/live";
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
