"use client";

import { useEffect, useState } from "react";
import { api, MemberView, cur } from "@/lib/api";
import Link from "next/link";
import { AgentChat } from "../../agent-chat";
import { Loading, Masthead } from "../../ui";
import { useSession } from "../../use-session";

// Chat with the accountant (route /parent/ask). It does things, not only answers: a payment said in words ("I bought
// groceries with 400 aed") is recorded straight away with an Undo, a rule said in words becomes a draft the parent
// turns on, and questions get the money engine's figures. A new family's income, bills, budgets and plan are set up at /setup, so
// this tab is only the chat. The suggestions use the family's own kids.
export default function ChatPage() {
  const { me } = useSession("PARENT");
  const [members, setMembers] = useState<MemberView[]>([]);

  useEffect(() => {
    if (me) api.members().then(setMembers).catch(() => {});
  }, [me]);

  if (!me) return <Loading />;
  const kids = members.filter((m) => m.role === "CHILD");

  return (
    <div className="stack">
      <Masthead title="Chat" sub="Tell me what you spent, or ask about the family's money" />

      <AgentChat
        title="Chat with the accountant"
        placeholder={`I bought groceries for ${cur()} 400`}
        source="Totals are worked out exactly by the app, not guessed by the AI."
        voice={me.plan === "PLUS" ? "on" : "locked"}
        suggestions={[
          `I bought groceries for ${cur()} 400`,
          ...members.filter((m) => m.role === "CHILD").map((m) => `Where did ${m.displayName}'s money go this month?`),
          `Anything over ${cur()} 100 needs me`,
          "How are we doing this month, and is anything over budget?",
          `I got a ${cur()} 5,000 bonus`,
        ]}
      />

      <section className="card" style={{ display: "grid", gap: 6 }}>
        <p className="card-title">What you can say here</p>
        <ul className="plain-list">
          <li><b>Record a payment:</b> &quot;I bought groceries with 400 {cur().toLowerCase()}&quot;, &quot;taxi 85 cash&quot;, &quot;dinner 220 on Sara&apos;s card&quot;</li>
          <li><b>Ask a question:</b> &quot;Can we afford a {cur()} 1,200 weekend away?&quot;</li>
          <li><b>Make a family rule:</b> &quot;{kids[0] ? `${kids[0].displayName}: snacks up to ${cur()} 50 a month` : `anything over ${cur()} 100 needs me`}&quot;</li>
        </ul>
        <p className="muted" style={{ fontSize: 13, margin: 0 }}>
          A payment you tell me is recorded straight away and counts toward this month&apos;s budget. Wrong card or
          amount? Tap Undo under it. Rules and plans come back as drafts, and nothing changes until you confirm them.
        </p>
        {me.plan === "PLUS" && (
          <p className="muted" style={{ fontSize: 13, margin: 0 }}>
            <b>Voice chat (Family Plus):</b> tap the mic and say it out loud. Your browser&apos;s speech service turns it
            into words (Google in Chrome, Microsoft in Edge, Apple in Safari); the app only gets the words, never a recording. What I heard
            waits in the box so you can check the amount before you send.
          </p>
        )}
        <p className="muted" style={{ fontSize: 13, margin: 0 }}>
          The coach picks which agents and tools to use for each question. Open &quot;How I worked this out&quot; under an
          answer, or see <Link href="/parent/agents" className="link">what the agents did</Link>.
        </p>
      </section>
    </div>
  );
}
