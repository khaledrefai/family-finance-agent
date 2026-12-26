"use client";

import Link from "next/link";
import { editHref, StatementLine } from "@/lib/statement";

// One statement line, and lines grouped by day. Used by Money > Statement and the last payments on the Money overview.
// A saved payment or move opens on Add spending to be corrected.
export function groupByDay(lines: StatementLine[]): [string, StatementLine[]][] {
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

export function Line({ l, one }: { l: StatementLine; one: boolean }) {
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

