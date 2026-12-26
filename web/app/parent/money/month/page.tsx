"use client";

import Link from "next/link";
import { aed, cur } from "@/lib/api";
import { useMoney, useWealth } from "@/lib/live";
import { Loading, MonthColumns, SampleNote, TRUST, Waterfall } from "../../../ui";
import { useSession } from "../../../use-session";
import { MoneyHeader } from "../money-tabs";

// The month's plan: where each month's money goes (every line one tap away), the next 12 months and family wealth.
// All from the core: the plan from GET /api/plan/cashflow, wealth from GET /api/wealth. Bills are in the Spending tab.
export default function MoneyMonthPage() {
  const { me } = useSession("PARENT");
  const { monthly, cashflow, live } = useMoney(!!me);
  const { wealth } = useWealth(!!me);
  if (!me) return <Loading />;
  const tight = cashflow.months.filter((c) => c.tight).map((c) => `${aed(c.freeMinor)} in ${c.m}`);

  return (
    <div className="stack">
      <MoneyHeader sub={`${monthly.month} plan · from your confirmed income and bills`} />

      <section className="card" style={{ display: "grid", gap: 10 }}>
        <div>
          <p className="card-title">Where each month&apos;s money goes</p>
          <p className="muted">From {aed(monthly.incomeMinor)} coming in to {aed(monthly.spareMinor)} spare</p>
        </div>
        <Waterfall
          steps={monthly.steps}
          label={`Income ${aed(monthly.incomeMinor)}, minus commitments ${aed(monthly.commitmentsMinor)} and everyday spending ${aed(monthly.everydayMinor)}, leaves free cash ${aed(monthly.freeMinor)}. Saving takes ${aed(monthly.savingMinor)}, leaving ${aed(monthly.spareMinor)} spare.`}
        />
        <details className="more">
          <summary>Show every line</summary>
          <div className="row"><span>Income to plan on</span><b>{aed(monthly.incomeMinor)}</b></div>
          {monthly.income.map((l) => (
            <div className="row sub" key={l.label}><span>{l.label}</span><span className="num">{aed(l.amountMinor)}</span></div>
          ))}
          <div className="row"><span>Commitments and reserves</span><b>{aed(-monthly.commitmentsMinor)}</b></div>
          {monthly.commitments.map((l) => (
            <div className="row sub" key={l.label}><span>{l.label}</span><span className="num">{aed(l.amountMinor)}</span></div>
          ))}
          <div className="row"><span>Everyday budgets</span><b>{aed(-monthly.everydayMinor)}</b></div>
          <div className="row total"><span>Free cash</span><b>{aed(monthly.freeMinor)}</b></div>
        </details>
        <p className="trust">All amounts in {cur()}. {TRUST}</p>
        <Link href="/parent/plan/buckets" className="link">See the same money as buckets</Link>
      </section>

      <section className="card">
        <div className="row" style={{ padding: 0 }}>
          <span className="card-title">Next 12 months</span>
          <span className="muted">Free cash each month</span>
        </div>
        <div style={{ marginTop: 12 }}>
          <MonthColumns
            months={cashflow.months.map((c) => ({ m: c.m, share: c.share, amountMinor: c.freeMinor, tone: c.tight ? "tight" : undefined }))}
            label={`Free cash each month for the next 12 months${tight.length ? `, lower in tight months: ${tight.join(", ")}` : ""}`}
          />
        </div>
        <p className="muted" style={{ marginTop: 10 }}>{cashflow.note}</p>
      </section>

      <Link href="/parent/money/wealth" className="card" style={{ display: "flex", justifyContent: "space-between", alignItems: "center", gap: 12 }}>
        <span>
          <span className="card-title" style={{ display: "block" }}>Family wealth</span>
          <span className="num" style={{ fontSize: 22 }}>{aed(wealth.totalMinor)}</span>
          <span className="est" style={{ display: "block" }}>Bank, cash and gold, minus cards and loans. Estimated, {wealth.asOf}</span>
        </span>
        <span aria-hidden="true">›</span>
      </Link>

      <SampleNote live={live} />
    </div>
  );
}
