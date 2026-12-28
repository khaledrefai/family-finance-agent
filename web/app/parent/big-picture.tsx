"use client";

import Link from "next/link";
import { Overview } from "@/lib/live";

// The big picture under the free number: three figures a parent can tap for the details. Saved sits in the goals and
// may be in the same bank accounts, so it is never added to what you have.
export function BigPicture({ o }: { o: Overview }) {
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
export function NextStep({ step }: { step: Overview["next"] }) {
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
