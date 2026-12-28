"use client";

import Link from "next/link";
import { useRef, useState } from "react";
import { agent, AgentStep } from "@/lib/api";
import { advice, BucketSpendTable, core, rulesApi } from "@/lib/live";
import { useVoice } from "./voice";

interface Turn {
  from: "me" | "agent";
  text: string;
  // A rule the agent just drafted: the parent can turn it on right here (the core only takes that from a parent's tap)
  rule?: { id: string; state: "draft" | "on" | "busy"; note?: string };
  steps?: AgentStep[];
  planned?: boolean;
  // Payments the Bookkeeper just recorded from the parent's words: one tap takes them back
  recorded?: { ids: string[]; state: "saved" | "busy" | "undone"; note?: string };
  // After a "how are we doing" answer: the month by money bucket, straight from the core, as a card under the words
  buckets?: BucketSpendTable;
}

// The agent tools whose answers are about this month's money: their answer gets the bucket card under it
const MONTH_TOOLS = ["budgets_this_month", "money_this_month"];
// The same questions in words, for when the AI is off and the fixed path answers
const MONTH_ASK = /\b(how are we doing|how('s| is) (the|this) month|over budget|budgets?)\b/i;

// The Gatekeeper's answer after drafting a rule: I've written this down as a rule: "No energy drinks for Layla" (...)
const DRAFTED = /I've written this down as a rule: "([^"]+)"/;

// A small chat box that talks to the agent service. Used by both the child and parent pages.
// `source` is a line shown under each agent answer, e.g. where its numbers came from.
// `voice`: "on" adds the mic (Family Plus), "locked" says voice comes with Family Plus, left out means no voice at all.
export function AgentChat({
  title,
  placeholder,
  suggestions = [],
  intro,
  source,
  onReply,
  voice,
  leading,
  buckets = false,
  className,
}: {
  title: string;
  placeholder: string;
  suggestions?: string[];
  intro?: string | null;
  source?: string;
  onReply?: () => void;
  voice?: "on" | "locked";
  // Something at the start of the message row, like the + that opens every action (parents' Chat home)
  leading?: React.ReactNode;
  // Parents only: show the month by money bucket under an answer about this month's money
  buckets?: boolean;
  className?: string;
}) {
  const [text, setText] = useState("");
  const [turns, setTurns] = useState<Turn[]>([]);
  const [busy, setBusy] = useState(false);
  // What the mic heard waits in the box: a misheard amount would record the wrong payment, so the parent checks it
  // and taps Send. Only the answer to a spoken message is read aloud.
  const [checkHeard, setCheckHeard] = useState(false);
  const spokenText = useRef<string | null>(null);
  const input = useRef<HTMLInputElement>(null);
  const v = useVoice((words) => {
    setText(words);
    spokenText.current = words;
    setCheckHeard(true);
    input.current?.focus();
  });
  const mic = voice === "on" && v.canListen;
  // "Clear chat" starts again: the messages on screen go (the button waits while an answer is on its way).
  // The agent reads each message on its own (no earlier turns are sent), so the next message starts fresh too.
  // Payments, rules and requests already saved stay saved: clearing only tidies the screen.
  const round = useRef(0);
  const [cleared, setCleared] = useState(false);

  function clear() {
    round.current += 1;
    if (v.listening) v.stop();
    if (v.speaking) v.stopSpeaking();
    spokenText.current = null;
    setCheckHeard(false);
    setTurns([]);
    setText("");
    setBusy(false);
    setCleared(true);
    input.current?.focus();
  }

  async function send(message: string) {
    if (!message.trim() || busy) return;
    const fromVoice = spokenText.current !== null && message === text;
    spokenText.current = null;
    setCheckHeard(false);
    setCleared(false);
    const mine = round.current;
    setBusy(true);
    setTurns((t) => [...t, { from: "me", text: message }]);
    setText("");
    try {
      const res = await agent.chat(message);
      if (mine !== round.current) return;
      // A rule the Gatekeeper drafted, from the answer or from the step that drafted it
      const label = [res.reply, ...(res.steps ?? []).map((s) => s.result)].map((t) => t.match(DRAFTED)?.[1]).find(Boolean);
      const draft = label ? (await rulesApi.list().catch(() => [])).find((r) => r.status === "DRAFT" && r.label === label) : undefined;
      const ids = (res.steps ?? []).filter((s) => s.tool === "record_payment").flatMap((s) => s.refs ?? []);
      const table = buckets && !ids.length && ((res.steps ?? []).some((s) => s.ok && MONTH_TOOLS.includes(s.tool)) || MONTH_ASK.test(message))
        ? await advice.byBucket().catch(() => undefined) : undefined;
      if (mine !== round.current) return;
      setTurns((t) => [...t, {
        from: "agent", text: res.reply, rule: draft && { id: draft.id, state: "draft" }, steps: res.steps, planned: res.planned,
        recorded: ids.length ? { ids, state: "saved" } : undefined, buckets: table,
      }]);
      if (fromVoice) v.speak(res.reply);
      onReply?.();
    } catch (err) {
      if (mine === round.current) setTurns((t) => [...t, { from: "agent", text: `That didn't send. ${(err as Error).message}` }]);
    } finally {
      if (mine === round.current) setBusy(false);
    }
  }

  async function turnOn(i: number, id: string) {
    const set = (rule: Turn["rule"]) => setTurns((t) => t.map((x, j) => (j === i ? { ...x, rule } : x)));
    set({ id, state: "busy" });
    try {
      const on = await rulesApi.confirm(id);
      set({ id, state: "on", note: on.replaces.length ? `On. It replaces "${on.replaces.join('", "')}".` : `On. "${on.label}" is checked from now on.` });
      onReply?.();
    } catch (err) {
      set({ id, state: "draft", note: (err as Error).message });
    }
  }

  async function undo(i: number, ids: string[]) {
    const set = (recorded: Turn["recorded"]) => setTurns((t) => t.map((x, j) => (j === i ? { ...x, recorded } : x)));
    set({ ids, state: "busy" });
    try {
      for (const id of ids) await core.undoPayment(id);
      set({ ids, state: "undone", note: ids.length > 1 ? "Undone. Those payments no longer count." : "Undone. That payment no longer counts." });
      onReply?.();
    } catch (err) {
      set({ ids, state: "saved", note: (err as Error).message });
    }
  }

  return (
    <section className={`panel chat${className ? ` ${className}` : ""}`} aria-label={title}>
      <div className="chat-head">
        <strong>{title}</strong>
        {turns.length > 0 && (
          // Waits while an answer is on its way, so a payment's Undo is never cleared before it shows
          <button type="button" className="quiet chat-clear" onClick={clear} disabled={busy}>Clear chat</button>
        )}
      </div>
      {cleared && turns.length === 0 && (
        <p className="muted chat-cleared" role="status">
          Chat cleared. You can start again. Anything already saved, like a payment, stays saved.
        </p>
      )}
      <div className="turns" aria-live="polite">
        {intro && turns.length === 0 && <p className="turn-agent">{intro}</p>}
        {turns.map((t, i) =>
          t.from === "me" ? (
            <p key={i} className="turn-me">{t.text}</p>
          ) : (
            <div key={i} style={{ display: "contents" }}>
              <p className="turn-agent">{t.text}</p>
              {t.rule && t.rule.state !== "on" && (
                <button type="button" style={{ justifySelf: "start" }} disabled={t.rule.state === "busy"} onClick={() => turnOn(i, t.rule!.id)}>
                  {t.rule.state === "busy" ? "Turning on…" : "Turn on"}
                </button>
              )}
              {t.rule?.note && <p className="muted" role="status">{t.rule.note}</p>}
              {t.recorded && t.recorded.state !== "undone" && (
                <button type="button" className="quiet" style={{ justifySelf: "start" }} disabled={t.recorded.state === "busy"}
                  onClick={() => undo(i, t.recorded!.ids)}>
                  {t.recorded.state === "busy" ? "Undoing…" : "Undo"}
                </button>
              )}
              {t.recorded && t.recorded.state === "saved" && t.recorded.ids.length === 1 && (
                <Link href={`/parent/money/add?edit=${t.recorded.ids[0]}`} className="link" style={{ justifySelf: "start", fontSize: 14 }}>
                  Change it (budget, amount, date or what paid)
                </Link>
              )}
              {t.recorded?.note && <p className="muted" role="status">{t.recorded.note}</p>}
              {t.buckets && <BucketCard t={t.buckets} />}
              {t.steps && t.steps.length > 0 && <Steps steps={t.steps} planned={!!t.planned} />}
              {source && <p className="turn-source">{source}</p>}
            </div>
          ),
        )}
        {busy && <p className="thinking">Working it out…</p>}
      </div>
      {suggestions.length > 0 && (
        <div className="chips">
          {suggestions.map((s) => (
            <button key={s} type="button" className="chip" onClick={() => send(s)} disabled={busy}>
              {s}
            </button>
          ))}
        </div>
      )}
      <form
        className={leading ? "has-lead" : undefined}
        onSubmit={(e) => {
          e.preventDefault();
          send(text);
        }}
      >
        {leading}
        <input ref={input} aria-label={title} placeholder={v.listening ? "Listening…" : placeholder}
          value={v.listening ? v.heard : text} readOnly={v.listening}
          onChange={(e) => { setText(e.target.value); if (!e.target.value) setCheckHeard(false); }} />
        {mic && (
          <button type="button" className={v.listening ? "mic on" : "mic quiet"} disabled={busy}
            aria-pressed={v.listening} aria-label={v.listening ? "Stop listening" : "Speak instead of typing"}
            onClick={() => (v.listening ? v.stop() : v.start())}>
            <MicIcon />
          </button>
        )}
        <button type="submit" disabled={busy || v.listening}>Send</button>
      </form>
      {mic && (v.error || checkHeard || v.listening || v.speaking) && (
        <p className="voice-note" role="status">
          {v.listening ? "Listening. Say it like you'd type it, then pause."
            : v.error ? v.error
            : v.speaking ? <>Reading the answer aloud. <button type="button" className="link-button" onClick={v.stopSpeaking}>Stop</button></>
            : <>I heard: <b>&ldquo;{text}&rdquo;</b>. Check it, especially the amount, then tap Send. You can fix it in the box.</>}
        </p>
      )}
      {mic && v.canSpeak && (
        <label className="voice-toggle">
          <input type="checkbox" checked={v.speakAnswers} onChange={(e) => v.setSpeakAnswers(e.target.checked)} />
          Read answers to spoken messages aloud
        </label>
      )}
      {voice === "on" && !v.canListen && (
        <p className="voice-note">Voice chat needs Chrome, Edge or Safari. You can still type here.</p>
      )}
      {voice === "locked" && (
        <p className="voice-note">Talk instead of typing with Family Plus voice chat.</p>
      )}
    </section>
  );
}

function MicIcon() {
  return (
    <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round"
      strokeLinejoin="round" aria-hidden="true">
      <rect x="9" y="3" width="6" height="11" rx="3" />
      <path d="M5 11a7 7 0 0 0 14 0M12 18v3" />
    </svg>
  );
}

// What each tool is, in words a parent understands
const TOOL_WORDS: Record<string, string> = {
  spending_story: "looked at the spending",
  log_what_i_bought: "logged what was bought",
  record_payment: "recorded the payment",
  can_we_afford: "checked the money and the family rules",
  find_best_price: "searched the shops",
  draft_family_rule: "wrote a rule draft",
  plan_this_month: "made this month's plan",
  plan_dinners: "planned the dinners",
  plan_outings: "planned outings",
  savings_what_if: "ran the savings calculator",
  money_this_month: "read this month's money",
  budgets_this_month: "read the budgets",
  family_goals: "read the goals",
  family_rules: "read the family rules",
  odd_charges: "looked for odd charges",
  "safety check": "checked the message first",
};

// "How I worked this out": every step the agent took for this answer, in order
function Steps({ steps, planned }: { steps: AgentStep[]; planned: boolean }) {
  return (
    <details className="agent-steps">
      <summary>
        How I worked this out · {planned ? `${steps.length} step${steps.length === 1 ? "" : "s"}, chosen by the AI` : "AI off, fixed path"}
      </summary>
      <ol>
        {steps.map((s, i) => (
          <li key={i} className={s.ok ? undefined : "failed"}>
            <b>{s.agent === "Core" ? "Money engine" : s.agent}</b> {TOOL_WORDS[s.tool] ?? s.tool}
            {s.said && <span className="muted"> · asked: &ldquo;{s.said}&rdquo;</span>}
            {s.changes && <span className="step-tag">{s.tool === "log_what_i_bought" || s.tool === "record_payment" ? "saved" : "draft, needs a parent's tap"}</span>}
            <span className="step-result">{s.result.length > 240 ? `${s.result.slice(0, 240)}…` : s.result}</span>
          </li>
        ))}
      </ol>
    </details>
  );
}

// The month by money bucket, under an answer about this month: planned, spent and left, with what is over in red.
// Every figure is the core's (GET /api/budgets/by-bucket); the full table with each budget is on Budgets.
function BucketCard({ t }: { t: BucketSpendTable }) {
  const num = (m: { text: string }) => m.text.replace(/^[A-Z]{3}\s*/, "");
  const over = t.buckets.flatMap((b) => b.rows).filter((r) => r.over && r.over.minor > 0);
  return (
    <section className="chat-card" aria-label={`${t.monthLabel} by money bucket`}>
      <b>{t.monthLabel} by bucket</b>
      <table className="pvs">
        <thead>
          <tr><th scope="col">Bucket</th><th scope="col">Planned</th><th scope="col">Spent</th><th scope="col">Left</th></tr>
        </thead>
        <tbody>
          {t.buckets.map((b) => (
            <tr key={b.kind} className="pvs-bucket">
              <th scope="row">{b.label}</th>
              <td>{num(b.planned)}</td>
              <td className={b.over && b.over.minor > 0 ? "over" : undefined}>{b.spent ? num(b.spent) : <span className="muted">–</span>}</td>
              {b.over && b.over.minor > 0 ? <td className="over">−{num(b.over)}</td> : <td>{b.left ? num(b.left) : <span className="muted">–</span>}</td>}
            </tr>
          ))}
        </tbody>
      </table>
      {over.map((r) => (
        <p key={r.label} className="chat-card-over">
          <span>{r.label}: {r.over!.text} over</span>
          {r.category && <Link href={`/parent/money/budgets/spending?c=${r.category}`} className="link">See payments</Link>}
        </p>
      ))}
      <Link href="/parent/money/budgets" className="link">Open Budgets</Link>
    </section>
  );
}
