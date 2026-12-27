"use client";

import Link from "next/link";
import { useEffect, useRef, useState } from "react";
import { api, cur, uaeFeatures } from "@/lib/api";
import { jarLabel } from "@/lib/live";
import { showSaved } from "@/lib/saved";
import { Comparison, findPrices, Offer } from "@/lib/prices";
import { AgentChat } from "../../agent-chat";
import { PriceResults, useSearchStep } from "../../price-results";
import { Loading } from "../../ui";
import { useSession } from "../../use-session";
import { BuddySays, Camel, CamelSearching } from "../kid-ui";

// Kid Chat (route /child/ask): tell the agent what I bought, find the best price for something I want and ask a parent for it,
// or ask for something directly. Nobody pastes links: the kid says what it is and the app searches the shops
// (the core's price comparison). Picking an offer sends a request with the core's price, not a typed one.
// While a request is on its way the buttons wait, and the answer shows right under the button that was pressed,
// so nobody taps again thinking nothing happened. The core also treats a repeat of the same ask as the same request.
// Two big choices first, "I bought something" and "I want something", so a 9-year-old only sees one job at a time.
// Asking for something the shops don't have is folded under the search.
// Before the shops' offers show, "Stop and think" turns the price into weeks of the kid's own pocket money (the core
// works it out) and asks "Need or want?", one tap, so every ask is also a small money lesson.
const IDEAS = ["Sony WH-CH720N headphones", "wireless headphones", "LEGO building set", "Nintendo Switch game"];

export default function ChildAsk() {
  const { me, error, setError, reload } = useSession("CHILD");
  const [want, setWant] = useState("");
  const [finding, setFinding] = useState(false);
  const [found, setFound] = useState<{ comparison: Comparison | null; reply: string } | null>(null);
  const [title, setTitle] = useState("");
  const [amount, setAmount] = useState("");
  // What happened to the last send, shown next to where it was sent from: an offer or the "something else" form
  const [sent, setSent] = useState<{ text: string; ok: boolean; at: "offer" | "form" } | null>(null);
  const [sending, setSending] = useState(false);
  const [sentOffers, setSentOffers] = useState<Record<string, string>>({});
  const notice = useRef<HTMLDivElement>(null);
  const step = useSearchStep(finding);
  const [mode, setMode] = useState<"bought" | "want">("bought");
  const [own, setOwn] = useState(false);
  const [thought, setThought] = useState<"need" | "want" | null>(null);
  // Home's "Tell me in Chat" opens on what I bought; ?do=want opens on what I want
  useEffect(() => {
    if (new URLSearchParams(window.location.search).get("do") === "want") setMode("want");
  }, []);

  // Bring the answer into view on a phone, where it could be below the fold
  useEffect(() => {
    if (sent) notice.current?.scrollIntoView({ behavior: "smooth", block: "center" });
  }, [sent]);

  if (!me) return <Loading />;
  const young = me.ageBand === "CHILD_6_9";
  // Price search looks in UAE shops: outside the UAE (or not in dirhams) a kid types the price themselves
  const search = uaeFeatures();

  function told(saved: { status: string; agentSummary?: string }, what: string, at: "offer" | "form") {
    // A family rule can stop a request before it reaches a parent; the core says which rule and why
    const blocked = saved.status === "BLOCKED";
    if (!blocked) showSaved(`Sent to your parents: "${what}".`);
    setSent({
      at, ok: !blocked,
      text: blocked
        ? `Not sent: ${saved.agentSummary ?? "it is against a family rule."} Ask a parent if you think that's wrong.`
        : `Sent to your parents! They can see "${what}" now, and their answer will show on Home.`,
    });
  }

  async function find(text: string) {
    if (!text.trim() || finding) return;
    setWant(text);
    setFinding(true);
    setSent(null);
    setFound(null);
    setSentOffers({});
    setThought(null);
    try {
      setFound(await findPrices(text));
      setError(null);
    } catch (err) {
      setError((err as Error).message);
    } finally {
      setFinding(false);
    }
  }

  // One ask per search: once a shop's offer is sent, the other shops wait, so a parent never gets the same thing twice
  const askedOne = Object.values(sentOffers).includes("Sent ✓");

  async function ask(o: Offer) {
    if (!found?.comparison || sending || askedOne) return;
    setSending(true);
    setSent(null);
    try {
      const saved = await api.requestOffer(found.comparison.id, o.key, o.title);
      setError(null);
      setSentOffers((m) => ({ ...m, [o.key]: saved.status === "BLOCKED" ? "Not sent" : "Sent ✓" }));
      told(saved, saved.title, "offer");
      reload();
    } catch (err) {
      setSent({ at: "offer", ok: false, text: `That didn't go through: ${(err as Error).message} Try again.` });
    } finally {
      setSending(false);
    }
  }

  async function submit(e: React.FormEvent) {
    e.preventDefault();
    if (sending) return;
    setSent(null);
    // Convert "300" or "12.50" to fils without floating-point maths.
    const match = amount.trim().match(/^(\d+)(?:\.(\d{1,2}))?$/);
    if (!match) {
      setSent({ at: "form", ok: false, text: "Enter the price as a number, like 300 or 12.50." });
      return;
    }
    const fils = Number(match[1]) * 100 + Number((match[2] ?? "").padEnd(2, "0"));
    setSending(true);
    try {
      const saved = await api.createRequest(title, fils);
      setError(null);
      told(saved, title, "form");
      setTitle("");
      setAmount("");
      reload();
    } catch (err) {
      setSent({ at: "form", ok: false, text: `That didn't go through: ${(err as Error).message} Try again.` });
    } finally {
      setSending(false);
    }
  }

  function Notice({ at }: { at: "offer" | "form" }) {
    if (sent?.at !== at) return null;
    return (
      <div ref={notice} className={sent.ok ? "sent-note" : "error"} role={sent.ok ? "status" : "alert"}>
        {sent.text}
      </div>
    );
  }

  const c = found?.comparison;
  const blocked = c?.assessment?.blocked;
  const wallet = c?.assessment?.kid;

  return (
    <div className={`stack${young ? " young" : ""}`}>
      <header className="kid-head">
        <h1>Chat</h1>
      </header>
      <div className="kid-choice" role="group" aria-label="What do you want to tell me?">
        <button type="button" className={mode === "bought" ? "on" : undefined} aria-pressed={mode === "bought"} onClick={() => setMode("bought")}>
          I bought something
        </button>
        <button type="button" className={mode === "want" ? "on" : undefined} aria-pressed={mode === "want"} onClick={() => setMode("want")}>
          I want something
        </button>
      </div>
      <BuddySays>
        <p>{mode === "bought"
          ? "Tell me what you bought and how much. I'll keep your picture right, and you get a star."
          : search ? "Tell me what you want. I'll find the best price, then you can ask a parent for it."
          : "Tell me what you want and what it costs, and I'll ask a parent for you."}</p>
      </BuddySays>

      {mode === "bought" && <>
      <AgentChat
        title="What did you buy?"
        placeholder={search ? "12 dirhams shawarma" : `12 ${cur()} lunch`}
        suggestions={search ? ["12 dirhams shawarma", "8 dirhams chicken wrap", "5 dirhams juice"]
          : [`12 ${cur()} lunch`, `8 ${cur()} comic`, `5 ${cur()} juice`]}
      />

      </>}

      {mode === "want" && <>
      {search && <section className="panel" aria-label="Something you want">
        <strong>Something you want</strong>
        <form
          onSubmit={(e) => {
            e.preventDefault();
            find(want);
          }}
          style={{ display: "flex", gap: 8 }}
        >
          <input aria-label="What do you want?" placeholder={young ? "A LEGO set" : "Wireless headphones"} value={want} onChange={(e) => setWant(e.target.value)} />
          <button type="submit" disabled={finding}>Find it</button>
        </form>
        <div className="chips" style={{ marginBottom: 0 }}>
          {IDEAS.map((s) => (
            <button key={s} type="button" className="chip" onClick={() => find(s)} disabled={finding}>
              {s}
            </button>
          ))}
        </div>
      </section>}

      {finding && <CamelSearching step={step} />}

      {found && !c && <p className="turn-agent">{found.reply}</p>}
      {c && (
        <section className="stack" style={{ gap: 10 }}>
          {blocked ? (
            <p className="turn-agent">
              {c.assessment!.facts.find((f) => f.startsWith("Family rule")) ?? "That one is against a family rule."} I won&apos;t send it to a parent.
              {c.assessment!.facts.some((f) => f.includes("you must not have")) &&
                " How about some fruit, or a cheese sandwich from home? A grown-up can check the label with you."}
            </p>
          ) : c.best ? (
            <p className="turn-agent">
              The best price I found is <b>{c.best.total.text}</b> at {c.best.store}.
              {wallet && (wallet.jar && wallet.jarName
                ? ` Your ${jarLabel(wallet.jarName)} jar has ${wallet.jar.text} and your wallet ${wallet.wallet.text}${wallet.walletCovers ? ": together enough, and the jar is used first." : ", so you'd need a bit more saving."}`
                : wallet.walletCovers ? ` Your wallet has ${wallet.wallet.text}, enough for this.` : ` Your wallet has ${wallet.wallet.text}, so you'd need some help or a bit more saving.`)}
              {c.assessment?.needsParent ? " A parent says yes first." : ""}
            </p>
          ) : null}
          {!blocked && c.best && (
            <StopAndThink weeks={wallet?.weeksOfPocket ?? null} toSave={wallet?.weeksToSave ?? null}
                          weekly={wallet?.pocketWeekly?.text ?? null} thought={thought} onThink={setThought} young={young} />
          )}
          <Notice at="offer" />
          {!blocked && (thought || !c.best) && <PriceResults comparison={c} action={sending ? "Sending…" : "Ask for this one"} onPick={ask} busy={sending || askedOne} done={sentOffers} />}
          <p className="trust">Prices and totals are worked out by the app from the shops&apos; own prices. Your parent sees the same comparison.</p>
        </section>
      )}

      {own || !search ? (
      <form className="panel" onSubmit={submit}>
        <strong>Ask a parent for it yourself</strong>
        <label>
          What is it?
          <input value={title} onChange={(e) => setTitle(e.target.value)} required />
        </label>
        <label>
          Price in {cur()}
          <input inputMode="decimal" placeholder="300 or 12.50" value={amount} onChange={(e) => setAmount(e.target.value)} required />
        </label>
        <button type="submit" disabled={sending}>{sending ? "Sending…" : "Send to a parent"}</button>
        <Notice at="form" />
      </form>
      ) : (
        <button type="button" className="text" style={{ justifySelf: "start" }} onClick={() => setOwn(true)}>
          Not in the shops? Ask a parent for it yourself
        </button>
      )}
      </>}
      {error && <p className="error" role="alert">{error}</p>}
    </div>
  );
}

/**
 * "Stop and think" before asking: the price as weeks of my own pocket money (from the core, drawn as one coin a week,
 * green for the weeks my jar and wallet already cover), then one tap on "I need it" or "I want it". Both are fine;
 * the camel just says what a smart next step is. The shops' offers show after the tap.
 */
function StopAndThink({ weeks, toSave, weekly, thought, onThink, young }: {
  weeks: number | null; toSave: number | null; weekly: string | null; thought: "need" | "want" | null;
  onThink: (t: "need" | "want") => void; young: boolean;
}) {
  const covered = weeks !== null && toSave !== null ? Math.max(0, weeks - toSave) : 0;
  return (
    <section className="card think-card" aria-label="Stop and think">
      <div className="row" style={{ padding: 0, alignItems: "center" }}>
        <p className="card-title" style={{ margin: 0 }}>Stop and think</p>
        <Camel size={young ? 56 : 48} />
      </div>
      {weeks !== null && weeks > 0 && (
        <>
          <div className="think-weeks">
            <b>{weeks}</b>
            <span>{weeks === 1 ? "week" : "weeks"} of your pocket money{weekly ? ` (${weekly} a week)` : ""}</span>
          </div>
          <div className="week-coins" role="img" aria-label={`${weeks} weeks, ${covered} already saved`}>
            {Array.from({ length: Math.min(weeks, 40) }, (_, i) => <span key={i} className={i < covered ? "saved" : undefined} />)}
          </div>
          {toSave !== null && (
            <p className="muted" style={{ margin: 0 }}>
              {toSave === 0 ? "Your saved money already covers it." : `About ${toSave} more ${toSave === 1 ? "week" : "weeks"} of saving would cover it.`}
            </p>
          )}
        </>
      )}
      <p style={{ margin: 0 }}><b>Is it something you need, or something you want?</b></p>
      <div className="kid-choice small" role="group" aria-label="Need or want?">
        <button type="button" className={thought === "need" ? "on" : undefined} aria-pressed={thought === "need"} onClick={() => onThink("need")}>I need it</button>
        <button type="button" className={thought === "want" ? "on" : undefined} aria-pressed={thought === "want"} onClick={() => onThink("want")}>I want it</button>
      </div>
      {thought === "need" && <p className="turn-agent" style={{ margin: 0 }}>Then asking a parent makes sense. Pick the best shop below.</p>}
      {thought === "want" && (
        <p className="turn-agent" style={{ margin: 0 }}>
          Wants are fine. If you still want it tomorrow, ask. Or save for it and it&apos;s all yours.{" "}
          <Link href="/child/learn?lesson=wait-a-day" className="link">Lesson: Wait a day</Link>
        </p>
      )}
    </section>
  );
}
