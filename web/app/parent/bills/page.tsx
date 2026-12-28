"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { day, useAccounts, useMoney } from "@/lib/live";
import { Statement, statementApi } from "@/lib/statement";
import { Line } from "../money/statement/lines";
import { aed } from "@/lib/api";
import { Back, Loading, Masthead } from "../../ui";
import { useSession } from "../../use-session";
import { PayArrived } from "../pay-arrived";
import { BeforePay } from "../before-pay";
import { IncomeBills } from "./income-bills";

// The Spending tab: what went out and what is still to pay. In this order: pay that has come but isn't marked in yet,
// what was spent this month (the last payments, tap one to fix its budget or amount), what comes out before pay day
// (each bill can be marked paid), card bills, then every regular bill and income with Change, Add and Remove.
// The money engine does every sum (GET /api/statement, /api/plan/cashflow); this page only lists its lines.
const RECENT = 8;

export default function SpendingPage() {
  const { me } = useSession("PARENT");
  const [statement, setStatement] = useState<Statement | null>(null);
  useEffect(() => {
    if (me) statementApi.get(null, null).then(setStatement).catch(() => {});
  }, [me]);
  const { monthly, raw: cashflow, reload: reloadMoney } = useMoney(!!me);
  const { accounts, live: accountsLive } = useAccounts(!!me);

  // The page renders after the session loads, so the browser can't jump to #pay or #income on its own.
  useEffect(() => {
    if (me && window.location.hash) setTimeout(() => document.getElementById(window.location.hash.slice(1))?.scrollIntoView(), 300);
  }, [me]);

  if (!me) return <Loading />;

  const spendable = accountsLive
    ? accounts.filter((a) => a.kind === "CASH" || (a.kind === "BANK" && !a.savings)).map((a) => ({ id: a.id, label: a.label }))
    : [];
  const noBalance = accountsLive && !accounts.some((a) => a.kind === "BANK" || a.kind === "CASH");
  const pending = cashflow?.untilNextIncome?.payPending ?? [];
  const recent = statement?.lines.filter((l) => l.flow === "OUT" || l.flow === "IN").slice(0, RECENT) ?? [];
  const cards = accounts.filter((a) => a.kind === "CREDIT_CARD" && a.bill && a.bill.soFarMinor > 0);

  return (
    <div className="stack">
      <Back href="/parent/money" label="Money" />
      <Masthead title="Spending" sub="What went out, and what is still to pay" />

      <div id="pay" style={{ display: "grid", gap: 12 }}>
        {!noBalance && pending.length > 0 && <PayArrived pending={pending} accounts={spendable} onChanged={reloadMoney} />}
        {!noBalance && pending.length === 0 && (
          <p className="muted" style={{ margin: 0 }}>
            {monthly.payday ? `Next pay day is ${monthly.payday}. ` : ""}On pay day a card here asks whether the salary is in, and which account it landed in.
          </p>
        )}
      </div>

      <section className="card" aria-label="Spent this month" style={{ display: "grid", gap: 4 }}>
        <div className="row" style={{ padding: 0 }}>
          <span className="card-title">Spent this month</span>
          {statement && <b className="num">{statement.moneyOut.text}</b>}
        </div>
        {statement && <span className="muted" style={{ fontSize: 13 }}>{statement.monthLabel}{statement.running ? " so far" : ""}, all accounts and cards. Moves between them don&apos;t count.</span>}
        {statement && recent.length === 0 && <p className="muted" style={{ margin: 0 }}>Nothing saved yet this month. Use the + button to add spending.</p>}
        <div className="rows">
          {recent.map((l) => (
            <div key={l.key} style={{ display: "grid", gridTemplateColumns: "52px 1fr", gap: 8, alignItems: "start" }}>
              <span className="muted" style={{ fontSize: 13, paddingTop: 10 }}>{day(l.on).replace(/^\w+ /, "")}</span>
              <Line l={l} one={false} />
            </div>
          ))}
        </div>
        <p className="muted" style={{ margin: 0, fontSize: 13 }}>The first word under each payment is the budget it comes out of. Tap a payment to change it.</p>
        <Link href="/parent/money/statement" className="link">See every payment this month ›</Link>
      </section>

      <h2 style={{ margin: "8px 0 0" }}>Still to pay</h2>
      {noBalance ? (
        <p className="card" style={{ margin: 0 }}>
          <Link href="/parent/money/accounts" className="link">Type today&apos;s bank balance</Link> and this tab lists what comes out before pay day,
          with a Paid button on each bill.
        </p>
      ) : cashflow?.untilNextIncome && (
        <BeforePay dues={cashflow.untilNextIncome.dues ?? []} free={cashflow.untilNextIncome.free}
          payday={monthly.payday} typedBeforePay={cashflow.untilNextIncome.typedBeforePay ?? null}
          accounts={spendable} onChanged={reloadMoney} />
      )}

      {cards.length > 0 && (
        <section className="card" aria-label="Card bills" style={{ display: "grid", gap: 8 }}>
          <span className="card-title">Card bills</span>
          <div className="rows">
            {cards.map((a) => (
              <div key={a.id} className="row" style={{ display: "grid", gap: 4 }}>
                <span style={{ display: "flex", justifyContent: "space-between", gap: 8 }}>
                  <span>{a.label}{a.last4 ? ` ···${a.last4}` : ""} <span className="muted">· due {a.bill!.due}</span></span>
                  <b>{aed(a.bill!.soFarMinor)}</b>
                </span>
                <Link href="/parent/money/add?move=1" className="link" style={{ justifySelf: "start" }}>Paid it? Record the payment from the bank</Link>
              </div>
            ))}
          </div>
        </section>
      )}

      <IncomeBills embedded onChanged={reloadMoney} />
    </div>
  );
}
