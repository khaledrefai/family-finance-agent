"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import { useEffect, useState } from "react";
import { aed, plain, cur } from "@/lib/api";
import { accounts as sampleAccounts, cardCheck, SAMPLE_NOTE } from "@/lib/sample";

// Shared pieces for the parent and kid screens: tab bars, icons, draft cards, the "Why this?" sheet
// and the four charts. Charts only draw what the money engine (or the sample data) sends;
// bar positions arrive as shares, so nothing here does sums.

const ICONS: Record<string, React.ReactNode> = {
  today: <path d="M3 11l9-7 9 7v9a1 1 0 0 1-1 1h-5v-6h-6v6H4a1 1 0 0 1-1-1z" />,
  money: (
    <>
      <path d="M3 7h16a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z" />
      <path d="M3 7l12-4v4" />
      <circle cx="16.5" cy="13.5" r="1.2" />
    </>
  ),
  plan: (
    <>
      <path d="M5 21V4" />
      <path d="M5 4h11l-2 4 2 4H5" />
    </>
  ),
  family: (
    <>
      <circle cx="9" cy="8" r="3" />
      <path d="M3 20c0-3.3 2.7-6 6-6s6 2.7 6 6" />
      <circle cx="17" cy="9" r="2.4" />
      <path d="M16 14.2c2.8.3 5 2.6 5 5.8" />
    </>
  ),
  ask: <path d="M4 5h16v11H9l-5 4z" />,
  learn: (
    <>
      <path d="M3 6.5C6 5 9 5 12 7c3-2 6-2 9-.5V19c-3-1.5-6-1.5-9 .5-3-2-6-2-9-.5z" />
      <path d="M12 7v12.5" />
    </>
  ),
  star: <path d="M12 3l2.7 5.6 6.1.9-4.4 4.3 1 6.1L12 17l-5.4 2.9 1-6.1L3.2 9.5l6.1-.9z" />,
  bell: (
    <>
      <path d="M6 8a6 6 0 1 1 12 0c0 7 3 8 3 8H3s3-1 3-8" />
      <path d="M10 20a2 2 0 0 0 4 0" />
    </>
  ),
  receipt: (
    <>
      <path d="M6 3h12v18l-3-2-3 2-3-2-3 2z" />
      <path d="M9 8h6M9 12h6" />
    </>
  ),
  plus: <path d="M12 5v14M5 12h14" />,
  check: <path d="M5 12.5l4.5 4.5L19 7" />,
  clip: <path d="M21 12.5l-8.5 8.5a5 5 0 0 1-7-7L14 5.5a3.5 3.5 0 0 1 5 5L10.5 19a2 2 0 0 1-3-3L15 8.5" />,
  warn: (
    <>
      <path d="M12 3l10 18H2z" />
      <path d="M12 10v5M12 18h.01" />
    </>
  ),
  headphones: (
    <>
      <path d="M4 15v-3a8 8 0 0 1 16 0v3" />
      <rect x="3" y="14" width="4" height="6" rx="1.5" />
      <rect x="17" y="14" width="4" height="6" rx="1.5" />
    </>
  ),
  calendar: (
    <>
      <rect x="3.5" y="5" width="17" height="15.5" rx="2.5" />
      <path d="M3.5 10h17M8 3v4M16 3v4" />
    </>
  ),
  upload: (
    <>
      <path d="M12 15V4M7.5 8.5L12 4l4.5 4.5" />
      <path d="M4 15v3a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-3" />
    </>
  ),
  card: (
    <>
      <rect x="2.5" y="5" width="19" height="14" rx="2.5" />
      <path d="M2.5 10h19M6.5 15h4" />
    </>
  ),
  back: <path d="M15 5l-7 7 7 7" />,
  move: <path d="M4 9h14l-3-3M20 15H6l3 3" />,
  pen: <path d="M12 20h9M4 16L15 5l3 3L7 19H4z" />,
  salary: <path d="M12 3v18M17 7H9.5a2.5 2.5 0 0 0 0 5h5a2.5 2.5 0 0 1 0 5H6" />,
  fix: (
    <>
      <path d="M4 20h4L19 9l-4-4L4 16z" />
      <path d="M13.5 6.5l4 4" />
    </>
  ),
  // Pocket money: a coin dropping into a hand
  gift: (
    <>
      <circle cx="14" cy="6" r="3" />
      <path d="M3 15h3l3 2h5a1.5 1.5 0 0 0 0-3h-3" />
      <path d="M6 15v5h3l6-2 5-3a1.5 1.5 0 0 0-2-2l-4 2" />
    </>
  ),
  heart: <path d="M12 20s-7-4.4-7-10a4 4 0 0 1 7-2.6A4 4 0 0 1 19 10c0 5.6-7 10-7 10z" />,
  tag: (
    <>
      <path d="M3 12.2V4.5A1.5 1.5 0 0 1 4.5 3h7.7l8.3 8.3a1.5 1.5 0 0 1 0 2.1l-7.1 7.1a1.5 1.5 0 0 1-2.1 0z" />
      <circle cx="8" cy="8" r="1.6" />
    </>
  ),
};

export function Icon({ name, size = 22 }: { name: keyof typeof ICONS; size?: number }) {
  return (
    <svg width={size} height={size} viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      {ICONS[name]}
    </svg>
  );
}

// `also` lists other pages that light the tab up. The tab whose path matches longest wins, so Income and bills
// (under /parent/plan) lights Spending, not Plan.
type Tab = { href: string; label: string; icon: keyof typeof ICONS; also?: string[] };

// Parent tabs are named after jobs: what needs me (Today), where the money is (Money), what went out and what is still to pay (Spending),
// the months ahead (Plan) and the people and settings (Family). Chat is a button at the top of every parent screen.
const PARENT_TABS: Tab[] = [
  { href: "/parent", label: "Today", icon: "today", also: ["/parent/why", "/parent/summary", "/parent/alerts", "/parent/agents"] },
  { href: "/parent/money", label: "Money", icon: "money" },
  { href: "/parent/bills", label: "Spending", icon: "receipt", also: ["/parent/plan/income-bills", "/parent/plan/tax"] },
  { href: "/parent/plan", label: "Plan", icon: "plan" },
  { href: "/parent/family", label: "Family", icon: "family", also: ["/parent/plan/start-over", "/parent/feedback"] },
];

const CHILD_TABS: Tab[] = [
  { href: "/child", label: "Home", icon: "today" },
  { href: "/child/ask", label: "Chat", icon: "ask" },
  { href: "/child/learn", label: "Learn", icon: "learn" },
  { href: "/child/stars", label: "Stars", icon: "star" },
];

// The bottom tab bar. A tab is current for its own page and every page under it, and for the pages in `also`;
// the home tab only matches itself and its `also` pages. When two tabs match, the longer path wins.
export function TabBar({ who }: { who: "parent" | "child" }) {
  const path = usePathname();
  const tabs = who === "parent" ? PARENT_TABS : CHILD_TABS;
  const home = tabs[0].href;
  const under = (p: string) => path === p || path.startsWith(`${p}/`);
  const score = (t: Tab) => Math.max(
    t.href === home ? (path === home ? home.length : -1) : under(t.href) ? t.href.length : -1,
    ...(t.also ?? []).map((p) => (under(p) ? p.length : -1)),
  );
  const best = Math.max(...tabs.map(score));
  const current = (t: Tab) => best >= 0 && score(t) === best;

  // Room for the fixed bar at the bottom of the page.
  useEffect(() => {
    const main = document.querySelector("main");
    main?.classList.add("with-tabs");
    return () => main?.classList.remove("with-tabs");
  }, []);

  return (
    <nav className="tabbar" aria-label={who === "parent" ? "Parent" : "Kid"}>
      <div className="tabbar-inner">
        {tabs.map((t) => (
          <Link key={t.href} href={t.href} className="tab" aria-current={current(t) ? "page" : undefined}>
            <Icon name={t.icon} />
            {t.label}
          </Link>
        ))}
      </div>
    </nav>
  );
}

// Every parent screen's header carries a Chat button at the top right (Chat has no tab), beside the screen's own action.
export function Masthead({ title, sub, action }: { title: string; sub?: string; action?: React.ReactNode }) {
  const path = usePathname() ?? "";
  const chat = path.startsWith("/parent") && !path.startsWith("/parent/ask");
  return (
    <header className="masthead">
      <div>
        <h1>{title}</h1>
        {sub && <p className="muted">{sub}</p>}
      </div>
      {chat ? (
        <span className="head-actions">
          {action}
          <Link href="/parent/ask" className="chat-btn" aria-label="Chat with the coach">
            <Icon name="ask" size={18} />
            <span>Chat</span>
          </Link>
        </span>
      ) : action}
    </header>
  );
}

export function Back({ href, label }: { href: string; label: string }) {
  return (
    <Link href={href} className="back">
      <Icon name="back" size={18} />
      {label}
    </Link>
  );
}

// While a screen waits for the session: grey blocks in its rough shape, and "Loading…" for screen readers.
// The grey placeholder while a screen loads. If it is still here after a while (the server restarting during an
// update, or the phone's connection dropping), it says so and offers a reload, so a screen never just spins.
export function Loading() {
  const [slow, setSlow] = useState(false);
  useEffect(() => {
    const t = setTimeout(() => setSlow(true), 12000);
    return () => clearTimeout(t);
  }, []);
  if (slow) {
    return (
      <div className="stack" role="alert">
        <p className="error">This is taking longer than it should. The app may be updating, or the connection dropped.</p>
        <button type="button" onClick={() => window.location.reload()}>Try again</button>
      </div>
    );
  }
  return (
    <div className="stack" aria-busy="true" data-loading>
      <span className="visually-hidden" role="status">Loading…</span>
      <span className="skeleton title" />
      <span className="skeleton tall" />
      <span className="skeleton" />
      <span className="skeleton" />
    </div>
  );
}

// Shown on any screen that still uses sample figures. `live` hides it once the family's own figures load.
export function SampleNote({ live = false }: { live?: boolean }) {
  return live ? null : <p className="sample">{SAMPLE_NOTE}</p>;
}

// A part of the app that only works for UAE families paying in dirhams, said plainly instead of half working.
export function UaeOnlyNote({ what, why }: { what: string; why: string }) {
  return (
    <section className="card" style={{ display: "grid", gap: 6 }}>
      <p className="card-title">{what} is for the UAE only, for now</p>
      <p className="muted">{why} Your family isn&apos;t set to the UAE with dirhams, so it&apos;s switched off. Everything else,
        budgets, bills, goals and the kids&apos; money, works in {cur()}.</p>
      <a href="/parent/family/place" className="link">Country and currency ›</a>
    </section>
  );
}

export const TRUST = "Worked out exactly by the app, not guessed by the AI.";

export function BigAmount({ minor }: { minor: number }) {
  return (
    <p className="big">
      <span className="cur">{cur()}</span>
      {plain(minor)}
    </p>
  );
}

export function Progress({ percent, label, thin = false }: { percent: number; label: string; thin?: boolean }) {
  return (
    <div className={`bar${thin ? " thin" : ""}`} role="img" aria-label={label}>
      <span style={{ width: `${percent}%` }} />
    </div>
  );
}

// A bottom sheet listing the figures behind a piece of advice.
export function WhySheet({
  title,
  groups,
  footer,
  onClose,
  children,
}: {
  title: string;
  groups: { heading: string; rows: { label: string; value: string; good?: boolean; over?: boolean }[] }[];
  footer?: string;
  onClose: () => void;
  children?: React.ReactNode;
}) {
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => e.key === "Escape" && onClose();
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [onClose]);

  return (
    <div className="sheet-backdrop" onClick={onClose}>
      <section className="sheet" role="dialog" aria-modal="true" aria-label={title} onClick={(e) => e.stopPropagation()}>
        <span className="grip" aria-hidden="true" />
        <div className="sheet-head">
          <h2>{title}</h2>
          <button type="button" className="close" aria-label="Close" onClick={onClose} autoFocus>
            ×
          </button>
        </div>
        {groups.map((g) => (
          <div key={g.heading}>
            <p className="label">{g.heading}</p>
            <div className="rows">
              {g.rows.map((r) => (
                <div className="row" key={r.label}>
                  <span>{r.label}</span>
                  <b className={r.good ? "good" : r.over ? "over" : undefined}>{r.value}</b>
                </div>
              ))}
            </div>
          </div>
        ))}
        <p className="trust">{footer ?? TRUST}</p>
        {children}
      </section>
    </div>
  );
}

// ---------- Charts ----------

const SERIES: Record<string, string> = { total: "var(--ink)", s1: "var(--s1)", s2: "var(--s2)", s3: "var(--s3)", s4: "var(--s4)" };

// Step-down chart: income at the top, each cost taken off the right end, down to what is spare.
export function Waterfall({ steps, label }: { steps: { label: string; amountMinor: number; from: number; to: number; kind: string }[]; label: string }) {
  return (
    <div className="wf" role="img" aria-label={label}>
      {steps.map((s) => (
        <div className="wf-row" key={s.label} title={`${s.label}: ${aed(s.amountMinor)}`}>
          <div className="row" style={s.kind === "total" ? { fontWeight: 600 } : undefined}>
            <span>{s.label}</span>
            <span className="num">{plain(s.amountMinor)}</span>
          </div>
          <div className="wf-track">
            <span style={{ left: `${s.from}%`, width: `${s.to - s.from}%`, background: SERIES[s.kind] }} />
          </div>
        </div>
      ))}
    </div>
  );
}

// Columns for monthly figures. `share` is each column's height as a share of the tallest.
export function MonthColumns({
  months,
  height = 92,
  refShare,
  refLabel,
  label,
}: {
  months: { m: string; share: number; amountMinor: number; tone?: "tight" | "soft" }[];
  height?: number;
  refShare?: number;
  refLabel?: string;
  label: string;
}) {
  const bars = height - 20; // room for the month name under each column
  return (
    <div className="cols" role="img" aria-label={label} style={{ height, gridTemplateColumns: `repeat(${months.length}, minmax(0, 1fr))` }}>
      {months.map((c, i) => (
        <div className="col" key={`${c.m}${i}`} title={`${c.m}: ${aed(c.amountMinor)}`}>
          <span className={c.tone} style={{ height: (bars * c.share) / 100 }} />
          {c.m}
        </div>
      ))}
      {refShare !== undefined && (
        <>
          <div className="refline" style={{ bottom: 20 + (bars * refShare) / 100 }} aria-hidden="true" />
          {refLabel && (
            <span aria-hidden="true" style={{ position: "absolute", right: 0, bottom: 24 + (bars * refShare) / 100, fontSize: 11, color: "var(--ink-soft)" }}>
              {refLabel}
            </span>
          )}
        </>
      )}
    </div>
  );
}

// One bar per budget: spent against the limit (the dark tick at 75% of the track), overspend in red.
// With href, the whole bar is a link to the budget's list of payments (a chevron after the amounts says so).
export function BudgetBar({ name, spentMinor, limitMinor, fill, past, overMinor, href }: { name: string; spentMinor: number; limitMinor: number; fill: number; past: number; overMinor?: number; href?: string }) {
  const over = past > 0;
  const bar = (
    <>
      <div className="row" style={{ padding: 0 }}>
        <span>{name}</span>
        <b className={over ? "over" : undefined}>
          {plain(spentMinor)} of {plain(limitMinor)}
          {href && <span aria-hidden="true" style={{ marginLeft: 6, color: "var(--ink-soft)" }}>›</span>}
        </b>
      </div>
      <div className="bud-track" role="img" aria-label={`${name}: ${aed(spentMinor)} of ${aed(limitMinor)}${over && overMinor ? `, over by ${aed(overMinor)}` : ""}`}>
        <span className={`fill${over ? " capped" : ""}`} style={{ width: `${fill}%` }} />
        {over && <span className="past" style={{ left: `calc(${fill}% + 2px)`, width: `calc(${past}% - 2px)` }} />}
        <span className="limit" style={{ left: "75%" }} />
      </div>
      {over && overMinor && (
        <p className="over" style={{ margin: "2px 0 0", fontSize: 13, display: "flex", gap: 6, alignItems: "center" }}>
          <Icon name="warn" size={14} />
          Over by {aed(overMinor)}
        </p>
      )}
    </>
  );
  const title = `${name}: ${aed(spentMinor)} of ${aed(limitMinor)}`;
  return href ? (
    <Link href={href} className="bud bud-link" title={`${title}. See every payment`}>{bar}</Link>
  ) : (
    <div className="bud" title={title}>{bar}</div>
  );
}

// Saving toward a goal: solid line for what is saved, dashed line for the plan to the target.
export function SavingLine({
  months,
  actual,
  savedLabel,
  targetLabel,
  label,
}: {
  months: string[];
  actual: { share: number }[];
  savedLabel: string;
  targetLabel: string;
  label: string;
}) {
  const W = 326, left = 40, right = 316, top = 10, bottom = 120;
  const x = (i: number) => left + ((right - left) * i) / (months.length - 1);
  const y = (share: number) => bottom - ((bottom - top) * share) / 100;
  const last = actual.length - 1;
  const path = actual.map((p, i) => `${i === 0 ? "M" : "L"} ${x(i)} ${y(p.share)}`).join(" ");
  const ticks = [0, Math.floor((months.length - 1) / 2), months.length - 1];
  return (
    <svg viewBox={`0 0 ${W} 150`} role="img" aria-label={label} style={{ display: "block", width: "100%", height: "auto", overflow: "visible" }}>
      {[0, 50, 100].map((s) => (
        <line key={s} x1={left} x2={right} y1={y(s)} y2={y(s)} stroke={s === 0 ? "var(--rule)" : "var(--rule-soft)"} />
      ))}
      <text x={34} y={y(0) + 4} textAnchor="end" fontSize="10" fill="var(--ink-soft)">0</text>
      <text x={34} y={y(100) + 4} textAnchor="end" fontSize="10" fill="var(--ink-soft)">Goal</text>
      <path d={`M ${x(last)} ${y(actual[last].share)} L ${right} ${y(100)}`} fill="none" stroke="var(--field)" strokeWidth="2" strokeDasharray="5 5" strokeLinecap="round" />
      <path d={path} fill="none" stroke="var(--ink)" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" />
      <circle cx={x(last)} cy={y(actual[last].share)} r="5" fill="var(--ink)" stroke="var(--chit)" strokeWidth="2" />
      <circle cx={right} cy={y(100)} r="4" fill="var(--chit)" stroke="var(--field)" strokeWidth="2" />
      <text x={x(last) + 6} y={y(actual[last].share) + 15} fontSize="11" fontWeight="600" fill="var(--ink)">{savedLabel}</text>
      <text x={right - 4} y={y(100) + 18} textAnchor="end" fontSize="11" fill="var(--ink-soft)">{targetLabel}</text>
      {ticks.map((i) => (
        <text key={i} x={x(i)} y={140} textAnchor={i === 0 ? "start" : i === months.length - 1 ? "end" : "middle"} fontSize="10" fill="var(--ink-soft)">
          {months[i]}
        </text>
      ))}
    </svg>
  );
}

// One bar split into parts, with a legend carrying every amount.
export function StackBar({ parts, label }: { parts: { label: string; amountMinor: number; color: string }[]; label: string }) {
  return (
    <>
      <div className="stackbar" role="img" aria-label={label}>
        {parts.map((p) => (
          <span key={p.label} title={`${p.label}: ${aed(p.amountMinor)}`} style={{ flex: p.amountMinor, background: p.color }} />
        ))}
      </div>
      <div className="legend">
        {parts.map((p) => (
          <span key={p.label}>
            <span className="swatch" style={{ background: p.color }} aria-hidden="true" />
            {p.label} · {aed(p.amountMinor)}
          </span>
        ))}
      </div>
    </>
  );
}

// Money flowing from income into each bucket. `from`/`to` are each bucket's place on the income bar
// (shares of income, from the engine). The chart only lays them out; labels sit beside every bucket.
export function BucketFlow({
  incomeMinor,
  buckets,
}: {
  incomeMinor: number;
  buckets: { id: string; name: string; color: string; amountMinor: number; percent: number; from: number; to: number }[];
}) {
  const top = 30;
  const tall = 300; // height of the income bar
  const gap = 6; // space between buckets on the right
  const unit = tall / 100;
  const nodes = buckets.map((b, i) => ({ ...b, y0: top + b.from * unit + i * gap, y1: top + b.to * unit + i * gap }));
  // Labels follow their bucket but never sit closer than 36px to the one above.
  const labels: number[] = [];
  nodes.forEach((n, i) => {
    const mid = (n.y0 + n.y1) / 2;
    labels.push(i === 0 ? Math.max(mid, top + 14) : Math.max(mid, labels[i - 1] + 36));
  });
  const height = Math.max(nodes[nodes.length - 1].y1, labels[labels.length - 1] + 18) + 6;
  const lx = 16;
  const rx = 146;
  return (
    <svg
      width="100%"
      viewBox={`0 0 358 ${height}`}
      role="img"
      aria-label={`Income ${aed(incomeMinor)} split into ${buckets.map((b) => `${b.name} ${aed(b.amountMinor)}`).join(", ")}`}
      className="flow"
    >
      <text x="0" y="16" fontSize="13" fontWeight="600" fill="var(--ink)">Income {aed(incomeMinor)}</text>
      <rect x="0" y={top} width={lx} height={tall} rx="3" fill="var(--ink)" />
      {nodes.map((n) => {
        const a = top + n.from * unit;
        const b = top + n.to * unit;
        const c = (lx + rx) / 2;
        return (
          <a key={n.id} href={`#${n.id}`}>
            <title>{`${n.name}: ${aed(n.amountMinor)}, ${n.percent}% of income`}</title>
            <path
              d={`M${lx} ${a}C${c} ${a} ${c} ${n.y0} ${rx} ${n.y0}V${n.y1}C${c} ${n.y1} ${c} ${b} ${lx} ${b}Z`}
              fill={n.color}
              opacity="0.35"
            />
            <rect x={rx} y={n.y0} width="14" height={Math.max(2, n.y1 - n.y0)} rx="2" fill={n.color} />
          </a>
        );
      })}
      {nodes.map((n, i) => {
        const mid = (n.y0 + n.y1) / 2;
        const ly = labels[i];
        return (
          <g key={n.id}>
            {Math.abs(ly - mid) > 2 && <path d={`M${rx + 16} ${mid}L${rx + 24} ${ly - 4}`} stroke="var(--ink-soft)" strokeWidth="1" />}
            <text x={rx + 28} y={ly - 2} fontSize="13" fontWeight="600" fill="var(--ink)">{n.name}</text>
            <text x={rx + 28} y={ly + 13} fontSize="12" fill="var(--ink-soft)">
              {aed(n.amountMinor)} · {n.percent}%
            </text>
          </g>
        );
      })}
    </svg>
  );
}

// "Paid from": one chip per account the family typed in. Used on Add spending, the receipt and statement uploads.
export function AccountPicker({ value, onChange, label = "Paid from", accounts = sampleAccounts }: {
  value: string; onChange: (id: string) => void; label?: string; accounts?: { id: string; label: string; last4?: string }[];
}) {
  return (
    <div style={{ display: "grid", gap: 6 }}>
      <span className="muted">{label}</span>
      <div className="chips" style={{ marginBottom: 0 }} role="group" aria-label={label}>
        {accounts.map((a) => (
          <button key={a.id} type="button" className={`chip${a.id === value ? " on" : ""}`} aria-pressed={a.id === value} onClick={() => onChange(a.id)}>
            {a.label}{a.last4 ? ` ···${a.last4}` : ""}
          </button>
        ))}
      </div>
    </div>
  );
}

// "Pay from" folded to one line: the chosen account, and Change to open the full list.
// Keeps each waiting chit short enough that Approve and Decline stay in view.
export function PayFrom({ value, onChange, accounts }: {
  value: string; onChange: (id: string) => void; accounts: { id: string; label: string; last4?: string }[];
}) {
  const [open, setOpen] = useState(false);
  const chosen = accounts.find((a) => a.id === value);
  if (open) {
    return (
      <div className="payfrom-pick">
        <AccountPicker label="Pay from" value={value} accounts={accounts} onChange={(id) => { onChange(id); setOpen(false); }} />
      </div>
    );
  }
  return (
    <div className="payfrom">
      <span>
        Pay from <b>{chosen ? `${chosen.label}${chosen.last4 ? ` ···${chosen.last4}` : ""}` : "an account"}</b>
      </span>
      <button type="button" className="text" onClick={() => setOpen(true)} aria-label="Change the account to pay from">
        Change
      </button>
    </div>
  );
}

// The card bill warning, in the stamp style. Every figure is the engine's card bill forecast.
// Pass `live` (the core's card check for this amount) to show the family's own; otherwise the sample is used.
// `compact` is one line, for the request slips on Today, where Change (pay from a bank) is the way out.
export function CardWarning({ accountId, hint = true, compact = false, live }: {
  accountId: string; hint?: boolean; compact?: boolean; live?: { card: string; due: string; withMinor: number; freeByDueMinor: number; fits: boolean } | null;
}) {
  const sample = cardCheck[accountId];
  const acct = sampleAccounts.find((a) => a.id === accountId);
  const check = live !== undefined
    ? (live && !live.fits ? live : null)
    : sample && acct ? { card: acct.label, due: sample.due, withMinor: sample.withMinor, freeByDueMinor: sample.freeByDueMinor } : null;
  if (!check) return null;
  if (compact) {
    return (
      <p className="warn-line" role="note">
        <Icon name="warn" size={16} />
        <span>The card bill on {check.due} would be {aed(check.withMinor)}, with only {aed(check.freeByDueMinor)} free by then.</span>
      </p>
    );
  }
  return (
    <div className="card-warn" role="note">
      <span className="warn-stamp">Card check</span>
      <p>
        {check.card}&apos;s bill on {check.due} would be <b>{aed(check.withMinor)}</b>. Only <b>{aed(check.freeByDueMinor)}</b> is free by then.
      </p>
      {hint && <p className="muted">Pay from a bank account instead, or wait until after the statement date.</p>}
    </div>
  );
}
