"use client";

import { useEffect, useState } from "react";
import { Count, DemoTesterSummary, feedbackApi, FeedbackResults, KID_LIKES, labelOf, MOST_USEFUL, PRICES, TRACK_TODAY } from "@/lib/feedback";
import { Back, Loading, Masthead } from "../../../ui";
import { useSession } from "../../../use-session";

// The app owner's view of every real family's feedback and interview answers (never the demo family), with CSV
// downloads for a spreadsheet. Only the usernames in FEEDBACK_ADMINS can open it; the core checks that too.
// The numbers are the core's; this page only shows them.
export default function FeedbackResultsPage() {
  const { me } = useSession("PARENT");
  const [r, setR] = useState<FeedbackResults | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    if (!me) return;
    feedbackApi.results().then(setR).catch((e) => setError((e as Error).message));
  }, [me]);

  if (!me) return <Loading />;
  if (error) {
    return (
      <div className="stack">
        <Back href="/parent/feedback" label="Feedback" />
        <p className="error" role="alert">{error}</p>
        <p className="muted" style={{ fontSize: 14 }}>
          You are logged in as {me.displayName}. The app owner&apos;s login usernames go in FEEDBACK_ADMINS (GitHub:
          Settings, Environments, production, as a variable or a secret), comma-separated. Then run Deploy again.
        </p>
      </div>
    );
  }
  if (!r) return <Loading />;

  const download = (what: "interviews" | "feedback" | "demo") => feedbackApi.download(what).catch((e) => setError((e as Error).message));
  const yes = r.wouldPay.find((c) => c.key === "YES");
  const maybe = r.wouldPay.find((c) => c.key === "MAYBE");

  return (
    <div className="stack">
      <Back href="/parent/feedback" label="Feedback" />
      <Masthead title="Feedback results" sub={`Real families first (the demo family is left out), then people who only tried the demo. ${r.families} ${r.families === 1 ? "family" : "families"} so far.`} />

      <section className="card" style={{ display: "grid", gap: 12 }}>
        <h2 className="card-title" style={{ margin: 0 }}>Would they pay?</h2>
        <div className="stat-row">
          <div className="stat"><b>{r.interviews}</b><span>parents answered</span></div>
          <div className="stat"><b>{yes?.percent ?? 0}%</b><span>said yes ({maybe?.percent ?? 0}% maybe)</span></div>
          <div className="stat"><b>{r.payPlannedPriceOrMorePercent}%</b><span>would pay AED {r.plannedPriceAed}+ a month ({r.payPlannedPriceOrMore})</span></div>
          <div className="stat"><b>{r.medianMaxMonthlyAed === null ? "–" : r.medianMaxMonthlyAed === 0 ? "Free" : `AED ${r.medianMaxMonthlyAed}`}</b><span>middle answer for price</span></div>
          <div className="stat"><b>{r.nps ?? "–"}</b><span>recommend score (−100 to 100){r.averageRecommend !== null ? `, average ${r.averageRecommend}/10` : ""}</span></div>
        </div>
        <Bars title="Would you pay?" counts={r.wouldPay} label={(k) => ({ YES: "Yes", MAYBE: "Maybe", NO: "No" })[k] ?? k} />
        <Bars title="Most they would pay a month" counts={r.maxMonthlyAed} label={(k) => labelOf(PRICES, k)} />
        {r.interviews < 5 && <p className="muted" style={{ margin: 0, fontSize: 13 }}>Fewer than 5 answers: quote the counts, not the percentages.</p>}
      </section>

      <section className="card" style={{ display: "grid", gap: 12 }}>
        <Bars title="Which part helped most" counts={r.mostUseful} label={(k) => labelOf(MOST_USEFUL, k)} />
        <Bars title="How they kept track before" counts={r.trackToday} label={(k) => labelOf(TRACK_TODAY, k)} />
      </section>

      <Quotes title="The hardest part of family money" items={r.hardestParts} />
      <Quotes title="What would make it worth paying for" items={r.worthPayingFor} />

      <section className="card" style={{ display: "grid", gap: 12 }}>
        <h2 className="card-title" style={{ margin: 0 }}>Quick ratings</h2>
        <div className="stat-row">
          <div className="stat"><b>{r.parentAverage ?? "–"}</b><span>parents, out of 5 ({r.parentRatings})</span></div>
          <div className="stat"><b>{r.kidAverage ?? "–"}</b><span>kids, out of 5 ({r.kidRatings}; faces 1, 3, 5)</span></div>
          <div className="stat"><b>{r.followUpOk}</b><span>parents happy to have a chat</span></div>
        </div>
        {r.kidLiked.length > 0 && <Bars title="Kids' favourite part" counts={r.kidLiked} label={(k) => labelOf(KID_LIKES, k)} />}
        {r.comments.length > 0 ? (
          <ul className="quote-list">
            {r.comments.map((c, i) => (
              <li key={i}>
                &ldquo;{c.comment}&rdquo;{" "}
                <span className="muted">· {c.role === "CHILD" ? "kid" : "parent"}, {c.rating}/5, {new Date(c.at).toLocaleDateString("en-GB", { day: "numeric", month: "short" })}</span>
              </li>
            ))}
          </ul>
        ) : <p className="muted" style={{ margin: 0 }}>No comments yet.</p>}
      </section>

      <DemoTesters d={r.demoTesters} planned={r.plannedPriceAed} />

      <section className="card" style={{ display: "grid", gap: 8 }}>
        <h2 className="card-title" style={{ margin: 0 }}>Download for a spreadsheet</h2>
        <div className="actions" style={{ marginTop: 0 }}>
          <button type="button" className="quiet" onClick={() => download("interviews")}>Answers (CSV)</button>
          <button type="button" className="quiet" onClick={() => download("feedback")}>Ratings and comments (CSV)</button>
          <button type="button" className="quiet" onClick={() => download("demo")}>Tried the demo (CSV)</button>
        </div>
        <p className="muted" style={{ margin: 0, fontSize: 13 }}>Emails are only in the file for parents who ticked &ldquo;You can email me&rdquo;.</p>
      </section>
    </div>
  );
}

function Bars({ title, counts, label }: { title: string; counts: Count[]; label: (k: string) => string }) {
  return (
    <div className="result-bars">
      <p className="label" style={{ margin: 0 }}>{title}</p>
      {counts.map((c) => (
        <div className="result-bar" key={c.key}>
          <span>{label(c.key)}</span>
          <span className="track" aria-hidden="true"><span className="fill" style={{ display: "block", width: `${c.percent}%` }} /></span>
          <span className="n">{c.n} · {c.percent}%</span>
        </div>
      ))}
    </div>
  );
}

function Quotes({ title, items }: { title: string; items: string[] }) {
  if (!items.length) return null;
  return (
    <section className="card" style={{ display: "grid", gap: 8 }}>
      <h2 className="card-title" style={{ margin: 0 }}>{title}</h2>
      <ul className="quote-list">{items.map((q, i) => <li key={i}>&ldquo;{q}&rdquo;</li>)}</ul>
    </section>
  );
}

/** People who only tried the demo family and answered on the public page /feedback: kept apart from real families. */
function DemoTesters({ d, planned }: { d: DemoTesterSummary; planned: number }) {
  const yes = d.wouldPay.find((c) => c.key === "YES");
  return (
    <section className="card" style={{ display: "grid", gap: 12 }}>
      <div>
        <h2 className="card-title" style={{ margin: 0 }}>Tried the demo</h2>
        <p className="muted" style={{ margin: "4px 0 0", fontSize: 13 }}>
          Answers from the public page /feedback (no account). Counted apart from the real families above.
        </p>
      </div>
      {d.interviews === 0 ? <p className="muted" style={{ margin: 0 }}>No answers yet.</p> : (
        <>
          <div className="stat-row">
            <div className="stat"><b>{d.interviews}</b><span>people answered</span></div>
            <div className="stat"><b>{yes?.percent ?? 0}%</b><span>said yes</span></div>
            <div className="stat"><b>{d.payPlannedPriceOrMorePercent}%</b><span>would pay AED {planned}+ a month ({d.payPlannedPriceOrMore})</span></div>
            <div className="stat"><b>{d.medianMaxMonthlyAed === null ? "–" : d.medianMaxMonthlyAed === 0 ? "Free" : `AED ${d.medianMaxMonthlyAed}`}</b><span>middle answer for price</span></div>
            <div className="stat"><b>{d.nps ?? "–"}</b><span>recommend score{d.averageRecommend !== null ? `, average ${d.averageRecommend}/10` : ""}</span></div>
            <div className="stat"><b>{d.followUpOk}</b><span>happy to have a chat</span></div>
          </div>
          <Bars title="Would you pay?" counts={d.wouldPay} label={(k) => ({ YES: "Yes", MAYBE: "Maybe", NO: "No" })[k] ?? k} />
          <Bars title="Most they would pay a month" counts={d.maxMonthlyAed} label={(k) => labelOf(PRICES, k)} />
          <Bars title="Which part would help most" counts={d.mostUseful} label={(k) => labelOf(MOST_USEFUL, k)} />
          <Bars title="How they keep track today" counts={d.trackToday} label={(k) => labelOf(TRACK_TODAY, k)} />
          {d.hardestParts.length > 0 && <><p className="label" style={{ margin: 0 }}>The hardest part of family money</p>
            <ul className="quote-list">{d.hardestParts.map((q, i) => <li key={i}>&ldquo;{q}&rdquo;</li>)}</ul></>}
          {d.worthPayingFor.length > 0 && <><p className="label" style={{ margin: 0 }}>What would make it worth paying for</p>
            <ul className="quote-list">{d.worthPayingFor.map((q, i) => <li key={i}>&ldquo;{q}&rdquo;</li>)}</ul></>}
        </>
      )}
    </section>
  );
}
