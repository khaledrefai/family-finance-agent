"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { aed } from "@/lib/api";
import { advice, BudgetMonth, day, useAccounts, useLive } from "@/lib/live";
import { Statement, statementApi } from "@/lib/statement";
import { Icon, Loading } from "../../ui";
import { useSession } from "../../use-session";
import { MoneyHeader } from "./money-tabs";
import { Line } from "./statement/lines";
import { Uploads } from "./uploads";

// Money overview answers two questions: where is the money now, and where did it go. In this order: each bank, card
// and cash box with its balance (and Move money), the last payments in and out (tap one to fix it), this month's
// budgets, then receipts and statements to upload. Every amount is the core's: GET /api/accounts, /api/statement,
// /api/budgets. The month's plan, with its chart, is under Money > Month.
const RECENT = 6;

export default function MoneyPage() {
  const { me } = useSession("PARENT");
  const { accounts, live } = useAccounts(!!me);
  const { data: budgets } = useLive<BudgetMonth | null>(() => advice.budgets(), null, !!me);
  const [statement, setStatement] = useState<Statement | null>(null);

  useEffect(() => {
    if (me) statementApi.get(null, null).then(setStatement).catch(() => {});
  }, [me]);
  // The page renders after the session loads, so the browser can't jump to #uploads on its own.
  useEffect(() => {
    if (me && window.location.hash) setTimeout(() => document.getElementById(window.location.hash.slice(1))?.scrollIntoView(), 300);
  }, [me]);

  if (!me) return <Loading />;
  const recent = statement?.lines.filter((l) => l.flow !== "BALANCE").slice(0, RECENT) ?? [];

  return (
    <div className="stack">
      <MoneyHeader sub="Where the money is, and where it went" />

      <section className="card" aria-label="Where the money is" style={{ display: "grid", gap: 4 }}>
        <div className="row" style={{ padding: 0 }}>
          <span className="card-title">Where the money is</span>
          <Link href="/parent/money/add?move=1" className="btn quiet" style={{ minHeight: 40, padding: "0 12px", fontSize: 14 }}>
            <Icon name="move" size={16} />Move money
          </Link>
        </div>
        {accounts.length === 0 && (
          <p className="muted" style={{ margin: 0 }}>No accounts yet. <Link href="/parent/money/accounts" className="link">Add your bank, cards and cash</Link></p>
        )}
        <div className="rows">
          {accounts.map((a) => (
            <Link key={a.id} href={live ? `/parent/money/statement?account=${encodeURIComponent(a.id)}` : "/parent/money/accounts"}
              className="row" style={{ color: "inherit", textDecoration: "none", padding: "10px 0" }}>
              <span>
                {a.label}{a.last4 ? ` ···${a.last4}` : ""}
                <span className="muted" style={{ display: "block", fontSize: 13 }}>
                  {a.kind === "CREDIT_CARD" ? (a.bill ? `Card · bill due ${a.bill.due}` : "Card") : `As of ${a.asOf}`}
                </span>
              </span>
              <b className="num" style={{ whiteSpace: "nowrap" }}>
                {a.kind === "CREDIT_CARD" ? `owes ${aed(Math.abs(a.balanceMinor))}` : aed(a.balanceMinor)}
              </b>
            </Link>
          ))}
        </div>
        <Link href="/parent/money/accounts" className="link">Change a balance or add an account</Link>
      </section>

      <section className="card" aria-label="Where it went" style={{ display: "grid", gap: 4 }}>
        <div className="row" style={{ padding: 0 }}>
          <span className="card-title">Where it went</span>
          {statement && <span className="muted" style={{ fontSize: 13 }}>{statement.monthLabel} · all accounts</span>}
        </div>
        {statement && recent.length === 0 && <p className="muted" style={{ margin: 0 }}>Nothing saved yet this month.</p>}
        <div className="rows">
          {recent.map((l) => (
            <div key={l.key} style={{ display: "grid", gridTemplateColumns: "52px 1fr", gap: 8, alignItems: "start" }}>
              <span className="muted" style={{ fontSize: 13, paddingTop: 10 }}>{day(l.on).replace(/^\w+ /, "")}</span>
              <Line l={l} one={false} />
            </div>
          ))}
        </div>
        <p className="muted" style={{ margin: 0, fontSize: 13 }}>Tap a payment to fix it.</p>
        <Link href="/parent/money/statement" className="link">See the full statement ›</Link>
      </section>

      {budgets && budgets.lines.length > 0 && (
        <section aria-label="Budgets this month" style={{ display: "grid", gap: 8 }}>
          <div className="row" style={{ padding: 0 }}>
            <h2 className="first" style={{ margin: 0 }}>Budgets this month</h2>
            <Link href="/parent/money/budgets" className="link">All budgets</Link>
          </div>
          <div className="budget-chips">
            {budgets.lines.map((b) => (
              <Link key={b.category} href={`/parent/money/budgets/spending?c=${b.category}`}
                className={`budget-chip${b.state === "OVER" ? " over" : b.state === "HEADING_OVER" ? " warn" : ""}`}>
                <span>{b.label}</span>
                <b>{b.percent}%</b>
              </Link>
            ))}
          </div>
        </section>
      )}

      <Uploads enabled={!!me} demo={me.demo} />
    </div>
  );
}
