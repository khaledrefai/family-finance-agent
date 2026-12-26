"use client";

import Link from "next/link";
import { useRouter, useSearchParams } from "next/navigation";
import { Suspense, useEffect, useState } from "react";
import { day } from "@/lib/live";
import { editHref, Statement, statementApi, StatementLine, statementHref } from "@/lib/statement";
import { Loading } from "../../../ui";
import { useSession } from "../../../use-session";
import { MoneyHeader } from "../money-tabs";

// The money statement, like a bank statement: what came in, what went out and money moved between the family's own
// boxes, newest first, for all boxes or one. From GET /api/statement; every total is the core's. A saved payment or move
// opens on Add spending to be corrected. Moves are not income or spending, so they are not in the totals.
function StatementPage() {
  const params = useSearchParams();
  const router = useRouter();
  const account = params.get("account");
  const month = params.get("month");
  const { me } = useSession("PARENT");
  const [page, setPage] = useState<Statement | null>(null);
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    if (!me) return;
    setFailed(false);
    statementApi.get(account, month).then(setPage).catch(() => setFailed(true));
  }, [me, account, month]);

  if (!me) return <Loading />;
  if (failed) {
    return (
      <div className="stack">
        <MoneyHeader sub="Everything in and out" />
        <p className="error" role="alert">The statement didn&apos;t load. Try again in a moment.</p>
        {account && <Link href={statementHref(null, month)} className="link">See all accounts instead</Link>}
      </div>
    );
  }
  if (!page) return <Loading />;

  const one = page.accountId != null;
  const card = page.accountKind === "CREDIT_CARD";
  const days = groupByDay(page.lines);
  const gap = page.unexplained.minor;

  return (
    <div className="stack">
      <MoneyHeader sub="Everything in and out" />

      <label>
        Show
        <select value={page.accountId ?? ""} onChange={(e) => router.push(statementHref(e.target.value || null, month))}>
          <option value="">All accounts, cards and cash</option>
          {page.boxes.map((b) => <option key={b.id} value={b.id}>{b.label}</option>)}
        </select>
      </label>

      <nav className="row" style={{ padding: 0 }} aria-label="Month">
        {page.previous ? <Link href={statementHref(page.accountId, page.previous)} className="link">‹ Earlier</Link> : <span />}
        <b>{page.monthLabel}{page.running ? " so far" : ""}</b>
        {page.next ? <Link href={statementHref(page.accountId, page.next)} className="link">Later ›</Link> : <span />}
      </nav>

      <section className="card strong" style={{ display: "grid", gap: 6 }}>
        {one && page.balanceNow && (
          <div className="row" style={{ padding: 0, fontSize: 16 }}>
            <span>{card ? "Spent on the card now" : "Balance now"}</span>
            <b>{page.balanceNow.text}</b>
          </div>
        )}
        <div className="row" style={{ padding: 0 }}>
          <span>{card ? "Refunds" : "Came in"}</span>
          <b className="in">+{page.moneyIn.text}</b>
        </div>
        <div className="row" style={{ padding: 0 }}>
          <span>{card ? "Spent on it" : "Went out"}</span>
          <b>−{page.moneyOut.text}</b>
        </div>
        {one && page.movedIn && page.movedOut && (
          <>
            <div className="row" style={{ padding: 0 }}>
              <span>{card ? "Paid into the card" : "Moved in from your other boxes"}</span>
              <b>+{page.movedIn.text}</b>
            </div>
            {!card && (
              <div className="row" style={{ padding: 0 }}>
                <span>Moved out to your other boxes</span>
                <b>−{page.movedOut.text}</b>
              </div>
            )}
          </>
        )}
        {!one && (
          <p className={page.net.minor < 0 ? "over" : "muted"} style={{ margin: 0, fontSize: 14 }}>
            {page.net.minor < 0
              ? `${page.net.text.replace("-", "")} more went out than came in`
              : `${page.net.text} more came in than went out`}
            {page.running ? " so far this month" : ""}. Moves between your own boxes aren&apos;t counted.
          </p>
        )}
        {page.unexplainedCount > 0 && gap !== 0 && (
          <p className="card-warn" style={{ margin: 0, fontSize: 14 }}>
            {gap < 0
              ? `When you typed ${page.unexplainedCount === 1 ? "a balance" : "balances"}, there was ${page.unexplained.text.replace("-", "")} less than the saved payments explain. That money went without a payment saved for it.`
              : `When you typed ${page.unexplainedCount === 1 ? "a balance" : "balances"}, there was ${page.unexplained.text} more than the saved payments explain.`}
          </p>
        )}
      </section>

      <section className="card">
        {page.lines.length === 0 ? (
          <p style={{ fontSize: 14, margin: 0 }}>Nothing saved {page.running ? "yet this month" : `in ${page.monthLabel}`}.</p>
        ) : (
          days.map(([on, lines]) => (
            <div key={on} className="stack" style={{ gap: 0 }}>
              <p className="card-title" style={{ marginTop: 8 }}>{day(on)}</p>
              <div className="rows">
                {lines.map((l) => <Line key={l.key} l={l} one={one} />)}
              </div>
            </div>
          ))
        )}
        <p className="trust" style={{ marginTop: 8 }}>
          From payments you added, receipts, statements, pay you said arrived and bills you marked paid. Kids&apos; own
          pocket-money spending isn&apos;t in here. Tap a payment to correct it.
        </p>
      </section>

      {page.running && <Link href="/parent/money/add" className="link">Missing something? Add spending</Link>}
    </div>
  );
}

function groupByDay(lines: StatementLine[]): [string, StatementLine[]][] {
  const out: [string, StatementLine[]][] = [];
  for (const l of lines) {
    const last = out[out.length - 1];
    if (last && last[0] === l.on) last[1].push(l);
    else out.push([l.on, [l]]);
  }
  return out;
}

// + money in, − money out, no sign for a move between boxes (all boxes) or a typed balance
function sign(l: StatementLine, one: boolean): string {
  if (l.flow === "BALANCE") return "";
  if (l.flow === "MOVE" && !one) return "";
  const into = one ? l.intoBox : l.flow === "IN";
  return into ? "+" : "−";
}

function Line({ l, one }: { l: StatementLine; one: boolean }) {
  const s = sign(l, one);
  const where = l.flow === "MOVE"
    ? [l.box, l.toBox].filter(Boolean).join(" → ")
    : l.flow === "IN" ? (l.toBox ? `Into ${l.toBox}` : null) : l.box;
  const meta = [l.detail, one && l.flow !== "MOVE" ? null : where, l.who, l.source].filter(Boolean).join(" · ");
  const body = (
    <>
      <div className="row" style={{ padding: 0 }}>
        <span style={{ fontWeight: 600 }}>{l.title}</span>
        <b className={s === "+" ? "in" : undefined} style={{ whiteSpace: "nowrap" }}>
          {l.flow === "BALANCE" ? "= " : s}{l.amount.text}
        </b>
      </div>
      <span className="muted">{meta}</span>
      {l.note && <span className={l.gap && l.gap.minor !== 0 ? "over" : "est"} style={{ fontSize: 13 }}>
        {l.note}{l.gap && l.gap.minor !== 0 ? ` (${l.gap.minor < 0 ? "−" : "+"}${l.gap.text.replace("-", "")})` : ""}
      </span>}
      {l.balanceAfter && <span className="est">Balance after: {l.balanceAfter.text}</span>}
    </>
  );
  return l.paymentId ? (
    <Link href={editHref(l.paymentId)} className="spend" style={{ color: "inherit", textDecoration: "none" }}
      aria-label={`${l.title}, ${s}${l.amount.text}. Open to correct it`}>
      {body}
    </Link>
  ) : (
    <div className="spend">{body}</div>
  );
}

export default function MoneyStatementPage() {
  return (
    <Suspense fallback={<Loading />}>
      <StatementPage />
    </Suspense>
  );
}
