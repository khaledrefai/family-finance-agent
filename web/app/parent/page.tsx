"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { api, cur, MemberView } from "@/lib/api";
import { core, Overview, useAccounts, useLive, useMoney } from "@/lib/live";
import { useLiveEvents } from "@/lib/live-stream";
import { AgentChat } from "../agent-chat";
import { Chit } from "../chit";
import { BellLink } from "../live-ui";
import { Icon, Loading, Masthead } from "../ui";
import { useSession } from "../use-session";
import { ActionSheet } from "./actions";
import { BigPicture, NextStep } from "./big-picture";
import { PayArrived } from "./pay-arrived";

// The parents' home is the chat (route /parent). On top: the big picture (you have, paid out, saved), then
// "Waiting for you": a kid's request with Approve and Decline, pay that came in, and the one thing to do next, all
// from the core. Under it the chat with the accountant: say a payment and it is saved with Undo, ask a question and
// an answer about this month brings the bucket table with it. The + beside the box opens every action. The whole
// old Today page (bills before pay day, ways to save, decided requests) is one tap away at /parent/today.
export default function ChatHome() {
  const { me, requests, error, setError, reload } = useSession("PARENT");
  const [members, setMembers] = useState<MemberView[]>([]);
  const [actions, setActions] = useState(false);
  const { raw: cashflow, reload: reloadMoney } = useMoney(!!me);
  const { accounts, live: accountsLive } = useAccounts(!!me);
  const { data: overview, setData: setOverview } = useLive<Overview | null>(() => core.overview(), null, !!me);
  const reloadOverview = () => { core.overview().then(setOverview).catch(() => {}); };
  useLiveEvents(["BILL_DUE", "CARD_DUE", "OVERSPEND", "REQUEST_DECIDED", "REQUEST_WAITING"], reloadOverview, !!me);

  useEffect(() => {
    if (me) api.members().then(setMembers).catch(() => {});
  }, [me]);

  async function decide(id: string, decision: "approve" | "reject") {
    try {
      await api.decide(id, decision);
      await reload();
      reloadOverview();
    } catch (err) {
      setError((err as Error).message);
    }
  }

  if (!me) return <Loading />;

  const nameOf = (id: string) => members.find((m) => m.id === id)?.displayName ?? "Someone";
  const kids = members.filter((m) => m.role === "CHILD");
  // Requests from the other people in the family; one a parent made themselves is decided by the other parent
  const pending = requests.filter((r) => r.status === "PENDING");
  const payPending = cashflow?.untilNextIncome?.payPending ?? [];
  const spendable = accountsLive
    ? accounts.filter((a) => a.kind === "CASH" || (a.kind === "BANK" && !a.savings)).map((a) => ({ id: a.id, label: a.label }))
    : [];
  // The kid's request already shows here, so a "a child is waiting" next step would only repeat it
  const next = overview && overview.next.href !== "#needs-you" && overview.next.tone !== "ok" ? overview.next : null;
  const waiting = pending.length + payPending.length + (next ? 1 : 0);

  return (
    <div className="stack chat-home">
      <Masthead title={`Hi ${me.displayName}`} sub={me.familyName} action={<BellLink />} />
      {error && <p className="error" role="alert">{error}</p>}

      {overview && (
        <section className="hero compact" aria-label="Big picture">
          <BigPicture o={overview} />
          <Link href="/parent/today" className="hero-link">Today in full: free until pay day, bills, ways to save</Link>
        </section>
      )}

      {waiting > 0 && (
        <section id="needs-you" aria-label="Waiting for you" className="waiting">
          <h2 className="first section-head">Waiting for you <span className="count">{waiting}</span></h2>
          {pending.map((r) => (
            <Chit key={r.id} request={r} from={`${nameOf(r.requesterId)} asks`} stamp={false}
              corner={<Link href={`/parent/why?id=${r.id}`} className="link">Why this?</Link>}>
              {r.requesterId !== me.memberId ? (
                <>
                  {r.childPays && <p className="chit-note">On a yes, it is paid from {r.childPays} (demo money).</p>}
                  <div className="chit-actions">
                    <button onClick={() => decide(r.id, "approve")}>Approve</button>
                    <button className="decline" onClick={() => decide(r.id, "reject")}>Decline</button>
                  </div>
                </>
              ) : (
                <p className="chit-note">You asked for this, so the other parent decides.</p>
              )}
            </Chit>
          ))}
          {payPending.length > 0 && (
            <div id="pay-arrived">
              <PayArrived pending={payPending} accounts={spendable} onChanged={() => { reloadMoney(); reloadOverview(); }} />
            </div>
          )}
          {next && <NextStep step={next} />}
        </section>
      )}

      <AgentChat
        className="home-chat"
        title="Chat with the accountant"
        placeholder="Say what you spent, or ask"
        source="Totals are worked out exactly by the app, not guessed by the AI."
        voice={me.plan === "PLUS" ? "on" : "locked"}
        buckets
        intro={waiting === 0 ? "Nothing is waiting for you. Tell me what you spent, or ask how the month is going." : null}
        onReply={() => { reloadOverview(); reloadMoney(); }}
        leading={
          <button type="button" className="quiet chat-plus" aria-label="What do you want to do?" aria-haspopup="dialog"
            onClick={() => setActions(true)}>
            <Icon name="plus" size={22} />
          </button>
        }
        suggestions={[
          "How are we doing this month?",
          `I bought groceries for ${cur()} 400`,
          ...kids.slice(0, 1).map((m) => `Where did ${m.displayName}'s money go this month?`),
          `Can we afford a ${cur()} 1,200 weekend away?`,
        ]}
      />
      <p className="muted" style={{ fontSize: 13, margin: 0 }}>
        A payment you tell me is saved straight away, with Undo. Rules and plans come back as drafts, and nothing changes
        until you confirm. See <Link href="/parent/agents" className="link">what the agents did</Link>.
      </p>
      {actions && <ActionSheet onClose={() => setActions(false)} />}
    </div>
  );
}
